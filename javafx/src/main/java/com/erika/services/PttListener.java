package com.erika.services;

import com.erika.audio.MicrophoneCapture;
import com.erika.stt.StreamingRecognizer;

import java.util.function.BooleanSupplier;

/**
 * One listening phase: streaming capture into Sado until word-silence VAD
 * (or Stop) ends the utterance. Returns the final text, or {@code null} if
 * the session was stopped during capture. Ported verbatim from the former
 * {@code SessionService.listenOnce()}.
 */
public final class PttListener {
    public interface Listener {
        void onStatus(String status);
        void onLiveText(String text);
    }

    private final SttService stt;
    private final AudioService audio;
    private final SilenceTimer timer;
    private final Listener listener;
    private final BooleanSupplier stopped;

    public PttListener(SttService stt, AudioService audio, SilenceTimer timer,
                       Listener listener, BooleanSupplier stopped) {
        this.stt = stt;
        this.audio = audio;
        this.timer = timer;
        this.listener = listener;
        this.stopped = stopped;
    }

    public String listenOnce() throws Exception {
        listener.onStatus("Слушаю…");
        listener.onLiveText("");
        timer.start();
        StreamingRecognizer session = null;
        try {
            session = stt.newRecognizer();
            final StreamingRecognizer current = session;
            MicrophoneCapture cap = audio.newCapture();
            // rmsSilenceBreak=false: the utterance ends by word-silence VAD
            // (timer.onSpeech() -> audio.stopCapture()), not by RMS silence.
            cap.stream(chunk ->
                            current.accept(chunk, partial -> {
                                if (!partial.isBlank()) {
                                    listener.onLiveText(partial);
                                    timer.onSpeech();
                                }
                            }),
                    null, false);
        } catch (Exception e) {
            if (session != null) { try { session.close(); } catch (RuntimeException ignored) { } }
            throw e;
        } finally {
            audio.clearCapture(); // stream()'s finally already stop()+close()d the line
            timer.cancel();
        }
        if (stopped.getAsBoolean()) {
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
}
