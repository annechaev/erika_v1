package com.erika.websearch.dto.tavily;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public final class TavilyDtos {
    private TavilyDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(
            String query,
            @JsonProperty("max_results") int maxResults,
            @JsonProperty("search_depth") String searchDepth,
            @JsonProperty("include_answer") boolean includeAnswer,
            @JsonProperty("include_raw_content") boolean includeRawContent,
            @JsonProperty("api_key") String apiKey
    ) {
        public static Request basic(String query, int maxResults, String apiKey) {
            return new Request(query, maxResults, "basic", false, false, apiKey);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(String title, String url, String content) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Response(List<Result> results) {
        public List<Result> safeResults() { return results == null ? List.of() : results; }
    }
}

