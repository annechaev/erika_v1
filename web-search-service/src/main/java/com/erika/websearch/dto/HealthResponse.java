package com.erika.websearch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record HealthResponse(
        String status,
        String provider,
        @JsonProperty("fallback_order") List<String> fallbackOrder,
        ProviderHealth exa,
        ProviderHealth tavily,
        DdgHealth ddg
) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProviderHealth(boolean enabled, @JsonProperty("has_key") boolean hasKey) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DdgHealth(boolean enabled) {}
}
