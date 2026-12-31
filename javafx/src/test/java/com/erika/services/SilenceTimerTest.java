package com.erika.services;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SilenceTimerTest {
    @Test void firesAfterOnSpeechAndPause() throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        SilenceTimer t = new SilenceTimer(latch::countDown, 50L);
        try {
            t.start(); t.onSpeech();
            assertTrue(latch.await(2, TimeUnit.SECONDS));
        } finally { t.shutdown(); }
    }
    @Test void cancelPreventsFire() throws Exception {
        AtomicInteger fires = new AtomicInteger();
        SilenceTimer t = new SilenceTimer(fires::incrementAndGet, 50L);
        try {
            t.start(); t.onSpeech(); t.cancel();
            Thread.sleep(150);
            assertEquals(0, fires.get());
        } finally { t.shutdown(); }
    }
    @Test void rapidOnSpeechFiresOnce() throws Exception {
        AtomicInteger fires = new AtomicInteger();
        CountDownLatch latch = new CountDownLatch(1);
        SilenceTimer t = new SilenceTimer(() -> { fires.incrementAndGet(); latch.countDown(); }, 50L);
        try {
            t.start();
            for (int i = 0; i < 5; i++) { t.onSpeech(); Thread.sleep(10); }
            assertTrue(latch.await(2, TimeUnit.SECONDS));
            Thread.sleep(120);
            assertEquals(1, fires.get());
        } finally { t.shutdown(); }
    }
    @Test void noFireBeforeFirstSpeech() throws Exception {
        AtomicInteger fires = new AtomicInteger();
        SilenceTimer t = new SilenceTimer(fires::incrementAndGet, 50L);
        try {
            t.start(); Thread.sleep(150);
            assertEquals(0, fires.get());
        } finally { t.shutdown(); }
    }
}
