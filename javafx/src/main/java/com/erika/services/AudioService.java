package com.erika.services;

import com.erika.audio.MicrophoneCapture;
import com.erika.audio.WavPlayer;

/**
 * Owns the microphone capture (current utterance) and PCM playback.
 * No UI knowledge; cancellation is via {@link #stopCapture()} /
 * {@link #stopPlayback()} / {@link #stopAll()}.
 */
public final class AudioService {
    private final WavPlayer player = new WavPlayer();
    private volatile MicrophoneCapture capture;

    /** Create a capture for one utterance and register it as current. */
    public MicrophoneCapture newCapture() {
        MicrophoneCapture cap = new MicrophoneCapture();
        capture = cap;
        return cap;
    }

    public void stopCapture() {
        MicrophoneCapture c = capture;
        if (c != null) c.stop();
    }

    public void clearCapture() { capture = null; }

    public void play(byte[] pcm, int sampleRate) throws Exception {
        player.play(pcm, sampleRate);
    }

    public void stopPlayback() { player.stop(); }

    /** Interrupt whatever is in progress: capture and/or playback. */
    public void stopAll() {
        stopCapture();
        stopPlayback();
    }
}
