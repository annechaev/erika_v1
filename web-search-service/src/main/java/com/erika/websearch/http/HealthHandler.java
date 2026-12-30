package com.erika.websearch.http;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.HealthResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.util.List;

public final class HealthHandler implements HttpHandler {
    private final AppConfig cfg;
    public HealthHandler(AppConfig cfg) { this.cfg = cfg; }
    public void handle(HttpExchange ex) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) { JsonResponder.send(ex, 405, new com.erika.websearch.dto.ErrorResponse("method not allowed")); return; }
        JsonResponder.send(ex, 200, new HealthResponse("ok", cfg.provider(), cfg.fallbackOrder(),
                new HealthResponse.ProviderHealth(cfg.exa().enabled(), cfg.exa().hasKey()),
                new HealthResponse.ProviderHealth(cfg.tavily().enabled(), cfg.tavily().hasKey()),
                new HealthResponse.DdgHealth(cfg.ddg().enabled())));
    }
}
