package com.erika.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CompatTest {
    @Test void ttsPortDerived() {
        assertEquals(ErikaProperties.INSTANCE.tts.port, ErikaProperties.ttsPort());
    }

    @Test void sadoUrlDerived() {
        assertEquals("http://localhost:7272", ErikaProperties.sadoUrl());
    }

    @Test void searchBackendIsWebSearchBackend() {
        assertTrue(ErikaProperties.isWebSearchBackend("exa"));
        assertTrue(ErikaProperties.isWebSearchBackend("duckduckgo"));
        assertFalse(ErikaProperties.isWebSearchBackend("unknown"));
    }

    @Test void wakeEnabledDefault() {
        assertTrue(ErikaProperties.INSTANCE.wake.enabled);
    }

    @Test void constantsPreserved() {
        assertEquals(16000, ErikaProperties.SAMPLE_RATE);
        assertEquals(0.015, ErikaProperties.silenceThreshold(), 1e-9);
        assertEquals(1.2, ErikaProperties.silenceTimeoutSec(), 1e-9);
        assertEquals(30, ErikaProperties.maxCaptureSec());
    }
}
