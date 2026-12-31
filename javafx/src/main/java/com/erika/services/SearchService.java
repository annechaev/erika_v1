package com.erika.services;

import com.erika.config.ErikaProperties;

import com.erika.dto.JsonConfig;
import com.erika.dto.SearchDtos;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Keyless web search for the {@code web_search} tool. Default backend is
 * DuckDuckGo's HTML results page (no API key); {@code search.backend=exa}
 * switches to the Exa API, which requires {@code SEARCH_API_KEY}.
 *
 * <p>Failures never escape: an unavailable backend yields an empty list, so the
 * caller can feed "no results" back to the model and the session keeps going.
 * Logs contain only the backend, query length, result count and elapsed time
 * — never the query text or any key.</p>
 */
public final class SearchService {

    public record Result(String title, String snippet, String url) {}

    private static final String DUCKDUCKGO_HTML = "https://html.duckduckgo.com/html/";
    private static final String DUCKDUCKGO_LITE = "https://lite.duckduckgo.com/lite/";
    private static final String EXA_SEARCH = "https://api.exa.ai/search";

    private final HttpClient http;
    private final String mode;
    private final String backend;
    private final String apiUrl;
    private final String apiLiteUrl;
    private final String browserUrl;
    /** Base URL of the web-search service (9004), or null for legacy direct-API mode. */
    private final String webSearchUrl;
    private final long cooldownMs;
    private final int maxResults;
    private final int timeoutMs;
    /** In-memory only (reset on restart): epoch ms until which api is bypassed. */
    private final AtomicLong browserCooldownUntil = new AtomicLong(0);
    private static final ObjectMapper JSON = JsonConfig.mapper();

    /**
     * Announced synchronously (playback completes) before a browser search
     * starts, so the user hears "Сейчас поищу" before the slow fetch. Default
     * no-op: {@code SearchService} stays a pure HTTP component and tests are
     * unaffected. Only the caller (SessionService) wires TTS/audio.
     */
    @FunctionalInterface
    public interface BrowserSearchAnnouncer { void announce(); }

    private volatile BrowserSearchAnnouncer browserAnnouncer = () -> {};

    public void setBrowserAnnouncer(BrowserSearchAnnouncer announcer) {
        this.browserAnnouncer = announcer == null ? () -> {} : announcer;
    }

    private void announceBrowserSearch() {
        try {
            browserAnnouncer.announce();
        } catch (Exception e) {
            // Announcing must never fail or delay the search itself.
            System.out.println("[search] browser-search announcer failed: " + e);
        }
    }

    public SearchService() {
        this(ErikaProperties.INSTANCE.search.mode, ErikaProperties.INSTANCE.search.backend, DUCKDUCKGO_HTML,
                DUCKDUCKGO_LITE, ErikaProperties.browserSearchUrl(), ErikaProperties.webSearchUrl(),
                ErikaProperties.INSTANCE.search.browserCooldownMs, ErikaProperties.INSTANCE.search.maxResults,
                ErikaProperties.INSTANCE.search.timeoutMs);
    }

    /** Test constructor: explicit endpoints/mode instead of reading ErikaProperties.
     *  webSearchUrl=null -> direct Exa/DuckDuckGo APIs (legacy behaviour). */
    public SearchService(String mode, String backend, String apiUrl, String apiLiteUrl,
                         String browserUrl, String webSearchUrl,
                         long cooldownMs, int maxResults, int timeoutMs) {
        this.mode = mode == null ? "api" : mode;
        this.backend = backend == null ? "duckduckgo" : backend;
        this.apiUrl = apiUrl;
        this.apiLiteUrl = apiLiteUrl;
        this.browserUrl = browserUrl;
        this.webSearchUrl = webSearchUrl;
        this.cooldownMs = Math.max(0, cooldownMs);
        this.maxResults = Math.max(1, maxResults);
        this.timeoutMs = Math.max(1, timeoutMs);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(this.timeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Test visibility: whether the api->browser cooldown is currently active. */
    public boolean isInCooldown() {
        return browserCooldownUntil.get() > System.currentTimeMillis();
    }

    /** Activate cooldown idempotently: only the first activation logs; concurrent triggers keep the later expiry. */
    private void activateCooldown() {
        long now = System.currentTimeMillis();
        long until = now + cooldownMs;
        long prev = browserCooldownUntil.getAndUpdate(cur -> Math.max(cur, until));
        if (prev <= now) {
            System.out.println("[search] browser cooldown activated until " + until
                    + " (" + cooldownMs + " ms, in-memory only)");
        }
    }

    private boolean expireCooldownIfNeeded() {
        long until = browserCooldownUntil.get();
        if (until > 0 && System.currentTimeMillis() >= until) {
            if (browserCooldownUntil.compareAndSet(until, 0)) {
                System.out.println("[search] browser cooldown expired, api available again");
            }
            return false;
        }
        return until > 0;
    }

    /** Search, returning at most {@code maxResults} results. Never throws. */
    public List<Result> search(String query) {
        if (query == null || query.isBlank()) return List.of();
        long started = System.currentTimeMillis();
        boolean inCooldown = expireCooldownIfNeeded();
        if ("browser".equals(backend) || (mode.equals("browser") && !useWebSearchService()) || inCooldown) {
            String backend = "browser";
            if (inCooldown) System.out.println("[search] cooldown active, using browser");
            announceBrowserSearch();
            try {
                List<Result> results = searchBrowser(query);
                logResult(backend, query, results, started);
                return results;
            } catch (HttpTimeoutException | ConnectException e) {
                System.out.println("[search] backend=browser unavailable (timeout/connect): " + e.getMessage());
                return List.of();
            } catch (IOException e) {
                System.out.println("[search] backend=browser request failed: " + e.getMessage());
                return List.of();
            } catch (Exception e) {
                System.out.println("[search] backend=browser failed: " + e);
                return List.of();
            }
        }
        if (useWebSearchService()) {
            try {
                ApiResult web = searchWebService(query);
                System.out.println("[search] web-search (" + this.backend + ") returned HTTP " + web.status());
                if (web.status() >= 400 && web.status() < 500) {
                    // Валидационная ошибка контракта (400/422 и др. 4xx) — не сбой
                    // провайдера: одна попытка, один лог с detail, без fallback и без ретрая.
                    System.err.println("[search] ERROR web-search (" + this.backend
                            + ") HTTP " + web.status() + " (no fallback, no retry): "
                            + truncate(web.body() == null ? "" : web.body(), 500));
                    return List.of();
                }
                if (web.status() != 200) {
                    System.out.println("[search] web-search (" + this.backend + ") returned HTTP "
                            + web.status() + ", falling back to browser");
                    return fallbackToBrowser(query, started, this.backend);
                }
                logResult(this.backend, query, web.results(), started);
                return web.results();
            } catch (HttpTimeoutException | ConnectException e) {
                System.out.println("[search] web-search (" + this.backend
                        + ") unavailable (timeout/connect): " + e.getMessage());
                if ("auto".equals(this.backend)) return fallbackToBrowser(query, started, "auto");
                return List.of();
            } catch (IOException e) {
                System.out.println("[search] web-search (" + this.backend + ") request failed: " + e.getMessage());
                if ("auto".equals(this.backend)) return fallbackToBrowser(query, started, "auto");
                return List.of();
            } catch (Exception e) {
                System.out.println("[search] web-search (" + this.backend + ") failed: " + e);
                if ("auto".equals(this.backend)) return fallbackToBrowser(query, started, "auto");
                return List.of();
            }
        }
        // api mode, no cooldown: non-200 -> fallback to browser + cooldown. 200 (even empty) -> no fallback.
        String backend = this.backend;
        try {
            ApiResult api = switch (backend) {
                case "exa" -> searchExa(query);
                default -> searchDuckDuckGo(query);
            };
            System.out.println("[search] api (" + backend + ") returned HTTP " + api.status());
            if (api.status() != 200) {
                System.out.println("[search] api (" + backend + ") returned HTTP " + api.status() + ", falling back to browser");
                activateCooldown();
                announceBrowserSearch();
                try {
                    List<Result> results = searchBrowser(query);
                    logResult("browser (fallback from " + backend + ")", query, results, started);
                    return results;
                } catch (Exception e) {
                    System.out.println("[search] backend=browser (fallback) failed: " + e);
                    return List.of();
                }
            }
            logResult(backend, query, api.results(), started);
            return api.results();
        } catch (HttpTimeoutException | ConnectException e) {
            System.out.println("[search] backend=" + backend + " unavailable (timeout/connect): " + e.getMessage());
            return List.of();
        } catch (IOException e) {
            System.out.println("[search] backend=" + backend + " request failed: " + e.getMessage());
            return List.of();
        } catch (Exception e) {
            System.out.println("[search] backend=" + backend + " failed: " + e);
            return List.of();
        }
    }

    private boolean isWebSearchBackend() {
        return ErikaProperties.isWebSearchBackend(backend);
    }

    private boolean useWebSearchService() {
        return webSearchUrl != null && !webSearchUrl.isBlank() && isWebSearchBackend();
    }

    /** Provider name for the web-search service: legacy "duckduckgo" maps to "ddg". */
    private String webSearchProvider() {
        return "duckduckgo".equals(backend) ? "ddg" : backend;
    }

    private ApiResult searchWebService(String query) throws IOException, InterruptedException {
        String url = webSearchUrl + "/search";
        String body;
        try { body = JSON.writeValueAsString(new SearchDtos.Request(query.trim(), webSearchProvider())); }
        catch (JsonProcessingException e) { throw new IOException("Failed to serialize search request", e); }
        System.out.println("[search] POST " + url + " (backend=" + backend + ")");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) return new ApiResult(resp.statusCode(), List.of(), resp.body());
        return new ApiResult(200, parseWebSearch(resp.body()));
    }

    private List<Result> parseWebSearch(String json) {
        try {
            SearchDtos.Response resp = JSON.readValue(json, SearchDtos.Response.class);
            if (resp == null || resp.results() == null) return List.of();
            List<Result> out = new ArrayList<>();
            for (SearchDtos.Result r : resp.results()) {
                if (out.size() >= maxResults) break;
                out.add(new Result(r.title(), truncate(r.snippetOrContent().replaceAll("\s+", " "), 300), r.url()));
            }
            return out;
        } catch (JsonProcessingException e) {
            System.out.println("[search] web-search response parse failed: " + e.getMessage() + " body=" + truncate(json, 200));
            return List.of();
        }
    }

    private List<Result> fallbackToBrowser(String query, long started, String fromBackend) {
        announceBrowserSearch();
        try {
            List<Result> results = searchBrowser(query);
            logResult("browser (fallback from " + fromBackend + ")", query, results, started);
            return results;
        } catch (Exception e) {
            System.out.println("[search] backend=browser (fallback from " + fromBackend + ") failed: " + e);
            return List.of();
        }
    }

    private void logResult(String backend, String query, List<Result> results, long started) {
        System.out.println("[search] backend=" + backend + ", query length=" + query.trim().length()
                + ", results=" + results.size() + ", elapsed=" + (System.currentTimeMillis() - started) + " ms");
    }

    /** API outcome: HTTP status + parsed results (results only meaningful on 200). */
    private record ApiResult(int status, List<Result> results, String body) {
        ApiResult(int status, List<Result> results) { this(status, results, null); }
    }

    /** Raw browser page text for {@code query} (no truncation), or null if unavailable. */
    public String searchBrowserText(String query) {
        if (query == null || query.isBlank()) return null;
        // Synchronous browser path (SessionService.askAiWithBrowserContext):
        // announce BEFORE fetching so the phrase plays first.
        announceBrowserSearch();
        try {
            var resp = httpSendBrowser(query.trim());
            System.out.println("[search] browser POST " + browserUrl
                    + "/search status=" + resp.statusCode());
            if (resp.statusCode() != 200) {
                System.out.println("[search] browser server error HTTP " + resp.statusCode()
                        + ": " + truncate(resp.body() == null ? "" : resp.body(), 200));
                return null;
            }
            String html = parseBrowserHtml(resp.body());
            if (html == null) {
                System.out.println("[search] browser response has no \"html\" field");
                return null;
            }
            return org.jsoup.Jsoup.parse(html).text().replaceAll("\\s+", " ").trim();
        } catch (HttpTimeoutException e) {
            System.out.println("[search] browser request timed out after " + timeoutMs + " ms");
            return null;
        } catch (ConnectException e) {
            System.out.println("[search] browser server unavailable at " + browserUrl + ": " + e.getMessage());
            return null;
        } catch (Exception e) {
            System.out.println("[search] browser text failed: " + e);
            return null;
        }
    }

    private java.net.http.HttpResponse<String> httpSendBrowser(String q) throws IOException, InterruptedException {
        String url = browserUrl + "/search";
        String body;
        try { body = JSON.writeValueAsString(new SearchDtos.BrowserRequest(q)); }
        catch (JsonProcessingException e) { throw new IOException("Failed to serialize browser request", e); }
        System.out.println("[search] POST " + url + " Content-Type: application/json; charset=UTF-8");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String parseBrowserHtml(String json) {
        try { return JSON.readValue(json, SearchDtos.BrowserResponse.class).html(); }
        catch (Exception e) {
            System.out.println("[search] browser response parse failed: " + e.getMessage() + " body=" + truncate(json, 200));
            return null;
        }
    }

    /** Render results as plain text for a {@code "tool"} role message. */
    public static String formatForTool(List<Result> results) {
        if (results == null || results.isEmpty()) return "No search results found.";
        StringBuilder sb = new StringBuilder("Search results:");
        for (Result r : results) {
            sb.append("\n- ").append(r.title() == null || r.title().isBlank() ? "(no title)" : r.title());
            if (r.snippet() != null && !r.snippet().isBlank()) sb.append(": ").append(r.snippet());
            if (r.url() != null && !r.url().isBlank()) sb.append(" [").append(r.url()).append(']');
        }
        return sb.toString();
    }

    /** Browser mode: POST {url}/search, return the page's plain text as a single Result. */
    private List<Result> searchBrowser(String query) throws IOException, InterruptedException {
        HttpResponse<String> resp = httpSendBrowser(query.trim());
        if (resp.statusCode() != 200) throw new IOException("browser server returned HTTP " + resp.statusCode());
        String html = parseBrowserHtml(resp.body());
        String text = html == null ? "" : org.jsoup.Jsoup.parse(html).text().replaceAll("\\s+", " ").trim();
        return text.isBlank() ? List.of() : List.of(new Result(query.trim(), truncate(text, 3000), ""));
    }

    // ---- DuckDuckGo (keyless) ----

    private ApiResult searchDuckDuckGo(String query) throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8);
        HttpResponse<String> resp = get(apiUrl + "?q=" + encoded);
        if (resp.statusCode() != 200) return new ApiResult(resp.statusCode(), List.of());
        List<Result> results = parseDuckDuckGoHtml(resp.body());
        if (results.isEmpty()) {
            // Fallback: the lite interface, if the HTML endpoint is blocked/empty.
            // A 200 here is still an API success (even if empty) -> no browser fallback.
            HttpResponse<String> lite = get(apiLiteUrl + "?q=" + encoded);
            if (lite.statusCode() != 200) return new ApiResult(lite.statusCode(), List.of());
            results = parseDuckDuckGoLite(lite.body());
        }
        return new ApiResult(200, results);
    }

    private List<Result> parseDuckDuckGoHtml(String html) {
        List<Result> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < maxResults) {
            int anchor = html.indexOf("class=\"result__a\"", pos);
            if (anchor < 0) break;
            String href = attributeValue(html, anchor, "href");
            int textStart = html.indexOf('>', anchor);
            int textEnd = textStart < 0 ? -1 : html.indexOf("</a>", textStart);
            String title = textEnd < 0 ? "" : stripTags(html.substring(textStart + 1, textEnd));
            int snippetIdx = html.indexOf("class=\"result__snippet\"", anchor);
            String snippet = "";
            if (snippetIdx >= 0) {
                int s = html.indexOf('>', snippetIdx);
                int e = s < 0 ? -1 : html.indexOf("</a>", s);
                if (e < 0) e = html.indexOf("</td>", s);
                if (s >= 0 && e > s) snippet = stripTags(html.substring(s + 1, e));
            }
            String url = unwrapDuckDuckGoUrl(href);
            if (!title.isBlank() || !url.isBlank()) out.add(new Result(title, snippet, url));
            pos = Math.max(textEnd, anchor) + 1;
        }
        return out;
    }

    private List<Result> parseDuckDuckGoLite(String html) {
        List<Result> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < maxResults) {
            int anchor = html.indexOf("class=\"result-link\"", pos);
            if (anchor < 0) break;
            String href = attributeValue(html, anchor, "href");
            int textStart = html.indexOf('>', anchor);
            int textEnd = textStart < 0 ? -1 : html.indexOf("</a>", textStart);
            String title = textEnd < 0 ? "" : stripTags(html.substring(textStart + 1, textEnd));
            int snippetIdx = html.indexOf("class=\"result-snippet\"", anchor);
            String snippet = "";
            if (snippetIdx >= 0) {
                int s = html.indexOf('>', snippetIdx);
                int e = s < 0 ? -1 : html.indexOf("</td>", s);
                if (s >= 0 && e > s) snippet = stripTags(html.substring(s + 1, e));
            }
            if (!title.isBlank() || !href.isBlank()) out.add(new Result(title, snippet, href));
            pos = Math.max(textEnd, anchor) + 1;
        }
        return out;
    }

    // ---- Exa (API key via SEARCH_API_KEY) ----

    private ApiResult searchExa(String query) throws IOException, InterruptedException {
        String apiKey = ErikaProperties.INSTANCE.search.apiKey;
        if (apiKey == null) {
            // Not an HTTP response: no status, no browser fallback / cooldown.
            System.out.println("[search] backend=exa requires SEARCH_API_KEY; skipping");
            return new ApiResult(200, List.of());
        }
        String body;
        try { body = JSON.writeValueAsString(new SearchDtos.ExaRequest(query.trim(), maxResults)); }
        catch (JsonProcessingException e) { throw new IOException("Failed to serialize Exa request", e); }
        HttpRequest req = HttpRequest.newBuilder(URI.create(EXA_SEARCH))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("x-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) return new ApiResult(resp.statusCode(), List.of());
        return new ApiResult(200, parseExa(resp.body()));
    }

    private List<Result> parseExa(String json) {
        try {
            SearchDtos.ExaResponse resp = JSON.readValue(json, SearchDtos.ExaResponse.class);
            if (resp == null || resp.results() == null) return List.of();
            List<Result> out = new ArrayList<>();
            for (SearchDtos.ExaResult r : resp.results()) {
                if (out.size() >= maxResults) break;
                out.add(new Result(r.title(), truncate(r.snippetOrText().replaceAll("\s+", " "), 300), r.url()));
            }
            return out;
        } catch (JsonProcessingException e) {
            System.out.println("[search] Exa response parse failed: " + e.getMessage() + " body=" + truncate(json, 200));
            return List.of();
        }
    }

    // ---- helpers ----

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("User-Agent", "Mozilla/5.0 (Erika voice assistant)")
                .GET()
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** Extract {@code attr="..."} starting the search at {@code from}. */
    private static String attributeValue(String html, int from, String attr) {
        int k = html.indexOf(attr + "=\"", from);
        if (k < 0) return "";
        int start = k + attr.length() + 2;
        int end = html.indexOf('"', start);
        return end < 0 ? "" : html.substring(start, end);
    }

    /** DuckDuckGo wraps links as {@code //duckduckgo.com/l/?uddg=<urlencoded>}; unwrap. */
    private static String unwrapDuckDuckGoUrl(String href) {
        if (href == null) return "";
        String h = href.replace("&amp;", "&");
        int marker = h.indexOf("uddg=");
        if (marker >= 0) {
            String enc = h.substring(marker + "uddg=".length());
            int amp = enc.indexOf('&');
            if (amp >= 0) enc = enc.substring(0, amp);
            return decode(enc);
        }
        return h.startsWith("//") ? "https:" + h : h;
    }

    private static String decode(String s) {
        try { return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8); }
        catch (Exception e) { return s; }
    }

    private static String stripTags(String html) {
        return decodeEntities(html.replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim());
    }

    private static String decodeEntities(String s) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("&amp;", i)) { sb.append('&'); i += 5; }
            else if (s.startsWith("&lt;", i)) { sb.append('<'); i += 4; }
            else if (s.startsWith("&gt;", i)) { sb.append('>'); i += 4; }
            else if (s.startsWith("&quot;", i)) { sb.append('"'); i += 6; }
            else if (s.startsWith("&#39;", i) || s.startsWith("&apos;", i)) { sb.append('\''); i += 5; }
            else if (s.startsWith("&#x", i) || s.startsWith("&#", i)) {
                int semi = s.indexOf(';', i);
                if (semi > i) {
                    try {
                        String num = s.substring(s.startsWith("&#x", i) ? i + 3 : i + 2, semi);
                        sb.append((char) (s.startsWith("&#x", i) ? Integer.parseInt(num, 16) : Integer.parseInt(num)));
                        i = semi + 1;
                        continue;
                    } catch (NumberFormatException ignored) { }
                }
                sb.append(s.charAt(i)); i++;
            }
            else if (s.startsWith("&nbsp;", i)) { sb.append(' '); i += 6; }
            else { sb.append(s.charAt(i)); i++; }
        }
        return sb.toString();
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

}
