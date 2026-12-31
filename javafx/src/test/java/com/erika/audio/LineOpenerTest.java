package com.erika.audio;

import org.junit.jupiter.api.Test;

import javax.sound.sampled.AudioFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LineOpenerTest {

    private static AudioFormat fmt(float rate, int bits, int channels, boolean bigEndian,
                                   AudioFormat.Encoding enc) {
        int frameSize = bits / 8 * channels;
        return new AudioFormat(enc, rate, bits, channels, frameSize, rate, bigEndian);
    }

    @Test
    void isUsableFormat_notSpecifiedRate_isFalse() {
        AudioFormat f = fmt(-1f, 16, 1, false, AudioFormat.Encoding.PCM_SIGNED);
        assertFalse(LineOpener.isUsableFormat(f));
    }

    @Test
    void isUsableFormat_stereo44100_isTrue() {
        assertTrue(LineOpener.isUsableFormat(
                fmt(44_100f, 16, 2, false, AudioFormat.Encoding.PCM_SIGNED)));
    }

    @Test
    void isUsableFormat_nonPcm_isFalse() {
        assertFalse(LineOpener.isUsableFormat(
                fmt(16_000f, 16, 1, false, new AudioFormat.Encoding("TEST"))));
    }

    @Test
    void isUsableFormat_nullAndZeroChannels_areFalse() {
        assertFalse(LineOpener.isUsableFormat(null));
        assertFalse(LineOpener.isUsableFormat(
                fmt(16_000f, 16, 0, false, AudioFormat.Encoding.PCM_SIGNED)));
    }

    @Test
    void candidateFormats_prefersTargetFormat() {
        List<AudioFormat> candidates = LineOpener.candidateFormats(List.of(
                fmt(44_100f, 16, 2, false, AudioFormat.Encoding.PCM_SIGNED),
                fmt(16_000f, 16, 1, false, AudioFormat.Encoding.PCM_SIGNED),
                fmt(8_000f, 8, 1, false, AudioFormat.Encoding.PCM_UNSIGNED)));
        assertEquals(3, candidates.size());
        assertEquals(16_000f, candidates.get(0).getSampleRate());
        assertEquals(1, candidates.get(0).getChannels());
    }

    @Test
    void candidateFormats_synthesizesConcreteFromTemplate() {
        AudioFormat template = fmt(-1f, 16, 1, false, AudioFormat.Encoding.PCM_SIGNED);
        assertTrue(LineOpener.isTemplate(template));
        List<AudioFormat> candidates = LineOpener.candidateFormats(List.of(template));
        assertFalse(candidates.isEmpty());
        assertEquals(16_000f, candidates.get(0).getSampleRate());
    }

    @Test
    void isTemplate_requiresNoRateAndConcreteFrame() {
        assertTrue(LineOpener.isTemplate(
                fmt(-1f, 16, 2, false, AudioFormat.Encoding.PCM_SIGNED)));
        assertFalse(LineOpener.isTemplate(
                fmt(44_100f, 16, 2, false, AudioFormat.Encoding.PCM_SIGNED)));
        assertFalse(LineOpener.isTemplate(null));
    }

    @Test
    void formatScore_targetFormatIsBest() {
        double target = LineOpener.formatScore(
                fmt(16_000f, 16, 1, false, AudioFormat.Encoding.PCM_SIGNED));
        double stereo = LineOpener.formatScore(
                fmt(44_100f, 16, 2, false, AudioFormat.Encoding.PCM_SIGNED));
        double bigEndian = LineOpener.formatScore(
                fmt(16_000f, 16, 1, true, AudioFormat.Encoding.PCM_SIGNED));
        assertTrue(target < stereo);
        assertTrue(target < bigEndian);
    }
}
