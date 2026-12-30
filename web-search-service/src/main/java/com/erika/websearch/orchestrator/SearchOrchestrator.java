package com.erika.websearch.orchestrator;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.SearchResult;
import com.erika.websearch.provider.ProviderRegistry;
import com.erika.websearch.provider.ProviderResult;
import com.erika.websearch.provider.SearchProvider;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SearchOrchestrator {
    public sealed interface Outcome permits Outcome.Found, Outcome.Empty, Outcome.AllErrors {
        record Found(String query, String provider, List<SearchResult> results) implements Outcome {}
        record Empty(String query) implements Outcome {}
        record AllErrors(String query, Map<String, String> errors) implements Outcome {}
    }
    private final ProviderRegistry registry;
    public SearchOrchestrator(ProviderRegistry registry) { this.registry = registry; }

    public Outcome search(String query, String requested, AppConfig cfg) {
        String req = requested == null ? "" : requested.trim().toLowerCase(java.util.Locale.ROOT);
        List<String> order;
        if (req.isEmpty() || "auto".equals(req)) {
            order = resolveAuto(cfg);
        } else {
            SearchProvider p = registry.get(req);
            if (p == null || !p.isEnabled(cfg)) {
                return new Outcome.AllErrors(query, Map.of(req, "provider unavailable"));
            }
            order = List.of(req);
        }
        Map<String, String> errors = new LinkedHashMap<>();
        for (String name : order) {
            SearchProvider p = registry.get(name);
            if (p == null) continue;
            if ("tavily".equals(name) && !cfg.tavily().hasKey()) {
                System.out.println("[web-search] provider tavily disabled in config, skipping");
                continue;
            }
            ProviderResult r = p.search(query, cfg);
            switch (r.status()) {
                case OK -> { return new Outcome.Found(query, name, r.results()); }
                case EMPTY -> { return new Outcome.Empty(query); }
                case ERROR -> errors.put(name, r.errorMessage());
            }
        }
        return errors.isEmpty() ? new Outcome.Empty(query) : new Outcome.AllErrors(query, errors);
    }

    private List<String> resolveAuto(AppConfig cfg) {
        List<String> order = cfg.fallbackOrder().stream()
                .filter(n -> {
                    SearchProvider p = registry.get(n);
                    if (p == null) return false;
                    if (!p.isEnabled(cfg)) { System.out.println("[web-search] provider " + n + " disabled in config, skipping"); return false; }
                    return true;
                }).toList();
        if (order.isEmpty()) {
            System.out.println("[web-search] all providers disabled, using full fallback order");
            return cfg.fallbackOrder();
        }
        return order;
    }
}
