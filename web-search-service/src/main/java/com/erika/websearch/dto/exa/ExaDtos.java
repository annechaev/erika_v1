package com.erika.websearch.dto.exa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public final class ExaDtos {
    private ExaDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Contents(boolean highlights) {}

    /** Paid REST: https://api.exa.ai/search — no `provider` field (facade-only). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(String query, int numResults, Contents contents) {
        public Request(String query, int numResults) { this(query, numResults, new Contents(true)); }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(String title, String url, String text, List<String> highlights) {
        public String snippet() {
            if (text != null && !text.isBlank()) return text.strip();
            if (highlights != null && !highlights.isEmpty()) return String.join(" ", highlights).strip();
            return "";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Response(List<Result> results) {
        public List<Result> safeResults() { return results == null ? List.of() : results; }
    }
}

