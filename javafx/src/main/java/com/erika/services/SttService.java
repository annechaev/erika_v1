package com.erika.services;

import com.erika.stt.SadoClient;
import com.erika.stt.StreamingRecognizer;

/** STT via the Sado sidecar (remote, over WebSocket). No local model. */
public final class SttService implements AutoCloseable {

    /**
     * New streaming recognition session: PCM 16 kHz/mono/16-bit chunks
     * are fed as they arrive, hypotheses come via {@link java.util.function.Consumer}.
     */
    public StreamingRecognizer newRecognizer() throws Exception {
        return SadoClient.connect();
    }

    @Override
    public void close() {
        // No local resources: Sado sessions are closed per-recognizer.
    }
}
