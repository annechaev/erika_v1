package com.erika.services;

import com.erika.Config;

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
    private final long cooldownMs;
    private final int maxResults;
    private final int timeoutMs;
    /** In-memory only (reset on restart): epoch ms until which api is bypassed. */
    private final AtomicLong browserCooldownUntil = new AtomicLong(0);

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
        this(Config.searchMode(), Config.searchBackend(), DUCKDUCKGO_HTML,
                DUCKDUCKGO_LITE, Config.searchBrowserUrl(),
                Config.searchBrowserCooldownMs(), Config.searchMaxResults(),
                Config.searchTimeoutMs());
    }

    /** Test constructor: explicit endpoints/mode instead of reading Config. */
    public SearchService(String mode, String backend, String apiUrl, String apiLiteUrl,
                         String browserUrl, long cooldownMs, int maxResults, int timeoutMs) {
        this.mode = mode == null ? "api" : mode;
        this.backend = backend == null ? "duckduckgo" : backend;
        this.apiUrl = apiUrl;
        this.apiLiteUrl = apiLiteUrl;
        this.browserUrl = browserUrl;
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
        if (mode.equals("browser") || inCooldown) {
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

    private void logResult(String backend, String query, List<Result> results, long started) {
        System.out.println("[search] backend=" + backend + ", query length=" + query.trim().length()
                + ", results=" + results.size() + ", elapsed=" + (System.currentTimeMillis() - started) + " ms");
    }

    /** API outcome: HTTP status + parsed results (results only meaningful on 200). */
    private record ApiResult(int status, List<Result> results) {}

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
            String html = extractStringValue(resp.body(), 0, "html");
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
        String body = "{\"query\":" + com.erika.clients.TtsClient.json(q) + "}";
        System.out.println("[search] POST " + url + " Content-Type: application/json; charset=UTF-8");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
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
        String html = extractStringValue(resp.body(), 0, "html");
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
        String apiKey = Config.searchApiKey();
        if (apiKey == null) {
            // Not an HTTP response: no status, no browser fallback / cooldown.
            System.out.println("[search] backend=exa requires SEARCH_API_KEY; skipping");
            return new ApiResult(200, List.of());
        }
        String body = "{\"query\":" + com.erika.clients.TtsClient.json(query.trim())
                + ",\"numResults\":" + maxResults + "}";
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
        List<Result> out = new ArrayList<>();
        int key = json.indexOf("\"results\"");
        if (key < 0) return out;
        int bracket = json.indexOf('[', key);
        if (bracket < 0) return out;
        int i = bracket + 1;
        while (out.size() < maxResults && i < json.length()) {
            while (i < json.length() && json.charAt(i) != '{' && json.charAt(i) != ']') i++;
            if (i >= json.length() || json.charAt(i) == ']') break;
            int end = matchingBrace(json, i);
            if (end < 0) break;
            String obj = json.substring(i, end + 1);
            String text = extractStringValue(obj, 0, "text");
            out.add(new Result(
                    extractStringValue(obj, 0, "title"),
                    text == null ? "" : truncate(text.replaceAll("\\s+", " "), 300),
                    extractStringValue(obj, 0, "url")));
            i = end + 1;
        }
        return out;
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

    /** Parses the JSON string value of {@code "key"} found at or after {@code from}.
     *  Returns {@code null} when absent or not a JSON string. */
    private static String extractStringValue(String json, int from, String key) {
        if (json == null) return null;
        int k = json.indexOf("\"" + key + "\"", Math.max(0, from));
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length() + 2);
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder sb = new StringBuilder();
        i++;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '"') return sb.toString();
            if (c == '\\' && i + 1 < json.length()) {
                char esc = json.charAt(i + 1);
                switch (esc) {
                    case 'n' -> { sb.append('\n'); i += 2; }
                    case 't' -> { sb.append('\t'); i += 2; }
                    case 'r' -> { sb.append('\r'); i += 2; }
                    case 'b' -> { sb.append('\b'); i += 2; }
                    case 'f' -> { sb.append('\f'); i += 2; }
                    case '"' -> { sb.append('"'); i += 2; }
                    case '\\' -> { sb.append('\\'); i += 2; }
                    case '/' -> { sb.append('/'); i += 2; }
                    case 'u' -> {
                        if (i + 5 < json.length()) {
                            try { sb.append((char) Integer.parseInt(json.substring(i + 2, i + 6), 16)); i += 6; }
                            catch (NumberFormatException e) { i += 2; }
                        } else { i += 2; }
                    }
                    default -> { sb.append(esc); i += 2; }
                }
            } else { sb.append(c); i++; }
        }
        return sb.toString();
    }

    /** Index of the {@code }} matching the {@code {} at {@code start}, respecting strings/escapes. */
    private static int matchingBrace(String json, int start) {
        int depth = 0;
        boolean inString = false;
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (inString) {
                if (c == '\\') i++;
                else if (c == '"') inString = false;
            } else if (c == '"') inString = true;
            else if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        return -1;
    }
}
