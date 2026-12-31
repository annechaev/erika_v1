package com.erika.audio;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.*;

class PcmConverterTest {

    private static byte[] le16(int... values) {
        ByteBuffer buf = ByteBuffer.allocate(values.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : values) buf.putShort((short) v);
        return buf.array();
    }

    @Test
    void targetFormat_returnsNull() {
        AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 16_000f, 16, 1, 2, 16_000f, false);
        assertNull(PcmConverter.forFormat(target));
    }

    @Test
    void eightBitUnsigned_mono16k_to16BitSigned() {
        // 8-bit unsigned: 128 = silence, 255 = max positive, 0 = min negative.
        AudioFormat f = new AudioFormat(AudioFormat.Encoding.PCM_UNSIGNED, 16_000f, 8, 1, 1, 16_000f, false);
        PcmConverter c = PcmConverter.forFormat(f);
        assertNotNull(c);
        byte[] in = {(byte) 128, (byte) 255, (byte) 0, (byte) 128};
        byte[] out = c.convert(in, in.length);
        assertEquals(8, out.length);
        ByteBuffer buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0, buf.getShort());            // (128-128)*256
        assertEquals(32_512, buf.getShort());       // (255-128)*256
        assertEquals(-32_768, buf.getShort());      // (0-128)*256
        assertEquals(0, buf.getShort());
    }

    @Test
    void stereo44100_toMono16000_lengthAndNoOverflow() {
        AudioFormat f = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 44_100f, 16, 2, 4, 44_100f, false);
        PcmConverter c = PcmConverter.forFormat(f);
        assertNotNull(c);
        // 44.1 frames of constant loud stereo signal.
        byte[] in = new byte[44_100 * 4];
        for (int fr = 0; fr < 44_100; fr++) {
            ByteBuffer.wrap(in, fr * 4, 4).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 20_000).putShort((short) 20_000);
        }
        byte[] out = c.convert(in, in.length);
        // ratio 44100/16000 = 2.75625 → ~16k output samples, no NaN/garbage.
        assertEquals(16_000, out.length / 2);
        assertTrue(out.length % 2 == 0);
        ByteBuffer buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        while (buf.hasRemaining()) {
            short s = buf.getShort();
            assertTrue(s >= Short.MIN_VALUE && s <= Short.MAX_VALUE);
            assertEquals(20_000, s); // constant input → constant (clamped) output
        }
    }

    @Test
    void stereo_mixesChannelsByAveraging() {
        AudioFormat f = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 16_000f, 16, 2, 4, 16_000f, false);
        PcmConverter c = PcmConverter.forFormat(f);
        byte[] in = le16(10_000, 0); // L=10000, R=0 → average 5000
        byte[] out = c.convert(in, in.length);
        assertEquals(2, out.length);
        assertEquals(5_000, ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).getShort());
    }
}
