package com.erika.stt;

/** STT engine: Vosk (in-process) or Sado (remote sidecar over WebSocket). */
public enum SttEngine {
    /** Existing in-process Vosk small model. */
    vosk,
    /** Remote Sado sidecar (see {@code docker compose up sado-stt}), no local model needed. */
    sado
}
