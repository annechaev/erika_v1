package com.erika.websearch.config;

import java.util.List;
import java.util.Locale;

/** Hand-rolled YAML subset parser; moved as-is from WebSearchServer.parseYaml. */
public final class YamlConfigParser {
    private YamlConfigParser() {}

    public static void parse(AppConfig cfg, String yml) {
        String section = "";
        boolean fallbackSeen = false;
        for (String raw : yml.split("\\R")) {
            String line = raw.replaceAll("\\s+#.*$", "").trim();
            if (line.isEmpty() || line.startsWith("#") || line.equals("search:")) continue;
            if (!raw.startsWith(" ") && !raw.startsWith("\t") && line.endsWith(":")) { section = line.substring(0, line.length() - 1).trim(); continue; }
            if (line.startsWith("- ") && section.equals("fallback_order")) {
                if (!fallbackSeen) { cfg.fallbackOrder().clear(); fallbackSeen = true; }
                String v = line.substring(2).trim().toLowerCase(Locale.ROOT);
                if (AppConfig.VALID.contains(v) && !cfg.fallbackOrder().contains(v)) cfg.fallbackOrder().add(v);
                continue;
            }
            int colon = line.indexOf(':');
            if (colon < 0) continue;
            String key = line.substring(0, colon).trim();
            String val = line.substring(colon + 1).trim().replaceAll("^\"|\"$", "").replaceAll("^'|'$", "");
            if (val.isBlank()) continue;
            switch (key) {
                case "provider" -> cfg.setProvider(val.toLowerCase(Locale.ROOT));
                case "timeout_seconds" -> { try { cfg.setTimeoutSeconds(Double.parseDouble(val)); } catch (Exception ignored) {} }
                case "max_results" -> { try { cfg.setMaxResults(Integer.parseInt(val)); } catch (Exception ignored) {} }
                case "enabled", "api_key" -> {
                    ProviderSettings cur = switch (section) {
                        case "exa" -> cfg.exa(); case "tavily" -> cfg.tavily(); case "ddg" -> cfg.ddg(); default -> null;
                    };
                    if (cur != null) {
                        if (key.equals("enabled")) {
                            boolean b = val.equalsIgnoreCase("true") || val.equals("1") || val.equalsIgnoreCase("yes") || val.equalsIgnoreCase("on");
                            cfg.setSettings(section, new ProviderSettings(b, cur.apiKey()));
                        } else cfg.setSettings(section, new ProviderSettings(cur.enabled(), val));
                    }
                }
                default -> {}
            }
        }
    }
}
