package com.erika.websearch;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.config.ConfigLoader;
import com.erika.websearch.dto.ErrorResponse;
import com.erika.websearch.http.HealthHandler;
import com.erika.websearch.http.JsonResponder;
import com.erika.websearch.http.RequestLoggingHandler;
import com.erika.websearch.http.SearchHandler;
import com.erika.websearch.orchestrator.SearchOrchestrator;
import com.erika.websearch.provider.*;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.Executors;

/** Bootstrap only: load config, wire providers/orchestrator/handlers, start HttpServer. */
public final class WebSearchServer {
    public static void main(String[] args) throws Exception {
        AppConfig cfg = ConfigLoader.load();
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(cfg.timeoutInt()))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        ProviderRegistry registry = new ProviderRegistry(
                new ExaProvider(http), new TavilyProvider(http), new DdgProvider(http));
        SearchOrchestrator orchestrator = new SearchOrchestrator(registry);
        int port = Integer.parseInt(ConfigLoader.envOr("PORT", "9004"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        // Единый RequestLoggingHandler на каждый контекст: одна [http]-строка на синхронный запрос.
        server.createContext("/search", new RequestLoggingHandler(new SearchHandler(cfg, registry, orchestrator)));
        server.createContext("/health", new RequestLoggingHandler(new HealthHandler(cfg)));
        server.createContext("/", new RequestLoggingHandler(ex -> JsonResponder.send(ex, 404, new ErrorResponse("not found"))));
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("[web-search] listening on port " + port + " (provider=" + cfg.provider()
                + ", fallback=" + cfg.fallbackOrder() + ", timeout=" + cfg.timeoutSeconds() + "s, maxResults=" + cfg.maxResults() + ")");
    }
}
