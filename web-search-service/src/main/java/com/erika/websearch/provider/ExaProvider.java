package com.erika.websearch.provider;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.SearchResult;
import com.erika.websearch.dto.exa.ExaDtos;
import com.erika.websearch.dto.exa.ExaMcpDtos;
import com.erika.websearch.json.JsonConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ExaProvider implements SearchProvider {
    static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";
    protected final HttpClient http;
    protected final ObjectMapper mapper;
    public ExaProvider(HttpClient http) { this.http = http; this.mapper = JsonConfig.mapper(); }
    public String name() { return "exa"; }
    public boolean isEnabled(AppConfig cfg) { return cfg.exa().enabled(); }

    public ProviderResult search(String query, AppConfig cfg) {
        try {
            if (!cfg.exa().apiKey().isBlank()) {
                System.out.println("[web-search] Exa (paid API): " + query);
                String body = mapper.writeValueAsString(new ExaDtos.Request(query, cfg.maxResults()));
                HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.exa.ai/search"))
                        .timeout(Duration.ofSeconds(cfg.timeoutInt()))
                        .header("Content-Type", "application/json; charset=UTF-8")
                        .header("x-api-key", cfg.exa().apiKey())
                        .header("User-Agent", BROWSER_UA)
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
                HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() != 200) throw new IOException("Exa HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 300));
                ExaDtos.Response parsed;
                try { parsed = mapper.readValue(resp.body(), ExaDtos.Response.class); }
                catch (JsonProcessingException e) { System.out.println("[web-search] Exa bad JSON: " + truncate(resp.body(), 300)); throw e; }
                List<SearchResult> out = new ArrayList<>();
                for (ExaDtos.Result r : parsed.safeResults()) {
                    if (r.url() == null || r.url().isBlank()) continue;
                    String snippet = r.snippet();
                    out.add(new SearchResult(r.title(), snippet, r.url(), snippet));
                }
                return ProviderResult.ok(out);
            }
            System.out.println("[web-search] Exa (free MCP mode): " + query);
            return ProviderResult.ok(exaMcpSearch(query, cfg));
        } catch (Exception e) {
            System.out.println("[web-search] provider exa failed for " + query + ": " + e);
            return ProviderResult.error(String.valueOf(e.getMessage()));
        }
    }

    List<SearchResult> exaMcpSearch(String query, AppConfig cfg) throws Exception {
        String sessionId = mcpPost(mapper.writeValueAsString(ExaMcpDtos.Request.initialize(1)), null, cfg).sessionId();
        if (sessionId == null || sessionId.isBlank()) throw new IOException("Exa MCP: server did not return Mcp-Session-Id");
        mcpPost(mapper.writeValueAsString(ExaMcpDtos.Request.initialized()), sessionId, cfg);
        String body = mcpPost(mapper.writeValueAsString(ExaMcpDtos.Request.toolsCall(2, query, cfg.maxResults())), sessionId, cfg).body();
        return parseExaMcpText(extractMcpText(body));
    }
    record McpResponse(String sessionId, String body) {}
    McpResponse mcpPost(String payload, String sessionId, AppConfig cfg) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("https://mcp.exa.ai/mcp"))
                .timeout(Duration.ofSeconds(cfg.timeoutInt()))
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Accept", "application/json, text/event-stream")
                .header("User-Agent", BROWSER_UA)
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        if (sessionId != null) b.header("Mcp-Session-Id", sessionId);
        HttpResponse<String> resp = http.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() < 200 || resp.statusCode() >= 300)
            throw new IOException("Exa MCP HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 300));
        return new McpResponse(resp.headers().firstValue("Mcp-Session-Id").orElse(null), resp.body());
    }
    public static String extractMcpText(String body) {
        List<String> texts = new ArrayList<>();
        ObjectMapper m = JsonConfig.mapper();
        for (String line : body.split("\\R")) {
            if (line.startsWith("data: ")) {
                try { texts.addAll(m.readValue(line.substring(6), ExaMcpDtos.Response.class).texts()); } catch (Exception ignored) {}
            }
        }
        if (texts.isEmpty()) {
            try { texts.addAll(m.readValue(body, ExaMcpDtos.Response.class).texts()); } catch (Exception ignored) {}
        }
        return String.join("\n", texts);
    }
    public static List<SearchResult> parseExaMcpText(String text) {
        List<SearchResult> out = new ArrayList<>();
        for (String rawBlock : text.split("\n\n---\n\n")) {
            String block = rawBlock.strip();
            if (block.isEmpty()) continue;
            Map<String, String> fields = new LinkedHashMap<>();
            List<String> description = new ArrayList<>();
            boolean inHighlights = false;
            for (String line : block.split("\\R")) {
                String stripped = line.strip();
                if (stripped.isEmpty()) continue;
                int colon = stripped.indexOf(':');
                if (colon > 0) {
                    String key = stripped.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String value = stripped.substring(colon + 1).strip();
                    if (Set.of("title", "url", "published", "author", "highlights").contains(key)) {
                        fields.put(key, value);
                        inHighlights = key.equals("highlights");
                        if (inHighlights && !value.isBlank()) description.add(value);
                        continue;
                    }
                }
                if (inHighlights) description.add(stripped);
            }
            String url = fields.getOrDefault("url", "");
            if (!url.isBlank()) {
                String snippet = String.join(" ", description).strip();
                out.add(new SearchResult(fields.getOrDefault("title", ""), snippet, url, snippet));
            }
        }
        return out;
    }
    static String truncate(String s, int n) { if (s == null) return ""; return s.length() <= n ? s : s.substring(0, n); }
}
