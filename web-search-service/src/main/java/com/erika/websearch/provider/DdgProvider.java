package com.erika.websearch.provider;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.SearchResult;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public class DdgProvider implements SearchProvider {
    private final HttpClient http;
    public DdgProvider(HttpClient http) { this.http = http; }
    public String name() { return "ddg"; }
    public boolean isEnabled(AppConfig cfg) { return cfg.ddg().enabled(); }
    public ProviderResult search(String query, AppConfig cfg) {
        try {
            System.out.println("[web-search] DuckDuckGo: " + query);
            String encoded = URLEncoder.encode(query.strip(), StandardCharsets.UTF_8);
            List<SearchResult> results = fetchDdg("https://html.duckduckgo.com/html/?q=" + encoded, true, cfg);
            if (results.isEmpty()) results = fetchDdg("https://lite.duckduckgo.com/lite/?q=" + encoded, false, cfg);
            return ProviderResult.ok(results);
        } catch (Exception e) {
            System.out.println("[web-search] provider ddg failed for " + query + ": " + e);
            return ProviderResult.error(String.valueOf(e.getMessage()));
        }
    }
    List<SearchResult> fetchDdg(String url, boolean fullHtml, AppConfig cfg) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(cfg.timeoutInt()))
                .header("User-Agent", ExaProvider.BROWSER_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .GET().build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) throw new IOException("DuckDuckGo HTTP " + resp.statusCode() + ": " + url);
        return fullHtml ? parseDdgHtml(resp.body(), cfg) : parseDdgLite(resp.body(), cfg);
    }
    public static List<SearchResult> parseDdgHtml(String html, int maxResults) {
        List<SearchResult> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < maxResults) {
            int anchor = html.indexOf("class=\"result__a\"", pos);
            if (anchor < 0) break;
            String href = attributeValue(html, Math.max(0, anchor - 500), "href");
            int ts = html.indexOf('>', anchor);
            int te = ts < 0 ? -1 : html.indexOf("</a>", ts);
            String title = te < 0 ? "" : stripTags(html.substring(ts + 1, te));
            String snippet = "";
            int si = html.indexOf("class=\"result__snippet\"", anchor);
            if (si >= 0) {
                int s = html.indexOf('>', si);
                int e = s < 0 ? -1 : html.indexOf("</a>", s);
                if (e < 0) e = html.indexOf("</td>", s);
                if (s >= 0 && e > s) snippet = stripTags(html.substring(s + 1, e));
            }
            String url = unwrapDdgUrl(href);
            if (!title.isBlank() || !url.isBlank()) out.add(new SearchResult(title, snippet, url, snippet));
            pos = Math.max(te, anchor) + 1;
        }
        return out;
    }
    public static List<SearchResult> parseDdgLite(String html, int maxResults) {
        List<SearchResult> out = new ArrayList<>();
        int pos = 0;
        while (out.size() < maxResults) {
            int anchor = html.indexOf("class=\"result-link\"", pos);
            if (anchor < 0) break;
            String href = attributeValue(html, anchor, "href");
            int ts = html.indexOf('>', anchor);
            int te = ts < 0 ? -1 : html.indexOf("</a>", ts);
            String title = te < 0 ? "" : stripTags(html.substring(ts + 1, te));
            String snippet = "";
            int si = html.indexOf("class=\"result-snippet\"", anchor);
            if (si >= 0) {
                int s = html.indexOf('>', si);
                int e = s < 0 ? -1 : html.indexOf("</td>", s);
                if (s >= 0 && e > s) snippet = stripTags(html.substring(s + 1, e));
            }
            if (!title.isBlank() || !href.isBlank()) out.add(new SearchResult(title, snippet, href, snippet));
            pos = Math.max(te, anchor) + 1;
        }
        return out;
    }
    private List<SearchResult> parseDdgHtml(String html, AppConfig cfg) { return parseDdgHtml(html, cfg.maxResults()); }
    private List<SearchResult> parseDdgLite(String html, AppConfig cfg) { return parseDdgLite(html, cfg.maxResults()); }
    static String attributeValue(String html, int from, String name) {
        int i = html.indexOf(name + "=\"", from);
        if (i < 0) return "";
        int s = i + name.length() + 2;
        int e = html.indexOf('"', s);
        return e < 0 ? "" : html.substring(s, e);
    }
    static String stripTags(String s) { return s.replaceAll("<[^>]*>", "").replaceAll("\\s+", " ").strip(); }
    static String unwrapDdgUrl(String href) {
        if (href == null) return "";
        String u = href;
        int q = u.indexOf("uddg=");
        if (q >= 0) {
            String rest = u.substring(q + 5);
            int amp = rest.indexOf('&');
            if (amp >= 0) rest = rest.substring(0, amp);
            try { return URLDecoder.decode(rest, StandardCharsets.UTF_8); }
            catch (Exception ignored) { return rest; }
        }
        return u;
    }
}
