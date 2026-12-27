package com.erika.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;

/** Playback of PCM 16-bit/mono via SourceDataLine (no intermediate files). */
public final class WavPlayer {
    private volatile SourceDataLine line;

    public void play(byte[] pcm, int sampleRate) throws Exception {
        AudioFormat fmt = new AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED, sampleRate, 16, 1,
                2, sampleRate, false);
        DataLine.Info info = new DataLine.Info(SourceDataLine.class, fmt);
        try (SourceDataLine l = (SourceDataLine) AudioSystem.getLine(info)) {
            line = l;
            try {
                l.open(fmt, 4096);
                l.start();
                l.write(pcm, 0, pcm.length);
                l.drain();
                l.stop();
            } finally {
                // Clear only our own line: stop() may have closed it already.
                if (line == l) line = null;
            }
        }
    }

    /** Minimal interrupt: stop and close the current line (if playing). Safe from any thread. */
    public void stop() {
        SourceDataLine l = line;
        if (l == null) return;
        try { l.stop(); } catch (Exception ignored) {}
        try { l.close(); } catch (Exception ignored) {}
    }
}
