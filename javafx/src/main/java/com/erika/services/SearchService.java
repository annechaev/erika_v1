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

    public SearchService() {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Config.searchTimeoutMs()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Search, returning at most {@code Config.searchMaxResults()} results. Never throws. */
    public List<Result> search(String query) {
        if (query == null || query.isBlank()) return List.of();
        String backend = Config.searchBackend();
        long started = System.currentTimeMillis();
        try {
            List<Result> results = switch (backend) {
                case "exa" -> searchExa(query);
                default -> searchDuckDuckGo(query);
            };
            System.out.println("[search] backend=" + backend
                    + ", query length=" + query.trim().length()
                    + ", results=" + results.size()
                    + ", elapsed=" + (System.currentTimeMillis() - started) + " ms");
            return results;
        } catch (HttpTimeoutException | ConnectException e) {
            System.out.println("[search] backend=" + backend + " unavailable (timeout/connect): "
                    + e.getMessage() + ", elapsed=" + (System.currentTimeMillis() - started) + " ms");
            return List.of();
        } catch (IOException e) {
            System.out.println("[search] backend=" + backend + " request failed: "
                    + e.getMessage() + ", elapsed=" + (System.currentTimeMillis() - started) + " ms");
            return List.of();
        } catch (Exception e) {
            System.out.println("[search] backend=" + backend + " failed: " + e);
            return List.of();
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

    // ---- DuckDuckGo (keyless) ----

    private List<Result> searchDuckDuckGo(String query) throws IOException, InterruptedException {
        String encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8);
        String body = get(DUCKDUCKGO_HTML + "?q=" + encoded);
        List<Result> results = parseDuckDuckGoHtml(body);
        if (results.isEmpty()) {
            // Fallback: the lite interface, if the HTML endpoint is blocked/empty.
            String lite = get(DUCKDUCKGO_LITE + "?q=" + encoded);
            results = parseDuckDuckGoLite(lite);
        }
        return results;
    }

    private static List<Result> parseDuckDuckGoHtml(String html) {
        List<Result> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < Config.searchMaxResults()) {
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

    private static List<Result> parseDuckDuckGoLite(String html) {
        List<Result> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < Config.searchMaxResults()) {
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

    private List<Result> searchExa(String query) throws IOException, InterruptedException {
        String apiKey = Config.searchApiKey();
        if (apiKey == null) {
            System.out.println("[search] backend=exa requires SEARCH_API_KEY; skipping");
            return List.of();
        }
        String body = "{\"query\":" + com.erika.clients.TtsClient.json(query.trim())
                + ",\"numResults\":" + Config.searchMaxResults() + "}";
        HttpRequest req = HttpRequest.newBuilder(URI.create(EXA_SEARCH))
                .timeout(Duration.ofMillis(Config.searchTimeoutMs()))
                .header("Content-Type", "application/json")
                .header("x-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            throw new IOException("Exa returned HTTP " + resp.statusCode());
        }
        return parseExa(resp.body());
    }

    private static List<Result> parseExa(String json) {
        List<Result> out = new ArrayList<>();
        int key = json.indexOf("\"results\"");
        if (key < 0) return out;
        int bracket = json.indexOf('[', key);
        if (bracket < 0) return out;
        int i = bracket + 1;
        while (out.size() < Config.searchMaxResults() && i < json.length()) {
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

    private String get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis(Config.searchTimeoutMs()))
                .header("User-Agent", "Mozilla/5.0 (Erika voice assistant)")
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) throw new IOException("search endpoint returned HTTP " + resp.statusCode());
        return resp.body();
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
