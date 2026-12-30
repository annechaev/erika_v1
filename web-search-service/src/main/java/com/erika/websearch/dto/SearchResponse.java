package com.erika.websearch.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SearchResponse(String query, String provider, List<SearchResult> results) {
    public SearchResponse(String query, List<SearchResult> results) {
        this(query, null, results);
    }
}
