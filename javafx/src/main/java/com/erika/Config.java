package com.erika;

import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Configuration. Priority: -D system property &gt; environment variable
 * &gt; {@code application.yml} (classpath, loaded via SnakeYAML) &gt; default.
 * If {@code application.yml} is missing or unreadable, built-in defaults
 * are used and startup continues.
 */
public final class Config {
    private Config() {}

    /** Parsed top-level YAML sections, or empty map when unavailable. */
    private static final Map<String, Object> YAML = loadYaml();

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadYaml() {
        try (InputStream in = Config.class.getResourceAsStream("/application.yml")) {
            if (in == null) return Collections.emptyMap();
            Object loaded = new Yaml().load(in);
            if (loaded instanceof Map<?, ?> map) return (Map<String, Object>) map;
        } catch (Exception ignored) {
            // Missing/unreadable/invalid YAML: fall back to defaults.
        }
        return Collections.emptyMap();
    }

    /** YAML lookup for a legacy property name, e.g. "ai.url" -&gt; ai.url. */
    private static String yamlForProp(String prop) {
        String[] key = switch (prop) {
            case "ai.url", "glimmer.url" -> new String[]{"ai", "url"};
            case "ai.model", "glimmer.model" -> new String[]{"ai", "model"};
            case "ai.timeout", "glimmer.timeout" -> new String[]{"ai", "timeout-ms"};
            case "ai.maxTokens", "glimmer.maxTokens" -> new String[]{"ai", "max-tokens"};
            case "ai.temperature", "glimmer.temperature" -> new String[]{"ai", "temperature"};
            case "ai.historyMaxPairs" -> new String[]{"ai", "history-max-pairs"};
            case "tts.schema" -> new String[]{"tts", "schema"};
            case "tts.host", "erika.tts.host" -> new String[]{"tts", "host"};
            case "tts.port", "erika.tts.port" -> new String[]{"tts", "port"};
            case "erika.tts.timeout" -> new String[]{"tts", "timeout-ms"};
            case "stt.sado-url" -> new String[]{"stt", "sado-url"};
            case "stt.sado-lang" -> new String[]{"stt", "sado-lang"};
            case "stt.sado-api-key" -> new String[]{"stt", "sado-api-key"};
            case "erika.silence.ms" -> new String[]{"session", "silence-ms"};
            case "search.mode" -> new String[]{"search", "mode"};
            case "search.enabled" -> new String[]{"search", "enabled"};
            case "search.backend" -> new String[]{"search", "backend"};
            case "search.timeoutMs" -> new String[]{"search", "timeout-ms"};
            case "search.maxResults" -> new String[]{"search", "max-results"};
            case "search.apiKey" -> new String[]{"search", "api-key"};
            case "search.browserCooldownMs" -> new String[]{"search", "browser-cooldown-ms"};
            default -> null;
        };
        if ("search.browserUrl".equals(prop)) {
            Object search = YAML.get("search");
            if (search instanceof Map<?, ?> s && s.get("browser") instanceof Map<?, ?> b) {
                Object v = b.get("url");
                return v == null ? null : resolveEnvPlaceholder(String.valueOf(v).trim());
            }
            return null;
        }
        if (key == null) return null;
        Object section = YAML.get(key[0]);
        if (!(section instanceof Map<?, ?> sec)) return null;
        Object v = sec.get(key[1]);
        return v == null ? null : resolveEnvPlaceholder(String.valueOf(v).trim());
    }

    /** Expands a whole-value "${VAR}" placeholder in YAML to the env value; empty/missing env resolves to null (as if unset). Non-placeholder values pass through unchanged. */
    private static String resolveEnvPlaceholder(String value) {
        if (value != null && value.matches("^\\$\\{[^}]+\\}$")) {
            String env = value.substring(2, value.length() - 1);
            String v = System.getenv(env);
            if (v != null && !v.isBlank()) return v.trim();
            return null;
        }
        return value;
    }

    private static boolean hasProp(String prop) {
        String v = System.getProperty(prop);
        return v != null && !v.isBlank();
    }

    private static boolean hasEnv(String env) {
        String v = System.getenv(env);
        return v != null && !v.isBlank();
    }

    public static String str(String prop, String env, String def) {
        String v = System.getProperty(prop);
        if (v != null && !v.isBlank()) return v.trim();
        v = System.getenv(env);
        if (v != null && !v.isBlank()) return v.trim();
        v = yamlForProp(prop);
        if (v != null && !v.isBlank()) return v;
        return def;
    }

    public static int num(String prop, String env, int def) {
        try { return Integer.parseInt(str(prop, env, String.valueOf(def))); }
        catch (NumberFormatException e) { return def; }
    }

    public static double dbl(String prop, String env, double def) {
        try { return Double.parseDouble(str(prop, env, String.valueOf(def))); }
        catch (NumberFormatException e) { return def; }
    }

    /** All -D properties first, then all env vars, then YAML, then null. */
    private static String firstSet(String[] props, String[] envs) {
        for (String p : props) {
            String v = System.getProperty(p);
            if (v != null && !v.isBlank()) return v.trim();
        }
        for (String e : envs) {
            String v = System.getenv(e);
            if (v != null && !v.isBlank()) return v.trim();
        }
        for (String p : props) {
            String v = yamlForProp(p);
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    /** Local AI address (llama-server / llama.cpp): -Dai.url / AI_URL,
     *  fallback -Dglimmer.url / GLIMMER_URL, then YAML ai.url.
     *  Default http://127.0.0.1:9931. */
    public static String aiUrl() {
        String v = firstSet(new String[]{"ai.url", "glimmer.url"}, new String[]{"AI_URL", "GLIMMER_URL"});
        return v != null ? v : "http://127.0.0.1:9931";
    }

    /** Alias for aiUrl() - kept for backward compatibility. */
    public static String glimmerUrl() { return aiUrl(); }

    /** Alias (the "model" field in the request) for the local model, e.g. gemma4-e4b. */
    public static String aiModel() {
        String v = firstSet(new String[]{"ai.model", "glimmer.model"}, new String[]{"AI_MODEL", "GLIMMER_MODEL"});
        return v != null ? v : "gemma4-e4b";
    }

    public static int aiTimeoutMs() {
        String v = firstSet(new String[]{"ai.timeout", "glimmer.timeout"}, new String[]{"AI_TIMEOUT", "GLIMMER_TIMEOUT"});
        if (v != null) { try { return Integer.parseInt(v.trim()); } catch (NumberFormatException ignored) {} }
        return 60_000;
    }

    /** 512: the system prompt asks for 1-2 short sentences (~30-50 tokens of
     *  Russian text), but 256 proved too tight for Gemma 4 E4B - even with
     *  thinking disabled, generation could be cut off by the budget
     *  (finish_reason="length") and return empty visible content. 512 gives
     *  headroom for short voice-assistant answers without a noticeable
     *  latency cost on the 1650 Ti, since generation stops at EOS anyway. */
    public static int aiMaxTokens() {
        String v = firstSet(new String[]{"ai.maxTokens", "glimmer.maxTokens"}, new String[]{"AI_MAX_TOKENS", "GLIMMER_MAX_TOKENS"});
        if (v != null) { try { return Integer.parseInt(v.trim()); } catch (NumberFormatException ignored) {} }
        return 512;
    }

    public static double aiTemperature() {
        String v = firstSet(new String[]{"ai.temperature", "glimmer.temperature"}, new String[]{"AI_TEMPERATURE", "GLIMMER_TEMPERATURE"});
        if (v != null) { try { return Double.parseDouble(v.trim()); } catch (NumberFormatException ignored) {} }
        return 0.7;
    }

    /** Dialog history window: keep all system messages + last N user/assistant pairs.
     *  -Dai.historyMaxPairs / AI_HISTORY_MAX_PAIRS / YAML ai.history-max-pairs. Default 3. */
    public static int aiHistoryMaxPairs() {
        String v = firstSet(new String[]{"ai.historyMaxPairs"}, new String[]{"AI_HISTORY_MAX_PAIRS"});
        if (v != null) { try { return Math.max(0, Integer.parseInt(v.trim())); } catch (NumberFormatException ignored) {} }
        return 3;
    }

    /** TTS URL scheme: -Dtts.schema / TTS_SCHEMA, then YAML tts.schema, default "http". */
    public static String ttsSchema() { return str("tts.schema", "TTS_SCHEMA", "http"); }

    /**
     * TTS server address, assembled from {@link #ttsSchema()} + {@link #ttsHost()}
     * + {@link #ttsPort()} (e.g. {@code http://localhost:9001}). The whole URL
     * may still be overridden via -Dtts.url / TTS_URL for backward
     * compatibility; YAML no longer provides a ready-made tts.url.
     */
    public static String ttsUrl() {
        String explicit = str("tts.url", "TTS_URL", null);
        if (explicit != null && !explicit.isBlank()) return explicit;
        return ttsSchema() + "://" + ttsHost() + ":" + ttsPort();
    }

    private static boolean ttsUrlExplicit() {
        return hasProp("tts.url") || hasEnv("TTS_URL");
    }

    public static String ttsHost() {
        if (ttsUrlExplicit()) {
            // Whole-URL override (-Dtts.url / TTS_URL) takes precedence over host/port.
            try {
                String h = java.net.URI.create(ttsUrl()).getHost();
                if (h != null && !h.isBlank()) return h;
            } catch (IllegalArgumentException ignored) {
                // invalid URL - fall back to host below
            }
        }
        String v = firstSet(new String[]{"erika.tts.host", "tts.host"},
                            new String[]{"ERIKA_TTS_HOST", "TTS_HOST"});
        return v != null ? v : "localhost";
    }

    public static int ttsPort() {
        if (ttsUrlExplicit()) {
            try {
                int p = java.net.URI.create(ttsUrl()).getPort();
                if (p > 0) return p;
            } catch (IllegalArgumentException ignored) {
                // fallback below
            }
        }
        String v = firstSet(new String[]{"erika.tts.port", "tts.port"},
                            new String[]{"ERIKA_TTS_PORT", "TTS_PORT"});
        if (v != null) { try { return Integer.parseInt(v.trim()); } catch (NumberFormatException ignored) {} }
        return 9001;
    }

    public static int ttsTimeoutMs() { return num("erika.tts.timeout", "ERIKA_TTS_TIMEOUT", 30_000); }

    /**
     * VAD: silence (no new recognized words) after the first word, after which
     * an utterance is considered finished and sent to the AI (ms).
     * -Derika.silence.ms / ERIKA_SILENCE_MS / YAML session.silence-ms. Default 2000 (2 s).
     * The timer is not started until the first non-empty STT hypothesis.
     */
    public static final int SILENCE_MS = silenceMs();
    /** Alias for {@link #SILENCE_MS}. */
    public static int silenceMs() { return num("erika.silence.ms", "ERIKA_SILENCE_MS", 2000); }

    /** Microphone sample rate - Sado streaming expects 16000 Hz. */
    public static final int SAMPLE_RATE = 16_000;
    /** RMS threshold for speech detection (0..1). */
    public static double silenceThreshold() { return 0.015; }
    /** Silence after speech starts, after which recording ends (seconds). */
    public static double silenceTimeoutSec() { return 1.2; }
    /** Maximum duration of a single request (seconds). */
    public static int maxCaptureSec() { return 30; }
    /** Streaming capture chunk size (ms): 20-50 ms for low partial-hypothesis latency. */
    public static int streamChunkMs() { return num("erika.chunk.ms", "ERIKA_CHUNK_MS", 30); }
    /** Streaming capture chunk size in bytes (PCM 16-bit/mono). */
    public static int streamChunkBytes() { return SAMPLE_RATE * 2 * streamChunkMs() / 1000; }

    /** Web search tool calling: -Dsearch.enabled / SEARCH_ENABLED, YAML search.enabled. Default true. */
    public static boolean searchEnabled() {
        String v = firstSet(new String[]{"search.enabled"}, new String[]{"SEARCH_ENABLED"});
        if (v == null) return true;
        return !v.equalsIgnoreCase("false") && !v.equals("0") && !v.equalsIgnoreCase("no");
    }

    /** Source of search results: "api" (existing backends, default) or "browser" (local /search server). */
    public static String searchMode() {
        String v = firstSet(new String[]{"search.mode"}, new String[]{"SEARCH_MODE"});
        return v != null ? v.trim().toLowerCase() : "api";
    }

    /** Base URL of the browser search server, e.g. http://localhost:9002. */
    public static String searchBrowserUrl() {
        return browserSearchUrl();
    }

    /** Base URL of the browser (CDP) search server, e.g. http://localhost:9002. */
    public static String browserSearchUrl() {
        String v = firstSet(new String[]{"search.browserUrl"}, new String[]{"SEARCH_BROWSER_URL"});
        if (v == null) {
            Object search = YAML.get("search");
            if (search instanceof Map<?, ?> s && s.get("browser") instanceof Map<?, ?> b
                    && b.get("url") != null) {
                v = String.valueOf(b.get("url"));
            }
        }
        return v != null ? v.trim().replaceAll("/+$", "") : "http://localhost:9002";
    }

    /** Base URL of the web-search service, e.g. http://localhost:9004 (Docker: http://web-search:9004). */
    public static String webSearchUrl() {
        String v = firstSet(new String[]{"search.webSearchUrl"}, new String[]{"WEB_SEARCH_URL"});
        if (v == null) {
            Object search = YAML.get("search");
            if (search instanceof Map<?, ?> s) {
                if (s.get("web-search") instanceof Map<?, ?> w && w.get("url") != null) {
                    v = String.valueOf(w.get("url"));
                } else if (s.get("url") != null) {
                    v = String.valueOf(s.get("url"));
                }
            }
        }
        return v != null ? v.trim().replaceAll("/+$", "") : "http://localhost:9004";
    }

    /**
     * Search backend: "exa" | "tavily" | "ddg" | "auto" route to the
     * web-search service (9004); "browser" routes to the CDP search server
     * (9002). Legacy "duckduckgo" also routes to web-search (provider ddg)
     * in the production constructor. Default "exa".
     */
    public static String searchBackend() {
        String v = firstSet(new String[]{"search.backend"}, new String[]{"SEARCH_BACKEND"});
        return v != null ? v.trim().toLowerCase() : "exa";
    }

    public static boolean isWebSearchBackend(String backend) {
        return "exa".equals(backend) || "tavily".equals(backend) || "ddg".equals(backend)
                || "auto".equals(backend) || "duckduckgo".equals(backend);
    }

    public static int searchTimeoutMs() {
        String v = firstSet(new String[]{"search.timeoutMs"}, new String[]{"SEARCH_TIMEOUT_MS"});
        if (v != null) { try { return Math.max(1, Integer.parseInt(v.trim())); } catch (NumberFormatException ignored) {} }
        return 20_000;
    }

    public static int searchMaxResults() {
        String v = firstSet(new String[]{"search.maxResults"}, new String[]{"SEARCH_MAX_RESULTS"});
        if (v != null) { try { return Math.max(1, Math.min(20, Integer.parseInt(v.trim()))); } catch (NumberFormatException ignored) {} }
        return 5;
    }

    /** How long (ms) to use only browser after an api non-200 fallback. Default 3_600_000 (1 h). */
    public static int searchBrowserCooldownMs() {
        String v = firstSet(new String[]{"search.browserCooldownMs"}, new String[]{"SEARCH_BROWSER_COOLDOWN_MS"});
        if (v != null) { try { return Math.max(0, Integer.parseInt(v.trim())); } catch (NumberFormatException ignored) {} }
        return 3_600_000;
    }

    /** LangChain4j debug: log AI requests/responses. -Dai.debug-log / AI_DEBUG_LOG, YAML ai.debug-log. Default false. */
    public static boolean aiDebugLog() {
        String v = firstSet(new String[]{"ai.debugLog", "ai.debug-log"}, new String[]{"AI_DEBUG_LOG"});
        if (v == null) return false;
        return v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("yes");
    }

    /** API key for keyed backends (Exa), via -Dsearch.apiKey > EXA_API_KEY > SEARCH_API_KEY > YAML search.api-key (which may be "${EXA_API_KEY}"). Never log it. Default null. */
    public static String searchApiKey() {
        String v = firstSet(new String[]{"search.apiKey"}, new String[]{"EXA_API_KEY", "SEARCH_API_KEY"});
        return v != null && !v.isBlank() ? v : null;
    }

    /** Sado sidecar base URL, e.g. http://localhost:7272 (WebSocket /v1/stream is appended). */
    public static String sadoUrl() {
        return str("stt.sado-url", "SADO_URL", "http://localhost:7272").replaceAll("/+$", "");
    }

    /** Sado language code for streaming, default "ru". */
    public static String sadoLang() { return str("stt.sado-lang", "SADO_LANG", "ru").trim().toLowerCase(); }

    /** Sado API key, only if the server was started with SADO_API_KEYS. Never log it. */
    public static String sadoApiKey() {
        String v = firstSet(new String[]{"stt.sado-api-key"}, new String[]{"SADO_API_KEY"});
        return v != null && !v.isBlank() ? v : null;
    }
}
