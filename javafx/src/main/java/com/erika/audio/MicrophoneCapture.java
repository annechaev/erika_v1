package com.erika.audio;

import com.erika.Config;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.Line;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.Mixer;
import javax.sound.sampled.TargetDataLine;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Streaming microphone capture, normalized to 16 kHz/mono/16-bit
 * little-endian PCM (the Sado streaming format).
 *
 * <p>Windows mixers are unreliable here: {@code isLineSupported()} may return
 * {@code true} for a format that {@code getLine()} then rejects, and devices
 * rarely expose exactly 16 kHz/mono. So {@link #openLine()} tries each
 * candidate inside try/catch and falls back to the device's native format;
 * whatever comes in is then decoded and resampled/conversion to the target
 * format in {@link #convert} — byte order never reaches the recognizer.
 *
 * <p>Audio is read in small chunks ({@link Config#streamChunkBytes()}) and
 * passed immediately to the consumer — without buffering in memory.
 */
public final class MicrophoneCapture implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(MicrophoneCapture.class.getName());
    private static final int MAX_OPEN_ATTEMPTS = 3;
    private static final long OPEN_RETRY_DELAY_MS = 150L;
    private static final int MAX_CANDIDATES = 12;

    private volatile boolean stopRequested;
    private TargetDataLine line;
    private AudioFormat inFormat;   // format actually read from the line
    private Converter converter;    // null when inFormat == target format

    public void stop() {
        stopRequested = true;
        // Unblock a blocked line.read() so the stream loop exits and its
        // finally closes the line; stop() alone would leave it waiting.
        TargetDataLine l = line;
        if (l != null) { try { l.stop(); } catch (RuntimeException ignored) { } }
    }

    /**
     * Reads the microphone in chunks and immediately passes a copy of each
     * converted chunk to {@code onChunk} (the buffer is reused, so a copy is
     * required). With {@code rmsSilenceBreak=true} recording ends on silence
     * after speech; with {@code false} the caller ends it by word-silence
     * VAD and calls {@link #stop()}.
     */
    public void stream(Consumer<byte[]> onChunk, Consumer<String> status, boolean rmsSilenceBreak) throws Exception {
        stopRequested = false;
        closeLineQuietly(); // never leak a line from a previous stream()
        line = openLine();
        inFormat = line.getFormat();
        if (!isUsableFormat(inFormat)) {
            closeLine();
            throw new IllegalStateException("Microphone returned unusable format: " + inFormat
                    + " (expected a concrete PCM format, e.g. 16000 Hz, 16 bit, mono)");
        }
        converter = Converter.forFormat(inFormat);
        try {
            line.start();
        } catch (RuntimeException e) {
            closeLine();
            throw e;
        }
        try {
            byte[] buf = new byte[4096];
            boolean speechStarted = false;
            double silenceSec = 0.0;
            long deadline = System.currentTimeMillis() + Config.maxCaptureSec() * 1000L;
            while (!stopRequested && System.currentTimeMillis() < deadline) {
                int n = line.read(buf, 0, buf.length);
                if (n <= 0) break;
                byte[] out = converter == null ? Arrays.copyOf(buf, n) : converter.convert(buf, n);
                if (out.length == 0) continue;
                onChunk.accept(out);
                if (!rmsSilenceBreak) continue;
                double rms = rms(out, out.length);
                if (!speechStarted) {
                    if (rms > Config.silenceThreshold()) {
                        speechStarted = true;
                        if (status != null) status.accept("Listening…");
                    }
                } else if (rms < Config.silenceThreshold()) {
                    silenceSec += out.length / (double) (Config.SAMPLE_RATE * 2);
                    if (silenceSec >= Config.silenceTimeoutSec()) break;
                } else {
                    silenceSec = 0.0;
                }
            }
        } finally {
            closeLine();
            converter = null;
        }
    }

    /** Stop and close the current line, if any, and clear the reference. Idempotent. */
    private void closeLine() {
        TargetDataLine l = line;
        line = null;
        if (l == null) return;
        try { l.stop(); } catch (RuntimeException ignored) { }
        try { l.close(); } catch (RuntimeException ignored) { }
    }

    private void closeLineQuietly() {
        try { closeLine(); } catch (RuntimeException ignored) { }
    }

    public void stream(Consumer<byte[]> onChunk, Consumer<String> status) throws Exception {
        stream(onChunk, status, true);
    }

    /**
     * Open a capture line using a format the device actually advertises.
     *
     * <p>Enumerates {@link Mixer#getTargetLineInfo()} formats instead of
     * hardcoding one (e.g. 44.1 kHz/stereo) and prefers the target format
     * (16 kHz / 16-bit / mono); the closest advertised PCM format is used
     * otherwise, and whatever arrives is converted in {@link #convert}.
     * {@code LineUnavailableException} (line still busy from a previous
     * session) is retried up to {@link #MAX_OPEN_ATTEMPTS} times with a
     * {@value #OPEN_RETRY_DELAY_MS} ms delay. Any partially opened line is
     * closed before the next attempt / before throwing.
     */
    private TargetDataLine openLine() throws Exception {
        List<AudioFormat> supported = supportedFormats();
        List<AudioFormat> candidates = candidateFormats(supported);
        if (candidates.isEmpty()) {
            throw new IllegalStateException("No supported microphone format: device advertised "
                    + (supported.isEmpty() ? "no formats" : supported.size() + " format(s): " + supported)
                    + " (preferred: " + Config.SAMPLE_RATE + " Hz, 16 bit, mono, PCM_SIGNED)");
        }
        LOG.info(() -> "MicrophoneCapture: trying " + candidates.size() + " format candidate(s) "
                + "from " + supported.size() + " advertised: " + candidates);

        String lastError = "unknown";
        Throwable lastCause = null;
        for (AudioFormat chosen : candidates) {
            for (int attempt = 1; attempt <= MAX_OPEN_ATTEMPTS; attempt++) {
                TargetDataLine l = null;
                try {
                    DataLine.Info info = new DataLine.Info(TargetDataLine.class, chosen);
                    if (!AudioSystem.isLineSupported(info)) {
                        lastError = "not supported by isLineSupported";
                        break; // next candidate
                    }
                    l = (TargetDataLine) AudioSystem.getLine(info);
                    l.open(chosen, 4096);
                    LOG.info(() -> "MicrophoneCapture: opened format " + chosen);
                    return l;
                } catch (LineUnavailableException e) {
                    lastError = e.getMessage();
                    lastCause = e;
                    closeQuietly(l); // release a partially opened line before retrying
                    if (isNotSupported(e)) {
                        // Format rejected by the device: retrying cannot help.
                        LOG.fine(() -> "Format not supported, next candidate: " + chosen);
                        break;
                    }
                    LOG.warning("Microphone line unavailable for " + chosen
                            + " (attempt " + attempt + "/" + MAX_OPEN_ATTEMPTS + "): " + e.getMessage());
                    if (attempt < MAX_OPEN_ATTEMPTS) sleepRetry();
                } catch (IllegalArgumentException | IllegalStateException e) {
                    lastError = e.getMessage();
                    lastCause = e;
                    closeQuietly(l);
                    break; // format rejected: try the next candidate
                }
            }
        }

        // Last resort: let the mixer pick its default format (open() with no
        // arguments). stream() validates the resulting format afterwards.
        try {
            TargetDataLine l = (TargetDataLine) AudioSystem.getLine(
                    new DataLine.Info(TargetDataLine.class, null));
            l.open();
            LOG.info(() -> "MicrophoneCapture: opened default format " + l.getFormat());
            return l;
        } catch (Exception e) {
            lastError = e.getMessage();
            lastCause = e;
        }

        throw new IllegalStateException("No microphone line available for any of "
                + candidates.size() + " candidate format(s) (is another session still holding "
                + "the microphone?); last error: " + lastError, lastCause);
    }

    /** True when the line was rejected because the format is unsupported (not busy). */
    private static boolean isNotSupported(LineUnavailableException e) {
        String m = e.getMessage();
        return m != null && (m.contains("not supported") || m.contains("unsupported"));
    }

    private static void sleepRetry() throws Exception {
        try {
            Thread.sleep(OPEN_RETRY_DELAY_MS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while opening microphone line", ie);
        }
    }

    /**
     * Ordered open candidates, best first. Concrete advertised formats come
     * first (see {@link #chooseFormat}); when the mixer only advertises
     * wildcard templates ("unknown sample rate"), concrete formats are
     * synthesized from each template by trying common sample rates, because
     * Windows mixers happily open such a format even though they never
     * enumerate its rate. De-duplicated by string form.
     */
    private static List<AudioFormat> candidateFormats(List<AudioFormat> supported) {
        Map<String, AudioFormat> byKey = new LinkedHashMap<>();
        for (AudioFormat f : supported) {
            if (isUsableFormat(f)) byKey.putIfAbsent(f.toString(), f);
        }
        List<AudioFormat> candidates = new ArrayList<>(byKey.values());
        candidates.sort((a, b) -> Double.compare(formatScore(a), formatScore(b)));

        if (candidates.isEmpty()) {
            for (AudioFormat template : supported) {
                if (!isTemplate(template)) continue;
                for (float rate : new float[] {Config.SAMPLE_RATE, 44_100f, 48_000f, 22_050f, 8_000f}) {
                    AudioFormat concrete = new AudioFormat(template.getEncoding(), rate,
                            template.getSampleSizeInBits(), template.getChannels(),
                            template.getFrameSize(), rate, template.isBigEndian());
                    if (isUsableFormat(concrete)) byKey.putIfAbsent(concrete.toString(), concrete);
                }
            }
            candidates = new ArrayList<>(byKey.values());
            candidates.sort((a, b) -> Double.compare(formatScore(a), formatScore(b)));
        }
        // Template synthesis can produce dozens of candidates; the best few
        // (16 kHz/16-bit/mono first) cover every real device, so cap the list.
        if (candidates.size() > MAX_CANDIDATES) candidates = candidates.subList(0, MAX_CANDIDATES);
        return candidates;
    }

    /** Wildcard template: PCM with a fixed bits/channels/frame size but no concrete rate. */
    private static boolean isTemplate(AudioFormat f) {
        if (f == null || f.getEncoding() == null
                || !f.getEncoding().toString().startsWith("PCM")) return false;
        float rate = f.getSampleRate();
        return (Float.isNaN(rate) || Float.isInfinite(rate) || rate <= 0)
                && f.getChannels() > 0 && f.getSampleSizeInBits() > 0 && f.getFrameSize() > 0;
    }

    /** Lower is better: rate closeness dominates, then mono, 16-bit, little-endian. */
    private static double formatScore(AudioFormat f) {
        return Math.abs(f.getSampleRate() - Config.SAMPLE_RATE) / Config.SAMPLE_RATE * 100
                + (f.getChannels() == 1 ? 0 : 5)
                + (f.getSampleSizeInBits() == 16 ? 0 : 3)
                + (f.isBigEndian() ? 1 : 0);
    }

    private static void closeQuietly(DataLine l) {
        if (l == null) return;
        try { l.stop(); } catch (RuntimeException ignored) { }
        try { l.close(); } catch (RuntimeException ignored) { }
    }

    /** All formats advertised by every mixer target line, de-duplicated. */
    private static List<AudioFormat> supportedFormats() {
        List<AudioFormat> out = new ArrayList<>();
        try {
            for (Mixer.Info mixerInfo : AudioSystem.getMixerInfo()) {
                Mixer mixer;
                try { mixer = AudioSystem.getMixer(mixerInfo); }
                catch (RuntimeException e) { continue; }
                for (Line.Info info : mixer.getTargetLineInfo()) {
                    if (info instanceof DataLine.Info dli) {
                        out.addAll(Arrays.asList(dli.getFormats()));
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not enumerate microphone formats", e);
        }
        // AudioFormat has no equals/hashCode; de-duplicate by string form.
        Map<String, AudioFormat> byKey = new LinkedHashMap<>();
        for (AudioFormat f : out) if (f != null) byKey.putIfAbsent(f.toString(), f);
        return List.copyOf(byKey.values());
    }

    /**
     * Preferred: {@code Config.SAMPLE_RATE} Hz / 16-bit / mono / PCM_SIGNED.
     * Otherwise the closest advertised PCM format (rate closeness dominates,
     * then mono &gt; stereo, 16-bit, little-endian). Non-PCM formats are
     * rejected: {@link Converter} cannot decode them.
     */
    /**
     * Concrete, decodable PCM format. Windows mixers advertise wildcard
     * formats with {@code sampleRate == AudioFormat.NOT_SPECIFIED} (-1) and
     * unspecified frame sizes; accepting one makes resampling divide by
     * -1 / produce garbage and surfaces as "invalid frame rate:
     * NOT_SPECIFIED" downstream.
     */
    static boolean isUsableFormat(AudioFormat f) {
        if (f == null || f.getEncoding() == null) return false;
        if (!f.getEncoding().toString().startsWith("PCM")) return false;
        float rate = f.getSampleRate();
        if (Float.isNaN(rate) || Float.isInfinite(rate) || rate <= 0) return false;
        return f.getChannels() > 0 && f.getSampleSizeInBits() > 0 && f.getFrameSize() > 0;
    }

    private static double rms(byte[] b, int n) {
        long sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int s = (short) ((b[i + 1] << 8) | (b[i] & 0xff));
            sum += (long) s * s;
        }
        return n == 0 ? 0 : Math.sqrt(sum / (double) (n / 2)) / 32768.0;
    }

    @Override public void close() { stop(); closeLine(); }

    /**
     * Converts incoming PCM (any sample rate / channel count / 8- or
     * 16-bit / either byte order) to 16 kHz/mono/16-bit little-endian.
     * Channels are mixed by averaging; resampling is linear interpolation.
     */
    private static final class Converter {
        private final float inRate;
        private final int channels;
        private final int bits;
        private final boolean bigEndian;
        private final boolean unsigned;
        private final int frameSize;
        private double nextPos = 0.0;      // position in input samples, across chunks
        private float prevSample = 0f;     // last sample of the previous chunk
        private boolean havePrev;

        private Converter(AudioFormat f) {
            inRate = f.getSampleRate();
            channels = Math.max(1, f.getChannels());
            bits = f.getSampleSizeInBits();
            bigEndian = f.isBigEndian();
            unsigned = f.getEncoding() == AudioFormat.Encoding.PCM_UNSIGNED;
            frameSize = Math.max(1, f.getFrameSize());
        }

        static Converter forFormat(AudioFormat f) {
            if (f.getSampleRate() == Config.SAMPLE_RATE && f.getChannels() == 1
                    && f.getSampleSizeInBits() == 16 && !f.isBigEndian()
                    && f.getEncoding() == AudioFormat.Encoding.PCM_SIGNED) {
                return null; // already target format
            }
            return new Converter(f);
        }

        byte[] convert(byte[] in, int n) {
            int frames = n / frameSize;
            if (frames == 0) return new byte[0];
            float[] samples = new float[frames];
            for (int fr = 0; fr < frames; fr++) {
                double sum = 0;
                for (int ch = 0; ch < channels; ch++) {
                    sum += decode(in, fr * frameSize + ch * (frameSize / channels));
                }
                samples[fr] = (float) (sum / channels);
            }
            double ratio = inRate / Config.SAMPLE_RATE; // input samples per output sample
            double pos = nextPos; // may be slightly negative: previous chunk's tail
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(
                    (int) ((frames + 1) / ratio * 2 + 2));
            while (pos <= frames - 1) {
                int i = (int) Math.floor(pos);
                float a = sampleAt(samples, i, frames);
                float b = sampleAt(samples, i + 1, frames);
                float frac = (float) (pos - i);
                int v = Math.round(a + (b - a) * frac);
                v = Math.max(-32768, Math.min(32767, v));
                out.write(v & 0xff);
                out.write((v >> 8) & 0xff);
                pos += ratio;
            }
            prevSample = samples[frames - 1];
            havePrev = true;
            nextPos = pos - frames; // rebase: pos is relative to this chunk's samples
            return out.toByteArray();
        }

        /** Clamp out-of-range indices to the previous chunk's last sample / the last sample. */
        private float sampleAt(float[] samples, int i, int frames) {
            if (i < 0) return havePrev ? prevSample : samples[0];
            if (i >= frames) return samples[frames - 1];
            return samples[i];
        }

        private float decode(byte[] b, int off) {
            if (bits == 8) {
                int v = b[off] & 0xff;
                return unsigned ? (v - 128) * 256f : (v - 128) * 256f;
            }
            int v = bigEndian
                    ? ((b[off] << 8) | (b[off + 1] & 0xff))
                    : ((b[off + 1] << 8) | (b[off] & 0xff));
            if (unsigned) v -= 32768;
            return v;
        }
    }
}
