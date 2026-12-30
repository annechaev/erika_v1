package com.erika.websearch.http;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.ErrorResponse;
import com.erika.websearch.dto.SearchRequest;
import com.erika.websearch.dto.SearchResponse;
import com.erika.websearch.json.JsonConfig;
import com.erika.websearch.orchestrator.SearchOrchestrator;
import com.erika.websearch.provider.ProviderRegistry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

public final class SearchHandler implements HttpHandler {
    private final AppConfig cfg;
    private final ProviderRegistry registry;
    private final SearchOrchestrator orchestrator;
    public SearchHandler(AppConfig cfg, ProviderRegistry registry, SearchOrchestrator orchestrator) {
        this.cfg = cfg; this.registry = registry; this.orchestrator = orchestrator;
    }
    public void handle(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) { JsonResponder.send(ex, 405, new ErrorResponse("method not allowed")); return; }
        SearchRequest req;
        try {
            req = JsonConfig.mapper().readValue(ex.getRequestBody(), SearchRequest.class);
        } catch (Exception e) {
            JsonResponder.send(ex, 400, new ErrorResponse("invalid JSON"));
            return;
        }
        if (!req.hasQuery()) { JsonResponder.send(ex, 400, new ErrorResponse("query не может быть пустым")); return; }
        String requested = req.provider() == null ? "" : req.provider().trim().toLowerCase(java.util.Locale.ROOT);
        if (!requested.isEmpty() && !"auto".equals(requested) && !Set.of("exa", "tavily", "ddg").contains(requested)) {
            JsonResponder.send(ex, 400, new ErrorResponse("unknown provider: " + requested));
            return;
        }
        SearchOrchestrator.Outcome outcome = orchestrator.search(req.query(), requested, cfg);
        switch (outcome) {
            case SearchOrchestrator.Outcome.Found f ->
                    JsonResponder.send(ex, 200, new SearchResponse(f.query(), f.provider(), f.results()));
            case SearchOrchestrator.Outcome.Empty e ->
                    JsonResponder.send(ex, 200, new SearchResponse(e.query(), java.util.List.of()));
            case SearchOrchestrator.Outcome.AllErrors a ->
                    JsonResponder.send(ex, 502, new ErrorResponse("Все провайдеры поиска недоступны", a.errors()));
        }
    }
}
