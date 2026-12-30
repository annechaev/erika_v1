package com.erika.websearch.config;

import java.util.List;
import java.util.Set;

public final class AppConfig {
    public static final Set<String> VALID = Set.of("exa", "tavily", "ddg");
    private String provider = "auto";
    private List<String> fallbackOrder = new java.util.ArrayList<>(List.of("exa", "tavily", "ddg"));
    private ProviderSettings exa = new ProviderSettings(true, "");
    private ProviderSettings tavily = new ProviderSettings(false, "");
    private ProviderSettings ddg = new ProviderSettings(true, "");
    private double timeoutSeconds = 15;
    private int maxResults = 5;

    public String provider() { return provider; }
    public void setProvider(String v) { provider = v; }
    public List<String> fallbackOrder() { return fallbackOrder; }
    public void setFallbackOrder(List<String> v) { fallbackOrder = v; }
    public ProviderSettings exa() { return exa; }
    public void setExa(ProviderSettings v) { exa = v; }
    public ProviderSettings tavily() { return tavily; }
    public void setTavily(ProviderSettings v) { tavily = v; }
    public ProviderSettings ddg() { return ddg; }
    public void setDdg(ProviderSettings v) { ddg = v; }
    public double timeoutSeconds() { return timeoutSeconds; }
    public void setTimeoutSeconds(double v) { timeoutSeconds = v; }
    public int maxResults() { return maxResults; }
    public void setMaxResults(int v) { maxResults = v; }
    public ProviderSettings settingsFor(String name) {
        return switch (name) { case "exa" -> exa; case "tavily" -> tavily; case "ddg" -> ddg; default -> null; };
    }
    public void setSettings(String section, ProviderSettings s) {
        switch (section) { case "exa" -> exa = s; case "tavily" -> tavily = s; case "ddg" -> ddg = s; default -> {} }
    }
    public int timeoutInt() { return Math.max(1, (int) timeoutSeconds); }
}
