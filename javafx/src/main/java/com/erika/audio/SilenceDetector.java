package com.erika.audio;

import java.util.function.LongSupplier;

/**
 * RMS-based voice-activity detector for the capture loop.
 * Extracted verbatim from the former inline VAD of
 * {@link MicrophoneCapture}: the silence timer starts only after the
 * first speech chunk, a loud chunk resets it, and capture is capped
 * by a {@code maxCaptureSec} deadline.
 */
public final class SilenceDetector {
    public record Result(boolean speechStarted, boolean shouldStop, String statusOrNull) { }

    private final double threshold;
    private final double silenceTimeoutSec;
    private final int sampleRate;
    private final int maxCaptureSec;
    private final LongSupplier clockMillis;

    private boolean speechStarted;
    private double silenceSec;
    private final long deadline;

    public SilenceDetector(double threshold, double silenceTimeoutSec,
                           int sampleRate, int maxCaptureSec) {
        this(threshold, silenceTimeoutSec, sampleRate, maxCaptureSec, System::currentTimeMillis);
    }

    SilenceDetector(double threshold, double silenceTimeoutSec,
                    int sampleRate, int maxCaptureSec, LongSupplier clockMillis) {
        this.threshold = threshold;
        this.silenceTimeoutSec = silenceTimeoutSec;
        this.sampleRate = sampleRate;
        this.maxCaptureSec = maxCaptureSec;
        this.clockMillis = clockMillis;
        this.deadline = clockMillis.getAsLong() + maxCaptureSec * 1000L;
    }

    public Result onChunk(byte[] pcm, int len) {
        double rms = rms(pcm, len);
        String status = null;
        if (!speechStarted) {
            if (rms > threshold) {
                speechStarted = true;
                status = "Listening…";
            }
        } else if (rms < threshold) {
            silenceSec += len / (double) (sampleRate * 2);
            if (silenceSec >= silenceTimeoutSec) return new Result(true, true, status);
        } else {
            silenceSec = 0.0;
        }
        return new Result(speechStarted, clockMillis.getAsLong() >= deadline, status);
    }

    static double rms(byte[] b, int n) {
        long sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int s = (short) ((b[i + 1] << 8) | (b[i] & 0xff));
            sum += (long) s * s;
        }
        return n == 0 ? 0 : Math.sqrt(sum / (double) (n / 2)) / 32768.0;
    }
}
