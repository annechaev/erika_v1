package com.erika.websearch.orchestrator;

import com.erika.websearch.config.AppConfig;
import com.erika.websearch.dto.SearchResult;
import com.erika.websearch.provider.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SearchOrchestratorTest {
    record Fake(String n, ProviderResult r, boolean en) implements SearchProvider {
        public String name() { return n; }
        public boolean isEnabled(AppConfig c) { return en; }
        public ProviderResult search(String q, AppConfig c) { return r; }
    }
    static AppConfig cfg() { return new AppConfig(); }

    @Test void autoUsesFirstOk() {
        AppConfig c = cfg(); c.setTavily(new com.erika.websearch.config.ProviderSettings(true, "k"));
        var o = new SearchOrchestrator(new ProviderRegistry(
                new Fake("exa", ProviderResult.error("boom"), true),
                new Fake("tavily", ProviderResult.ok(List.of(SearchResult.of("t","s","u"))), true)));
        assertInstanceOf(SearchOrchestrator.Outcome.Found.class, o.search("q", "auto", c));
    }
    @Test void autoSkipsDisabled() {
        var o = new SearchOrchestrator(new ProviderRegistry(
                new Fake("exa", ProviderResult.ok(List.of()), false),
                new Fake("ddg", ProviderResult.ok(List.of(SearchResult.of("t","s","u"))), true)));
        var r = o.search("q", "auto", cfg());
        assertInstanceOf(SearchOrchestrator.Outcome.Found.class, r);
        assertEquals("ddg", ((SearchOrchestrator.Outcome.Found) r).provider());
    }
    @Test void emptyShortCircuits() {
        var o = new SearchOrchestrator(new ProviderRegistry(
                new Fake("exa", ProviderResult.empty(), true),
                new Fake("tavily", ProviderResult.ok(List.of(SearchResult.of("t","s","u"))), true)));
        assertInstanceOf(SearchOrchestrator.Outcome.Empty.class, o.search("q", "auto", cfg()));
    }
    @Test void allErrors502() {
        AppConfig c = cfg(); c.setTavily(new com.erika.websearch.config.ProviderSettings(true, "k"));
        var o = new SearchOrchestrator(new ProviderRegistry(
                new Fake("exa", ProviderResult.error("e1"), true),
                new Fake("tavily", ProviderResult.error("e2"), true)));
        var r = o.search("q", "auto", c);
        assertInstanceOf(SearchOrchestrator.Outcome.AllErrors.class, r);
        assertEquals(2, ((SearchOrchestrator.Outcome.AllErrors) r).errors().size());
    }
    @Test void explicitProvider() {
        var o = new SearchOrchestrator(new ProviderRegistry(new Fake("ddg", ProviderResult.empty(), true)));
        assertInstanceOf(SearchOrchestrator.Outcome.Empty.class, o.search("q", "ddg", cfg()));
    }
    @Test void tavilyNoKeySkipped() {
        AppConfig c = cfg(); c.setTavily(new com.erika.websearch.config.ProviderSettings(true, ""));
        c.setFallbackOrder(List.of("exa", "tavily", "ddg"));
        var o = new SearchOrchestrator(new ProviderRegistry(
                new Fake("exa", ProviderResult.error("x"), true),
                new Fake("tavily", ProviderResult.ok(List.of(SearchResult.of("t","s","u"))), true),
                new Fake("ddg", ProviderResult.empty(), true)));
        assertInstanceOf(SearchOrchestrator.Outcome.Empty.class, o.search("q", "auto", c));
    }
}
