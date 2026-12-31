package com.erika.services;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * Word-silence VAD timer: armed only after the first non-empty partial
 * hypothesis, reset on every new partial, fires {@code onSilence} after
 * {@code silenceMs} of no new recognized words. A generation counter
 * invalidates any already-fired-but-queued task on reset/cancel.
 *
 * <p>Ported verbatim from the former {@code resetSilenceTimer} /
 * {@code cancelSilenceTimer} logic in {@code SessionService}.
 */
public final class SilenceTimer {
    private final Runnable onSilence;
    private final LongSupplier silenceMs;
    private final BooleanSupplier stopped;

    private volatile ScheduledExecutorService executor;
    private volatile ScheduledFuture<?> silenceTask;
    private final AtomicBoolean heardSpeech = new AtomicBoolean(false);
    private final AtomicLong generation = new AtomicLong();

    public SilenceTimer(Runnable onSilence, LongSupplier silenceMs) {
        this(onSilence, silenceMs, () -> false);
    }

    public SilenceTimer(Runnable onSilence, LongSupplier silenceMs, BooleanSupplier stopped) {
        this.onSilence = onSilence;
        this.silenceMs = silenceMs;
        this.stopped = stopped;
    }

    /** Convenience overload: fixed silence delay. */
    public SilenceTimer(Runnable onSilence, long silenceMs) {
        this(onSilence, () -> silenceMs);
    }

    /** Begin a listening phase: clear heard-speech state, (re)create executor. */
    public synchronized void start() {
        cancel();
        heardSpeech.set(false);
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "vad-silence");
                t.setDaemon(true);
                return t;
            });
        }
    }

    /** A non-empty partial arrived: record speech and (re)arm the timer. */
    public void onSpeech() {
        heardSpeech.set(true);
        reset();
    }

    /** Alias for {@link #onSpeech()} kept for callers phrased as timer reset. */
    public void reset() {
        if (!heardSpeech.get() || stopped.getAsBoolean()) return;
        ScheduledExecutorService ex = executor;
        if (ex == null || ex.isShutdown()) return;
        cancel();
        long gen = generation.incrementAndGet();
        silenceTask = ex.schedule(() -> {
            if (gen != generation.get() || stopped.getAsBoolean() || !heardSpeech.get()) return;
            onSilence.run();
        }, silenceMs.getAsLong(), TimeUnit.MILLISECONDS);
    }

    public void cancel() {
        generation.incrementAndGet(); // invalidate any already-fired-but-queued task
        ScheduledFuture<?> task = silenceTask;
        silenceTask = null;
        if (task != null) task.cancel(false);
    }

    public void shutdown() {
        cancel();
        ScheduledExecutorService ex = executor;
        if (ex != null) {
            ex.shutdownNow();
            executor = null;
        }
    }
}
