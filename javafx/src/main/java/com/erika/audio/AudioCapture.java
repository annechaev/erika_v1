package com.erika.audio;

import java.util.function.Consumer;

/**
 * Streaming microphone capture, normalized to 16 kHz/mono/16-bit
 * little-endian PCM (the Sado streaming format).
 *
 * <p>With {@code rmsSilenceBreak=true} recording ends on silence after
 * speech; with {@code false} the caller ends it by word-silence VAD and
 * calls {@link #stop()}.
 */
public interface AudioCapture extends AutoCloseable {
    void stream(Consumer<byte[]> onChunk, Consumer<String> status,
                boolean rmsSilenceBreak) throws Exception;

    default void stream(Consumer<byte[]> onChunk, Consumer<String> status) throws Exception {
        stream(onChunk, status, true);
    }

    void stop();

    @Override
    void close();
}
