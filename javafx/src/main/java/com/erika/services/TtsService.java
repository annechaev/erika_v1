package com.erika.services;

import com.erika.clients.TtsClient;

/** Thin service wrapper over {@link TtsClient} (Python TTS, NDJSON/TCP). No UI knowledge. */
public final class TtsService {
    private final TtsClient client;

    public TtsService() { this(new TtsClient()); }

    public TtsService(TtsClient client) { this.client = client; }

    public boolean ping() { return client.ping(); }

    public TtsClient.AudioData synthesize(String text) throws Exception {
        return client.synthesize(text);
    }
}
