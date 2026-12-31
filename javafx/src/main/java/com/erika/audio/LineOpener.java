package com.erika.audio;

import com.erika.config.ErikaProperties;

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
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Opens a microphone {@link TargetDataLine} using a format the device
 * actually advertises, with fallback to the device's default format.
 * Extracted verbatim from the former private {@code openLine()} of
 * {@link MicrophoneCapture}.
 */
final class LineOpener {
    private static final Logger LOG = Logger.getLogger(LineOpener.class.getName());
    private static final int MAX_OPEN_ATTEMPTS = 3;
    private static final long OPEN_RETRY_DELAY_MS = 150L;
    private static final int MAX_CANDIDATES = 12;

    private LineOpener() { }

    static TargetDataLine open() throws Exception {
        List<AudioFormat> supported = supportedFormats();
        List<AudioFormat> candidates = candidateFormats(supported);
        if (candidates.isEmpty()) {
            throw new IllegalStateException("No supported microphone format: device advertised "
                    + (supported.isEmpty() ? "no formats" : supported.size() + " format(s): " + supported)
                    + " (preferred: " + ErikaProperties.SAMPLE_RATE + " Hz, 16 bit, mono, PCM_SIGNED)");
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
    static List<AudioFormat> candidateFormats(List<AudioFormat> supported) {
        Map<String, AudioFormat> byKey = new LinkedHashMap<>();
        for (AudioFormat f : supported) {
            if (isUsableFormat(f)) byKey.putIfAbsent(f.toString(), f);
        }
        List<AudioFormat> candidates = new ArrayList<>(byKey.values());
        candidates.sort((a, b) -> Double.compare(formatScore(a), formatScore(b)));

        if (candidates.isEmpty()) {
            for (AudioFormat template : supported) {
                if (!isTemplate(template)) continue;
                for (float rate : new float[] {ErikaProperties.SAMPLE_RATE, 44_100f, 48_000f, 22_050f, 8_000f}) {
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
    static boolean isTemplate(AudioFormat f) {
        if (f == null || f.getEncoding() == null
                || !f.getEncoding().toString().startsWith("PCM")) return false;
        float rate = f.getSampleRate();
        return (Float.isNaN(rate) || Float.isInfinite(rate) || rate <= 0)
                && f.getChannels() > 0 && f.getSampleSizeInBits() > 0 && f.getFrameSize() > 0;
    }

    /** Lower is better: rate closeness dominates, then mono, 16-bit, little-endian. */
    static double formatScore(AudioFormat f) {
        return Math.abs(f.getSampleRate() - ErikaProperties.SAMPLE_RATE) / ErikaProperties.SAMPLE_RATE * 100
                + (f.getChannels() == 1 ? 0 : 5)
                + (f.getSampleSizeInBits() == 16 ? 0 : 3)
                + (f.isBigEndian() ? 1 : 0);
    }

    static void closeQuietly(DataLine l) {
        if (l == null) return;
        try { l.stop(); } catch (RuntimeException ignored) { }
        try { l.close(); } catch (RuntimeException ignored) { }
    }

    /** All formats advertised by every mixer target line, de-duplicated. */
    static List<AudioFormat> supportedFormats() {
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
}
