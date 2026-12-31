package com.erika.audio;

import com.erika.config.ErikaProperties;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.TargetDataLine;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Streaming microphone capture, normalized to 16 kHz/mono/16-bit
 * little-endian PCM (the Sado streaming format).
 *
 * <p>Line opening lives in {@link LineOpener}, PCM conversion in
 * {@link PcmConverter} and RMS silence detection in
 * {@link SilenceDetector}; this class only owns the capture lifecycle.
 *
 * <p>Audio is read in small chunks ({@link Config#streamChunkBytes()}) and
 * passed immediately to the consumer — without buffering in memory.
 */
public final class MicrophoneCapture implements AudioCapture {
    private volatile boolean stopRequested;
    private TargetDataLine line;
    private AudioFormat inFormat;   // format actually read from the line
    private PcmConverter converter; // null when inFormat == target format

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
    @Override
    public void stream(Consumer<byte[]> onChunk, Consumer<String> status, boolean rmsSilenceBreak) throws Exception {
        stopRequested = false;
        closeLineQuietly(); // never leak a line from a previous stream()
        line = LineOpener.open();
        inFormat = line.getFormat();
        if (!LineOpener.isUsableFormat(inFormat)) {
            closeLine();
            throw new IllegalStateException("Microphone returned unusable format: " + inFormat
                    + " (expected a concrete PCM format, e.g. 16000 Hz, 16 bit, mono)");
        }
        converter = PcmConverter.forFormat(inFormat);
        try {
            line.start();
        } catch (RuntimeException e) {
            closeLine();
            throw e;
        }
        SilenceDetector detector = new SilenceDetector(
                ErikaProperties.silenceThreshold(), ErikaProperties.silenceTimeoutSec(),
                ErikaProperties.SAMPLE_RATE, ErikaProperties.maxCaptureSec());
        try {
            byte[] buf = new byte[4096];
            long deadline = System.currentTimeMillis() + ErikaProperties.maxCaptureSec() * 1000L;
            while (!stopRequested && System.currentTimeMillis() < deadline) {
                int n = line.read(buf, 0, buf.length);
                if (n <= 0) break;
                byte[] out = converter == null ? Arrays.copyOf(buf, n) : converter.convert(buf, n);
                if (out.length == 0) continue;
                onChunk.accept(out);
                if (!rmsSilenceBreak) continue;
                SilenceDetector.Result r = detector.onChunk(out, out.length);
                if (r.statusOrNull() != null && status != null) status.accept(r.statusOrNull());
                if (r.shouldStop()) break;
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

    @Override public void close() { stop(); closeLine(); }
}
