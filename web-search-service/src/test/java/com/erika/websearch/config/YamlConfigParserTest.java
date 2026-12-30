package com.erika.websearch.config;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class YamlConfigParserTest {
    @Test void parsesApplicationYmlShape() {
        AppConfig c = new AppConfig();
        YamlConfigParser.parse(c, """
                search:
                  provider: auto
                  fallback_order:
                    - exa
                    - tavily
                    - ddg
                  timeout_seconds: 15
                  max_results: 5
                  exa:
                    enabled: true
                    api_key: ""
                  tavily:
                    enabled: false
                    api_key: ""
                  ddg:
                    enabled: true
                """);
        assertEquals("auto", c.provider());
        assertEquals(java.util.List.of("exa", "tavily", "ddg"), c.fallbackOrder());
        assertEquals(15.0, c.timeoutSeconds()); assertEquals(5, c.maxResults());
        assertTrue(c.exa().enabled()); assertFalse(c.tavily().enabled()); assertTrue(c.ddg().enabled());
    }
    @Test void parsesKeysAndDedupesFallback() {
        AppConfig c = new AppConfig();
        YamlConfigParser.parse(c, "exa:\n  api_key: secret\nfallback_order:\n  - exa\n  - exa\n  - bogus\n");
        assertEquals("secret", c.exa().apiKey());
        assertEquals(java.util.List.of("exa"), c.fallbackOrder());
    }
}
