package com.erika.config;

import java.util.List;

/**
 * POJO configuration (Spring-style, without Spring). Defaults live in
 * field initializers. Binding is done by {@link ConfigBinder}; priority:
 * -D &gt; env &gt; application.yml (erika.* or legacy sections) &gt; default.
 *
 * Inventory (formerly Config.* accessors): aiUrl/glimmerUrl, aiModel,
 * aiTimeoutMs, aiMaxTokens, aiTemperature, aiHistoryMaxPairs, ttsSchema,
 * ttsUrl, ttsHost, ttsPort, ttsTimeoutMs, silenceMs (Session),
 * searchEnabled, searchMode, searchBrowserUrl, browserSearchUrl,
 * webSearchUrl, searchBackend, searchTimeoutMs, searchMaxResults,
 * searchBrowserCooldownMs, aiDebugLog, searchApiKey, sadoUrl, sadoLang,
 * sadoApiKey. streamChunkMs is kept as a Session field (chunk-ms).
 * Constants (SAMPLE_RATE, silenceThreshold, silenceTimeoutSec,
 * maxCaptureSec) are NOT config; they live here as static members.
 */
public final class ErikaProperties {
    public static final ErikaProperties INSTANCE = ConfigBinder.load(ErikaProperties.class);

    static {
        System.out.println("Config loaded: ai.url=" + INSTANCE.ai.url + ", tts.port=" + ttsPort()
                + ", sado.url=" + sadoUrl() + ", wake.enabled=" + INSTANCE.wake.enabled);
    }

    /** Microphone sample rate - Sado streaming expects 16000 Hz. */
    public static final int SAMPLE_RATE = 16_000;
    /** RMS threshold for speech detection (0..1). */
    public static double silenceThreshold() { return 0.015; }
    /** Silence after speech starts, after which recording ends (seconds). */
    public static double silenceTimeoutSec() { return 1.2; }
    /** Maximum duration of a single request (seconds). */
    public static int maxCaptureSec() { return 30; }
    public static final int SILENCE_MS = INSTANCE.session.silenceMs;
    public static int streamChunkBytes() { return SAMPLE_RATE * 2 * INSTANCE.session.streamChunkMs / 1000; }

    public static String ttsUrl() {
        if (INSTANCE.tts.url != null && !INSTANCE.tts.url.isBlank()) return INSTANCE.tts.url;
        return INSTANCE.tts.schema + "://" + ttsHost() + ":" + ttsPort();
    }
    public static String ttsHost() {
        if (INSTANCE.tts.url != null && !INSTANCE.tts.url.isBlank()) {
            try { String h = java.net.URI.create(INSTANCE.tts.url).getHost(); if (h != null && !h.isBlank()) return h; }
            catch (IllegalArgumentException ignored) {}
        }
        return INSTANCE.tts.host;
    }
    public static int ttsPort() {
        if (INSTANCE.tts.url != null && !INSTANCE.tts.url.isBlank()) {
            try { int p = java.net.URI.create(INSTANCE.tts.url).getPort(); if (p > 0) return p; }
            catch (IllegalArgumentException ignored) {}
        }
        return INSTANCE.tts.port;
    }
    public static String browserSearchUrl() { return stripTrailingSlashes(INSTANCE.search.browserUrl); }
    public static String webSearchUrl() { return stripTrailingSlashes(INSTANCE.search.webSearchUrl); }
    public static String sadoUrl() { return stripTrailingSlashes(INSTANCE.stt.sadoUrl); }
    public static boolean isWebSearchBackend(String backend) {
        return "exa".equals(backend) || "tavily".equals(backend) || "ddg".equals(backend)
                || "auto".equals(backend) || "duckduckgo".equals(backend);
    }
    private static String stripTrailingSlashes(String v) {
        return v == null ? null : v.trim().replaceAll("/+$", "");
    }

    public Ai ai = new Ai();
    public Tts tts = new Tts();
    public Stt stt = new Stt();
    public Search search = new Search();
    public Session session = new Session();
    public Wake wake = new Wake();

    public static final class Ai {
        @ConfigKey(value = "ai.url", aliases = {"glimmer.url"}, env = "AI_URL", envAliases = {"GLIMMER_URL"}, yamlPath = "url")
        public String url = "http://127.0.0.1:9931";
        @ConfigKey(value = "ai.model", aliases = {"glimmer.model"}, env = "AI_MODEL", envAliases = {"GLIMMER_MODEL"}, yamlPath = "model")
        public String model = "gemma4-e4b";
        @ConfigKey(value = "ai.timeout", aliases = {"glimmer.timeout"}, env = "AI_TIMEOUT", envAliases = {"GLIMMER_TIMEOUT"}, yamlPath = "timeout-ms")
        public int timeoutMs = 60_000;
        @ConfigKey(value = "ai.maxTokens", aliases = {"glimmer.maxTokens"}, env = "AI_MAX_TOKENS", envAliases = {"GLIMMER_MAX_TOKENS"}, yamlPath = "max-tokens")
        public int maxTokens = 512;
        @ConfigKey(value = "ai.temperature", aliases = {"glimmer.temperature"}, env = "AI_TEMPERATURE", envAliases = {"GLIMMER_TEMPERATURE"}, yamlPath = "temperature")
        public double temperature = 0.7;
        @ConfigKey(value = "ai.historyMaxPairs", env = "AI_HISTORY_MAX_PAIRS", yamlPath = "history-max-pairs")
        public int historyMaxPairs = 3;
        @ConfigKey(value = "ai.debugLog", aliases = {"ai.debug-log"}, env = "AI_DEBUG_LOG", yamlPath = "debug-log")
        public boolean debugLog = false;
        @Override public String toString() {
            return "Ai{url=" + url + ", model=" + model + ", timeoutMs=" + timeoutMs + ", maxTokens=" + maxTokens
                    + ", temperature=" + temperature + ", historyMaxPairs=" + historyMaxPairs + ", debugLog=" + debugLog + "}";
        }
    }

    public static final class Tts {
        @ConfigKey(value = "tts.schema", env = "TTS_SCHEMA", yamlPath = "schema")
        public String schema = "http";
        /** Whole-URL override (-Dtts.url / TTS_URL); when set, host/port derive from it. */
        @ConfigKey(value = "tts.url", env = "TTS_URL")
        public String url = null;
        @ConfigKey(value = "erika.tts.host", aliases = {"tts.host"}, env = "ERIKA_TTS_HOST", envAliases = {"TTS_HOST"}, yamlPath = "host")
        public String host = "localhost";
        @ConfigKey(value = "erika.tts.port", aliases = {"tts.port"}, env = "ERIKA_TTS_PORT", envAliases = {"TTS_PORT"}, yamlPath = "port")
        public int port = 9001;
        @ConfigKey(value = "erika.tts.timeout", env = "ERIKA_TTS_TIMEOUT", yamlPath = "timeout-ms")
        public int timeoutMs = 30_000;
        @Override public String toString() {
            return "Tts{schema=" + schema + ", url=" + url + ", host=" + host + ", port=" + port + ", timeoutMs=" + timeoutMs + "}";
        }
    }

    public static final class Stt {
        @ConfigKey(value = "stt.sado-url", env = "SADO_URL", yamlPath = "sado-url")
        public String sadoUrl = "http://localhost:7272";
        @ConfigKey(value = "stt.sado-lang", env = "SADO_LANG", yamlPath = "sado-lang")
        public String sadoLang = "ru";
        @ConfigKey(value = "stt.sado-api-key", env = "SADO_API_KEY", yamlPath = "sado-api-key", secret = true)
        public String sadoApiKey = null;
        @Override public String toString() {
            return "Stt{sadoUrl=" + sadoUrl + ", sadoLang=" + sadoLang + ", sadoApiKey=" + (sadoApiKey != null ? "***" : null) + "}";
        }
    }

    public static final class Search {
        @ConfigKey(value = "search.enabled", env = "SEARCH_ENABLED", yamlPath = "enabled")
        public boolean enabled = true;
        @ConfigKey(value = "search.mode", env = "SEARCH_MODE", yamlPath = "mode")
        public String mode = "api";
        @ConfigKey(value = "search.browserUrl", env = "SEARCH_BROWSER_URL", yamlPath = "browser.url")
        public String browserUrl = "http://localhost:9002";
        @ConfigKey(value = "search.webSearchUrl", env = "WEB_SEARCH_URL", yamlPath = "web-search.url")
        public String webSearchUrl = "http://localhost:9004";
        @ConfigKey(value = "search.backend", env = "SEARCH_BACKEND", yamlPath = "backend")
        public String backend = "exa";
        @ConfigKey(value = "search.timeoutMs", env = "SEARCH_TIMEOUT_MS", yamlPath = "timeout-ms")
        public int timeoutMs = 20_000;
        @ConfigKey(value = "search.maxResults", env = "SEARCH_MAX_RESULTS", yamlPath = "max-results")
        public int maxResults = 5;
        @ConfigKey(value = "search.browserCooldownMs", env = "SEARCH_BROWSER_COOLDOWN_MS", yamlPath = "browser-cooldown-ms")
        public int browserCooldownMs = 3_600_000;
        @ConfigKey(value = "search.apiKey", env = "EXA_API_KEY", envAliases = {"SEARCH_API_KEY"}, yamlPath = "api-key", secret = true)
        public String apiKey = null;
        @Override public String toString() {
            return "Search{enabled=" + enabled + ", mode=" + mode + ", browserUrl=" + browserUrl + ", webSearchUrl=" + webSearchUrl
                    + ", backend=" + backend + ", timeoutMs=" + timeoutMs + ", maxResults=" + maxResults
                    + ", browserCooldownMs=" + browserCooldownMs + ", apiKey=" + (apiKey != null ? "***" : null) + "}";
        }
    }

    public static final class Session {
        @ConfigKey(value = "erika.silence.ms", env = "ERIKA_SILENCE_MS", yamlPath = "silence-ms")
        public int silenceMs = 2000;
        @ConfigKey(value = "erika.chunk.ms", env = "ERIKA_CHUNK_MS", yamlPath = "chunk-ms")
        public int streamChunkMs = 30;
        @Override public String toString() {
            return "Session{silenceMs=" + silenceMs + ", streamChunkMs=" + streamChunkMs + "}";
        }
    }

    public static final class Wake {
        @ConfigKey(value = "wake.enabled", env = "WAKE_ENABLED", yamlPath = "enabled")
        public boolean enabled = true;
        @Override public String toString() {
            return "Wake{enabled=" + enabled + "}";
        }
    }

    @Override public String toString() {
        // Mask secrets (ConfigBinder.describe). Nested classes use their own toString.
        return "ErikaProperties{ai=" + ai + ", tts=" + tts + ", stt=" + stt
                + ", search=" + search + ", session=" + session + ", wake=" + wake + "}";
    }
}
