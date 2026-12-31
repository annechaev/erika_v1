package com.erika.services;

import com.erika.ai.AiConfig;
import com.erika.ai.AiRouter;
import com.erika.ai.Assistant;
import com.erika.ai.BrowserAiFlow;
import com.erika.clients.TtsClient;
import com.erika.config.ErikaProperties;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Continuous dialogue session: streaming capture -&gt; Sado STT (remote)
 * -&gt; local AI (llama.cpp, text) -&gt; Python TTS -&gt; playback -&gt; listening again.
 *
 * <p>Coordinator only: listening is delegated to {@link PttListener} /
 * {@link SilenceTimer} and AI selection to {@link AiRouter} /
 * {@link BrowserAiFlow}. No UI knowledge: progress is reported through
 * {@link Listener} callbacks (invoked from background threads; callers
 * marshal to the UI thread). One {@link #start()} starts a session;
 * {@link #stop()} interrupts it in any phase (listening, waiting for the
 * AI, synthesis, playback). An utterance ends by word-silence VAD:
 * {@link ErikaProperties.Session#silenceMs} of no new recognized words
 * after the first non-empty hypothesis. Silence before the first word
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
    private final AtomicBoolean sessionStop = new AtomicBoolean(false);
    private final SilenceTimer silenceTimer;
    private final PttListener pttListener;
    private final BrowserAiFlow browserFlow = new BrowserAiFlow();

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
        // Kept here (not a separate BrowserAnnouncer class): this lambda is
        // the only browser-announcer wiring and needs SessionService's
        // tts/audio/sessionStop/listener; no separate file is in scope.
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
        this.silenceTimer = new SilenceTimer(audio::stopCapture,
                () -> ErikaProperties.INSTANCE.session.silenceMs, sessionStop::get);
        this.pttListener = new PttListener(stt, audio, silenceTimer,
                new PttListener.Listener() {
                    @Override public void onStatus(String status) { listener.onStatus(status); }
                    @Override public void onLiveText(String text) { listener.onLiveText(text); }
                }, sessionStop::get);
    }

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
        silenceTimer.cancel();
        audio.stopAll();
        Thread t = sessionThread;
        if (t != null && t != Thread.currentThread()) t.interrupt();
        listener.onStatus("Сессия остановлена");
    }

    private void runSession() {
        sessionStop.set(false);
        sessionThread = Thread.currentThread();
        try {
            while (!sessionStop.get()) {
                String text;
                try {
                    text = pttListener.listenOnce();
                } catch (Exception e) {
                    // Microphone / STT unavailable: the session cannot continue.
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
                    String answer = AiRouter.askAi(text, assistant, search,
                            listener::onStatus, sessionStop::get, browserFlow);
                    if (sessionStop.get()) break; // interrupted wait: ignore the result
                    listener.onLog("Erika: " + answer);
                    listener.onStatus("Синтезирую голос (Python)…");
                    TtsClient.AudioData synth = tts.synthesize(answer);
                    if (sessionStop.get()) break;
                    listener.onStatus("Отвечаю…");
                    audio.play(synth.pcm(), synth.sampleRate());
                    if (sessionStop.get()) break;
                } catch (Exception e) {
                    if (sessionStop.get()) break;
                    // AI/TTS unavailable: keep the session alive, listen again.
                    listener.onStatus("Ошибка: " + e.getMessage());
                    listener.onLog("Error: " + e);
                    e.printStackTrace();
                }
            }
        } finally {
            silenceTimer.shutdown();
            audio.stopAll();
            audio.clearCapture();
            sessionThread = null;
            active.set(false);
            listener.onStatus(sessionStop.get() ? "Сессия остановлена" : "Готово");
            listener.onSessionEnded(sessionStop.get());
        }
    }

    @Override
    public void close() {
        try { if (active.get()) stop(); } // stops capture, timers, playback, interrupts the loop
        catch (RuntimeException ignored) { } // shutdown hook: JavaFX toolkit may already be down
        stt.close();
    }
}
