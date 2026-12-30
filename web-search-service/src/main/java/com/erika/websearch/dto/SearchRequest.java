package com.erika.websearch.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SearchRequest(
        @JsonAlias({"q", "text", "search_query"}) String query,
        @JsonAlias("backend") String provider
) {
    public boolean hasQuery() { return query != null && !query.isBlank(); }
}
