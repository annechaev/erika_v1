package com.erika.websearch.dto.exa;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

public final class ExaMcpDtos {
    private ExaMcpDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ClientInfo(String name, String version) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InitializeParams(String protocolVersion, Object capabilities, ClientInfo clientInfo) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Arguments(String query, @JsonProperty("num_results") int numResults, String livecrawl) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolsCallParams(String name, Arguments arguments) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(String jsonrpc, Integer id, String method, Object params) {
        public static Request initialize(int id) {
            return new Request("2.0", id, "initialize",
                    new InitializeParams("2025-03-26", new java.util.LinkedHashMap<>(),
                            new ClientInfo("web-search-service", "1.0")));
        }
        public static Request initialized() { return new Request("2.0", null, "notifications/initialized", null); }
        public static Request toolsCall(int id, String query, int numResults) {
            return new Request("2.0", id, "tools/call",
                    new ToolsCallParams("web_search_exa", new Arguments(query, numResults, "fallback")));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Content(String type, String text) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Result(List<Content> content) {
        public List<Content> safeContent() { return content == null ? List.of() : content; }
    }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Response(Result result) {
        public List<String> texts() {
            if (result == null) return List.of();
            return result.safeContent().stream()
                    .filter(c -> "text".equals(c.type()) && c.text() != null)
                    .map(Content::text).toList();
        }
    }
}

