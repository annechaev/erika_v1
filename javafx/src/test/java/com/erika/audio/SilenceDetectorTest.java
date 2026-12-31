package com.erika.audio;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class SilenceDetectorTest {

    private static byte[] chunk(int samples, int value) {
        ByteBuffer buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) buf.putShort((short) value);
        return buf.array();
    }

    private static SilenceDetector detector() {
        return new SilenceDetector(0.015, 1.2, 16_000, 30);
    }

    @Test
    void silence_doesNotStartSpeech() {
        SilenceDetector d = detector();
        byte[] quiet = chunk(160, 0);
        for (int i = 0; i < 5; i++) {
            SilenceDetector.Result r = d.onChunk(quiet, quiet.length);
            assertFalse(r.speechStarted());
            assertFalse(r.shouldStop());
            assertNull(r.statusOrNull());
        }
    }

    @Test
    void loudChunk_startsSpeechAndEmitsStatus() {
        SilenceDetector d = detector();
        byte[] loud = chunk(160, 20_000);
        SilenceDetector.Result r = d.onChunk(loud, loud.length);
        assertTrue(r.speechStarted());
        assertFalse(r.shouldStop());
        assertEquals("Listening…", r.statusOrNull());
    }

    @Test
    void silenceAfterSpeech_beyondTimeout_stops() {
        SilenceDetector d = detector();
        byte[] loud = chunk(160, 20_000);
        d.onChunk(loud, loud.length);
        byte[] quiet = chunk(16_000, 0); // 1.0s of silence
        assertFalse(d.onChunk(quiet, quiet.length).shouldStop());
        assertTrue(d.onChunk(quiet, quiet.length).shouldStop()); // 2.0s >= 1.2s
    }

    @Test
    void loudChunk_resetsSilenceAccumulator() {
        SilenceDetector d = detector();
        byte[] loud = chunk(160, 20_000);
        byte[] quiet = chunk(16_000, 0);
        d.onChunk(loud, loud.length);
        assertFalse(d.onChunk(quiet, quiet.length).shouldStop()); // 1.0s
        d.onChunk(loud, loud.length); // reset
        assertFalse(d.onChunk(quiet, quiet.length).shouldStop()); // 1.0s again, not 2.0s
    }

    @Test
    void maxCaptureSec_deadlineStopsWithoutSleep() {
        AtomicLong now = new AtomicLong(1_000_000L);
        SilenceDetector d = new SilenceDetector(0.015, 1.2, 16_000, 30, now::get);
        byte[] quiet = chunk(160, 0);
        assertFalse(d.onChunk(quiet, quiet.length).shouldStop());
        now.set(1_000_000L + 30_000L + 1); // past deadline
        assertTrue(d.onChunk(quiet, quiet.length).shouldStop());
    }
}
