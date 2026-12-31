package com.erika.audio;

import javax.sound.sampled.AudioFormat;

/**
 * Converts incoming PCM (any sample rate / channel count / 8- or
 * 16-bit / either byte order) to 16 kHz/mono/16-bit little-endian.
 * Channels are mixed by averaging; resampling is linear interpolation.
 *
 * <p>Extracted verbatim from the former inner {@code Converter} of
 * {@link MicrophoneCapture}; {@link #forFormat(AudioFormat)} returns
 * {@code null} when the input already matches the target format.
 */
public final class PcmConverter {
    private final float inRate;
    private final int channels;
    private final int bits;
    private final boolean bigEndian;
    private final boolean unsigned;
    private final int frameSize;
    private double nextPos = 0.0;      // position in input samples, across chunks
    private float prevSample = 0f;     // last sample of the previous chunk
    private boolean havePrev;

    private PcmConverter(AudioFormat f) {
        inRate = f.getSampleRate();
        channels = Math.max(1, f.getChannels());
        bits = f.getSampleSizeInBits();
        bigEndian = f.isBigEndian();
        unsigned = f.getEncoding() == AudioFormat.Encoding.PCM_UNSIGNED;
        frameSize = Math.max(1, f.getFrameSize());
    }

    static PcmConverter forFormat(AudioFormat f) {
        if (f.getSampleRate() == 16_000f && f.getChannels() == 1
                && f.getSampleSizeInBits() == 16 && !f.isBigEndian()
                && f.getEncoding() == AudioFormat.Encoding.PCM_SIGNED) {
            return null; // already target format
        }
        return new PcmConverter(f);
    }

    public byte[] convert(byte[] in, int n) {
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
        double ratio = inRate / 16_000.0; // input samples per output sample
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
