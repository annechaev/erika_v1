package com.erika.websearch.config;

public record ProviderSettings(boolean enabled, String apiKey) {
    public ProviderSettings { if (apiKey == null) apiKey = ""; }
    public boolean hasKey() { return !apiKey.isBlank(); }
}
