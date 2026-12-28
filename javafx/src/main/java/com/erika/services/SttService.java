package com.erika.services;

import com.erika.Config;
import com.erika.stt.SadoClient;
import com.erika.stt.SttEngine;
import com.erika.stt.StreamingRecognizer;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.function.Consumer;

/**
 * STT dispatch: Vosk (lazy in-process model) or Sado (remote sidecar over
 * WebSocket). The selected engine can be changed at runtime via
 * {@link #setEngine(SttEngine)} — Vosk is only loaded when first used.
 */
public final class SttService implements AutoCloseable {
    private volatile SttEngine engine = initialEngine();
    private Model model; // lazy, synchronized (Vosk only)

    private static SttEngine initialEngine() {
        try {
            return SttEngine.valueOf(Config.sttEngine());
        } catch (IllegalArgumentException e) {
            System.out.println("[STT] unknown stt.engine '" + Config.sttEngine() + "' — falling back to vosk");
            return SttEngine.vosk;
        }
    }

    public SttEngine engine() { return engine; }

    public void setEngine(SttEngine engine) {
        if (engine != null && engine != this.engine) {
            this.engine = engine;
            System.out.println("[STT] engine switched to " + engine);
        }
    }

    public synchronized void ensureLoaded() throws Exception {
        if (engine == SttEngine.sado) return; // no local model; connectivity checked at connect
        if (model != null) return;
        Path path = Config.modelPath();
        if (!Config.modelExists()) {
            throw new IllegalStateException(
                    "Vosk model not found: " + path + " (run scripts/download-model.ps1)");
        }
        System.out.println("[Vosk] Loading model: " + path);
        long t0 = System.currentTimeMillis();
        model = new Model(path.toString()); // absolute path, no nested folders
        System.out.printf("[Vosk] Model loaded in %d ms%n", System.currentTimeMillis() - t0);
    }

    /**
     * New streaming recognition session: PCM 16 kHz/mono/16-bit chunks
     * are fed as they arrive, hypotheses come via {@link Consumer}.
     */
    public StreamingRecognizer newRecognizer() throws Exception {
        if (engine == SttEngine.sado) {
            return SadoClient.connect();
        }
        synchronized (this) {
            ensureLoaded();
            return new StreamingRecognizerImpl(new Recognizer(model, Config.SAMPLE_RATE));
        }
    }

    /** One live Vosk session: chunk -> hypothesis; {@link #finish()} -> final text. */
    public final class StreamingRecognizerImpl implements StreamingRecognizer {
        private final Recognizer rec;
        private String lastPartial = "";

        private StreamingRecognizerImpl(Recognizer rec) { this.rec = rec; }

        /** Feeds a chunk and, if the hypothesis changed and is non-empty, reports it via {@code onPartial}. */
        public void accept(byte[] chunk, Consumer<String> onPartial) {
            // acceptWaveForm(byte[], len) reads from the start of the array — the chunk is already separate.
            rec.acceptWaveForm(chunk, chunk.length);
            String p = extractText(rec.getPartialResult());
            if (!p.isEmpty() && !p.equals(lastPartial)) {
                lastPartial = p;
                if (onPartial != null) onPartial.accept(p);
            }
        }

        /** Final text (may be empty). */
        public String finish() {
            return extractText(rec.getFinalResult());
        }

        @Override public void close() { rec.close(); }
    }

    /**
     * Minimal parsing of Vosk JSON (no Jackson dependency).
     * Final result: {"text": ...}, partial: {"partial": ...} —
     * partial hypotheses have no "text" field, so both keys are tried.
     */
    public static String extractText(String json) {
        if (json == null) return "";
        String v = extractField(json, "text");
        return v == null ? extractField(json, "partial") : v;
    }

    /** Value of the string field {@code key}, or null if the field is absent. */
    private static String extractField(String json, String key) {
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length() + 2);
        if (colon < 0) return "";
        int q1 = json.indexOf('"', colon + 1);
        if (q1 < 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = q1 + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(++i);
                sb.append(switch (n) {
                    case 'n' -> '\n'; case 't' -> '\t'; case 'r' -> '\r';
                    default -> n;
                });
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
            }
        }
        return fixMojibake(sb.toString().trim());
    }

    /**
     * The native library returns JSON in UTF-8, but JNA decodes it as
     * the platform encoding (Windows-1251 on Windows): a word such as
     * "hello" arrives garbled. We repair it: re-encode back to cp1251 and
     * strictly decode as UTF-8. If the strict decoder complains (the text
     * was already valid UTF-8, e.g. on Linux) — return the original string.
     */
    static String fixMojibake(String s) {
        if (s == null || s.isEmpty()) return s;
        try {
            byte[] bytes = s.getBytes(Charset.forName("windows-1251"));
            String repaired = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
            return repaired.equals(s) ? s : repaired;
        } catch (CharacterCodingException e) {
            return s;
        }
    }

    @Override
    public synchronized void close() {
        if (model != null) {
            model.close();
            model = null;
        }
    }
}
