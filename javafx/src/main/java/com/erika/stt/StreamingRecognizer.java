package com.erika.stt;

import java.util.function.Consumer;

/** One live streaming recognition session (PCM 16 kHz / mono / 16-bit chunks). */
public interface StreamingRecognizer extends AutoCloseable {
    /** Feeds a chunk and, if the hypothesis changed and is non-empty, reports it via {@code onPartial}. */
    void accept(byte[] chunk, Consumer<String> onPartial);

    /** Final text (may be empty). */
    String finish();

    @Override
    void close();
}
