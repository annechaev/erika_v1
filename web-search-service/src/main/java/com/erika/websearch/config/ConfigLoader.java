package com.erika.websearch.config;

import com.erika.websearch.WebSearchServer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/** Loads config: APP_CONFIG file, else classpath /application.yml, then env overrides + validation. */
public final class ConfigLoader {
    private ConfigLoader() {}

    public static String envOr(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    public static AppConfig load() {
        AppConfig cfg = new AppConfig();
        boolean loaded = false;
        String override = System.getenv("APP_CONFIG");
        if (override != null && !override.isBlank()) {
            Path p = Path.of(override);
            if (Files.isRegularFile(p)) {
                try { YamlConfigParser.parse(cfg, Files.readString(p, StandardCharsets.UTF_8)); loaded = true; }
                catch (Exception e) { System.out.println("[web-search] config " + override + " unreadable (" + e + "), using defaults"); }
            } else System.out.println("[web-search] APP_CONFIG " + override + " not found, using defaults");
        } else {
            try (java.io.InputStream in = WebSearchServer.class.getResourceAsStream("/application.yml")) {
                if (in != null) { YamlConfigParser.parse(cfg, new String(in.readAllBytes(), StandardCharsets.UTF_8)); loaded = true; }
                else System.out.println("[web-search] application.yml not found on classpath, using defaults");
            } catch (Exception e) { System.out.println("[web-search] classpath application.yml unreadable (" + e + "), using defaults"); }
        }
        if (System.getenv("SEARCH_PROVIDER") != null) cfg.setProvider(System.getenv("SEARCH_PROVIDER").trim().toLowerCase(Locale.ROOT));
        if (System.getenv("EXA_API_KEY") != null) cfg.setExa(new ProviderSettings(cfg.exa().enabled(), System.getenv("EXA_API_KEY").trim()));
        if (System.getenv("TAVILY_API_KEY") != null) {
            String k = System.getenv("TAVILY_API_KEY").trim();
            cfg.setTavily(new ProviderSettings(cfg.tavily().enabled() || !k.isBlank(), k));
        }
        try {
            if (System.getenv("SEARCH_TIMEOUT") != null) cfg.setTimeoutSeconds(Double.parseDouble(System.getenv("SEARCH_TIMEOUT")));
            if (System.getenv("SEARCH_MAX_RESULTS") != null) cfg.setMaxResults(Integer.parseInt(System.getenv("SEARCH_MAX_RESULTS")));
        } catch (NumberFormatException ignored) {}
        if (!AppConfig.VALID.contains(cfg.provider()) && !"auto".equals(cfg.provider())) {
            System.out.println("[web-search] invalid provider '" + cfg.provider() + "', falling back to auto");
            cfg.setProvider("auto");
        }
        cfg.setFallbackOrder(cfg.fallbackOrder().stream().filter(AppConfig.VALID::contains).toList());
        if (cfg.fallbackOrder().isEmpty()) cfg.setFallbackOrder(List.of("exa", "tavily", "ddg"));
        cfg.setMaxResults(Math.max(1, Math.min(20, cfg.maxResults())));
        cfg.setTimeoutSeconds(Math.max(1.0, cfg.timeoutSeconds()));
        return cfg;
    }
}
