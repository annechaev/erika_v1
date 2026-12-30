package com.erika.websearch.provider;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.SearchResult;
import com.erika.websearch.dto.tavily.TavilyDtos;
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
import java.util.List;

public class TavilyProvider implements SearchProvider {
    private final HttpClient http;
    private final ObjectMapper mapper;
    public TavilyProvider(HttpClient http) { this.http = http; this.mapper = JsonConfig.mapper(); }
    public String name() { return "tavily"; }
    public boolean isEnabled(AppConfig cfg) { return cfg.tavily().enabled(); }
    public ProviderResult search(String query, AppConfig cfg) {
        try {
            if (cfg.tavily().apiKey().isBlank()) throw new IOException("Tavily: TAVILY_API_KEY not set");
            System.out.println("[web-search] Tavily: " + query);
            String body = mapper.writeValueAsString(TavilyDtos.Request.basic(query, cfg.maxResults(), cfg.tavily().apiKey()));
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.tavily.com/search"))
                    .timeout(Duration.ofSeconds(cfg.timeoutInt()))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .header("User-Agent", ExaProvider.BROWSER_UA)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200) throw new IOException("Tavily HTTP " + resp.statusCode() + ": " + ExaProvider.truncate(resp.body(), 300));
            TavilyDtos.Response parsed;
            try { parsed = mapper.readValue(resp.body(), TavilyDtos.Response.class); }
            catch (JsonProcessingException e) { System.out.println("[web-search] Tavily bad JSON: " + ExaProvider.truncate(resp.body(), 300)); throw e; }
            List<SearchResult> out = new ArrayList<>();
            for (TavilyDtos.Result r : parsed.safeResults()) {
                if (r.url() == null || r.url().isBlank()) continue;
                String content = r.content() == null ? "" : r.content().strip();
                out.add(new SearchResult(r.title(), content, r.url(), content));
            }
            return ProviderResult.ok(out);
        } catch (Exception e) {
            System.out.println("[web-search] provider tavily failed for " + query + ": " + e);
            return ProviderResult.error(String.valueOf(e.getMessage()));
        }
    }
}
