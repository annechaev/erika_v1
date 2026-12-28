package com.erika.services;

import com.erika.Config;
import com.erika.audio.MicrophoneCapture;
import com.erika.stt.StreamingRecognizer;
import com.erika.ai.AiConfig;
import com.erika.ai.Assistant;
import com.erika.clients.TtsClient;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Continuous dialogue session: streaming capture -&gt; Vosk (Java)
 * -&gt; local AI (llama.cpp, text) -&gt; Python TTS -&gt; playback -&gt; listening again.
 *
 * <p>No UI knowledge: progress is reported through {@link Listener} callbacks
 * (invoked from background threads; callers marshal to the UI thread).
 * One {@link #start()} starts a session; {@link #stop()} interrupts it in any
 * phase (listening, waiting for the AI, synthesis, playback). An utterance
 * ends by word-silence VAD: {@link Config#silenceMs()} of no new recognized
 * words after the first non-empty hypothesis. Silence before the first word
 * does not start the timer, so an idle microphone never produces empty requests.
 */
public final class SessionService implements AutoCloseable {
    /** UI-facing callbacks; all called from background threads. */
    public interface Listener {
        void onStatus(String status);
        void onLiveText(String text);
        void onLog(String line);
        /** Session finished (stopped or errored); {@code active} = still running. */
        void onSessionEnded(boolean stopped);
    }

    private final SttService stt;
    private final Assistant assistant;
    private final TtsService tts;
    private final AudioService audio;
    private final SearchService search;
    private final Listener listener;

    private final AtomicBoolean active = new AtomicBoolean(false);
    private volatile Thread sessionThread;
    private volatile ScheduledExecutorService vadExecutor;
    private volatile ScheduledFuture<?> silenceTask;
    private final AtomicBoolean sessionStop = new AtomicBoolean(false);
    private final AtomicBoolean heardSpeech = new AtomicBoolean(false);
    private final AtomicLong vadGeneration = new AtomicLong();

    public SessionService(Listener listener) {
        this(new SttService(), new TtsService(), new AudioService(), new SearchService(), listener);
    }

    public SessionService(SttService stt, TtsService tts, AudioService audio, Listener listener) {
        this(stt, tts, audio, new SearchService(), listener);
    }

    public SessionService(SttService stt, TtsService tts, AudioService audio,
                          SearchService search, Listener listener) {
        this.stt = stt;
        this.tts = tts;
        this.audio = audio;
        this.search = search;
        this.listener = listener;
        // Synchronous: synthesis + playback of "Сейчас поищу" complete before
        // the browser fetch starts (SearchService invokes the announcer first).
        // TTS/audio failure is swallowed by the announcer's guard, never
        // breaking the search. Fires only on browser paths (mode=browser,
        // cooldown, API fallback, searchBrowserText) — never on API success.
        search.setBrowserAnnouncer(() -> {
            try {
                TtsClient.AudioData synth = tts.synthesize("Сейчас поищу");
                if (!sessionStop.get()) {
                    audio.play(synth.pcm(), synth.sampleRate());
                    listener.onLog("browser: 'Сейчас поищу' spoken before browser search");
                    System.out.println("[browser] 'Сейчас поищу' spoken before browser search");
                }
            } catch (Exception e) {
                System.out.println("[browser] failed to announce 'Сейчас поищу': " + e);
            }
        });
        // Built after listener is set: SearchTools reports "Ищу в интернете…"
        // through it; AiServices runs the tool loop internally.
        this.assistant = AiConfig.assistant(search, listener::onStatus);
    }

    public com.erika.stt.SttEngine sttEngine() { return stt.engine(); }

    public void setSttEngine(com.erika.stt.SttEngine engine) { stt.setEngine(engine); }

    public boolean isActive() { return active.get(); }

    /** Start a session; returns false if one is already running. */
    public boolean start() {
        if (!active.compareAndSet(false, true)) return false;
        Thread t = new Thread(this::runSession, "voice-pipeline");
        t.setDaemon(true); // JVM must exit even if this thread is stuck in I/O
        t.start();
        return true;
    }

    /** Stop from any phase: capture, silence timer, AI/TTS wait, playback. */
    public void stop() {
        if (!active.get()) return;
        sessionStop.set(true);
        cancelSilenceTimer();
        audio.stopAll();
        Thread t = sessionThread;
        if (t != null && t != Thread.currentThread()) t.interrupt();
        listener.onStatus("Сессия остановлена");
    }

    private void runSession() {
        sessionStop.set(false);
        sessionThread = Thread.currentThread();
        vadExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "vad-silence");
            t.setDaemon(true);
            return t;
        });
        try {
            while (!sessionStop.get()) {
                String text;
                try {
                    text = listenOnce();
                } catch (Exception e) {
                    // Microphone / Vosk unavailable: the session cannot continue.
                    if (sessionStop.get()) break;
                    listener.onStatus("Ошибка: " + e.getMessage());
                    listener.onLog("Error: " + e);
                    e.printStackTrace();
                    break;
                }
                if (sessionStop.get() || text == null) break;
                if (text.isBlank()) {
                    // Only reachable if Stop raced the timer; never send empty text.
                    if (sessionStop.get()) break;
                    listener.onStatus("Не расслышала, попробуйте ещё раз");
                    continue;
                }
                listener.onLog("You: " + text);
                try {
                    {
                    String answer = askAi(text);
                    if (sessionStop.get()) break; // interrupted wait: ignore the result
                    listener.onLog("Erika: " + answer);
                    listener.onStatus("Синтезирую голос (Python)…");
                    TtsClient.AudioData synth = tts.synthesize(answer);
                    if (sessionStop.get()) break;
                    listener.onStatus("Отвечаю…");
                    audio.play(synth.pcm(), synth.sampleRate());
                    if (sessionStop.get()) break;
                    }
                } catch (Exception e) {
                    if (sessionStop.get()) break;
                    // AI/TTS unavailable: keep the session alive, listen again.
                    listener.onStatus("Ошибка: " + e.getMessage());
                    listener.onLog("Error: " + e);
                    e.printStackTrace();
                }
            }
        } finally {
            cancelSilenceTimer();
            if (vadExecutor != null) {
                vadExecutor.shutdownNow();
                vadExecutor = null;
            }
            audio.stopAll();
            audio.clearCapture();
            sessionThread = null;
            active.set(false);
            listener.onStatus(sessionStop.get() ? "Сессия остановлена" : "Готово");
            listener.onSessionEnded(sessionStop.get());
        }
    }

    /** Ask the AI via LangChain4j {@code AiServices}; the tool loop
     *  (model -> {@code @Tool} -> model) runs inside LangChain4j. */
    private static final int BROWSER_MIN_TEXT = 50;
    private static final int BROWSER_MAX_CONTEXT = 4000;

    private String askAi(String userText) throws Exception {
        if (sessionStop.get()) throw new InterruptedException("Session stopped");
        if (Config.searchMode().equals("browser") && Config.searchEnabled()) {
            return askAiWithBrowserContext(userText);
        }
        listener.onStatus("Ожидание ответа ИИ…");
        String answer = assistant.chat(userText);
        if (sessionStop.get()) throw new InterruptedException("Session stopped");
        if (answer == null || answer.isBlank()) {
            throw new IllegalStateException("AI server returned an empty response");
        }
        return answer.trim();
    }

    /** Browser mode: first ask the model if a web search is needed. Only on
     *  need_search=true, fetch page text for the model's query, then answer from it. */
    private String askAiWithBrowserContext(String userText) throws Exception {
        if (sessionStop.get()) throw new InterruptedException("Session stopped");
        String decision;
        try {
            listener.onStatus("Ожидание ответа ИИ…");
            decision = AiConfig.assistantWithoutTools().chat(
                    "Определи, нужен ли поиск в интернете для ответа на вопрос. "
                    + "Ответь ТОЛЬКО JSON, без пояснений: "
                    + "{\"need_search\": true, \"query\": \"краткий поисковый запрос\"} "
                    + "или {\"need_search\": false}.\nВопрос: " + userText);
        } catch (Exception e) {
            // Gate failed: answer directly, do not call the browser.
            System.out.println("[browser] need_search gate failed: " + e);
            decision = null;
        }
        boolean needSearch = decision != null && decision.contains("\"need_search\"")
                && !decision.contains("\"need_search\": false") && !decision.contains("\"need_search\":false")
                && decision.contains("true");
        if (!needSearch) {
            System.out.println("[browser] need_search=false, skipping browser");
            listener.onStatus("Ожидание ответа ИИ…");
            String answer = assistantWithoutToolsChat(userText);
            if (answer == null || answer.isBlank()) {
                throw new IllegalStateException("AI server returned an empty response");
            }
            return answer.trim();
        }
        String query = extractJsonString(decision, "query");
        if (query == null || query.isBlank()) query = userText;
        System.out.println("[browser] need_search=true, query=\"" + query + "\"");
        if (sessionStop.get()) throw new InterruptedException("Session stopped");
        listener.onStatus("Ищу в интернете…");
        String context = search.searchBrowserText(query);
        if (context == null || context.length() < BROWSER_MIN_TEXT) {
            listener.onStatus("Не удалось получить данные из браузера, попробуйте позже");
            return "Не удалось получить данные из браузера. Попробуйте ещё раз позже.";
        }
        if (sessionStop.get()) throw new InterruptedException("Session stopped");
        String prompt = "Ответь на вопрос пользователя, используя приведённые данные. "
                + "Если данных недостаточно — скажи об этом. "
                + "Не начинай ответ вступлением о поиске: фраза «Сейчас поищу» уже произнесена отдельно.\n\n"
                + "Вопрос пользователя: " + userText + "\n\n"
                + "Данные из браузера:\n" + context.substring(0, Math.min(context.length(), BROWSER_MAX_CONTEXT));
        listener.onStatus("Ожидание ответа ИИ…");
        String answer;
        try {
            answer = AiConfig.assistantWithoutTools().chat(prompt);
        } catch (Exception e) {
            System.out.println("[browser] model call failed: " + e);
            return "Не удалось получить ответ от модели. Попробуйте ещё раз.";
        }
        if (answer == null || answer.isBlank()) {
            return "Не удалось получить ответ от модели. Попробуйте ещё раз.";
        }
        return answer.trim();
    }

    private String assistantWithoutToolsChat(String prompt) {
        try { return AiConfig.assistantWithoutTools().chat(prompt); }
        catch (Exception e) {
            System.out.println("[browser] model call failed: " + e);
            return null;
        }
    }

    /** Extract a JSON string field value, e.g. "query", from raw model output; null if absent. */
    private static String extractJsonString(String json, String key) {
        if (json == null) return null;
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length() + 2);
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder sb = new StringBuilder();
        for (i++; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') return sb.toString();
            if (c == '\\' && i + 1 < json.length()) { i++; sb.append(json.charAt(i)); }
            else sb.append(c);
        }
        return null;
    }

    /**
     * One listening phase: streaming capture into Vosk until word-silence
     * VAD (or Stop) ends the utterance. Returns the final text, or
     * {@code null} if the session was stopped during capture.
     */
    private String listenOnce() throws Exception {
        listener.onStatus("Слушаю…");
        listener.onLiveText("");
        cancelSilenceTimer();
        heardSpeech.set(false);
        StreamingRecognizer session = null;
        try {
            session = stt.newRecognizer();
            final StreamingRecognizer current = session;
            MicrophoneCapture cap = audio.newCapture();
            // rmsSilenceBreak=false: the utterance ends by word-silence VAD
            // (resetSilenceTimer below -> capture.stop()), not by RMS silence.
            cap.stream(chunk ->
                            current.accept(chunk, partial -> {
                                if (!partial.isBlank()) {
                                    heardSpeech.set(true);
                                    listener.onLiveText(partial);
                                    resetSilenceTimer();
                                }
                            }),
                    null, false);
        } catch (Exception e) {
            if (session != null) { try { session.close(); } catch (RuntimeException ignored) { } }
            throw e;
        } finally {
            audio.clearCapture(); // stream()'s finally already stop()+close()d the line
            cancelSilenceTimer();
        }
        if (sessionStop.get()) {
            session.close();
            return null;
        }
        String text;
        try {
            text = session.finish();
        } finally {
            session.close();
        }
        listener.onLiveText(text);
        return text;
    }

    /** (Re)arm the silence timer; called on every new partial hypothesis. */
    private void resetSilenceTimer() {
        if (!heardSpeech.get() || sessionStop.get()) return;
        ScheduledExecutorService ex = vadExecutor;
        if (ex == null || ex.isShutdown()) return;
        cancelSilenceTimer();
        long gen = vadGeneration.incrementAndGet();
        silenceTask = ex.schedule(() -> {
            if (gen != vadGeneration.get() || sessionStop.get() || !heardSpeech.get()) return;
            audio.stopCapture();
        }, Config.silenceMs(), TimeUnit.MILLISECONDS);
    }

    private void cancelSilenceTimer() {
        vadGeneration.incrementAndGet(); // invalidate any already-fired-but-queued task
        ScheduledFuture<?> task = silenceTask;
        silenceTask = null;
        if (task != null) task.cancel(false);
    }

    @Override
    public void close() {
        try { if (active.get()) stop(); } // stops capture, timers, playback, interrupts the loop
        catch (RuntimeException ignored) { } // shutdown hook: JavaFX toolkit may already be down
        stt.close();
    }
}
