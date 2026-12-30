package com.erika.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;

public final class SearchDtos {
    private SearchDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(
            @JsonAlias({"q", "text", "search_query"}) String query,
            @JsonAlias("backend") String provider) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(String title, String snippet, String url, String content) {
        /** Snippet falls back to content (older/Exa-style payloads). */
        public String snippetOrContent() {
            if (snippet != null && !snippet.isBlank()) return snippet;
            return content != null ? content : "";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Response(String query, String provider, List<Result> results) {}

    /** Browser/search-server (9002) POST /search. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BrowserRequest(String query) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BrowserResponse(String query, String html) {}

    /** Direct Exa REST request: no provider field (facade-only). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExaRequest(String query, int numResults) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExaResponse(java.util.List<ExaResult> results) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExaResult(String title, String url, String text, String snippet) {
        public String snippetOrText() {
            if (snippet != null && !snippet.isBlank()) return snippet;
            return text != null ? text : "";
        }
    }
}
