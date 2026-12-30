package com.erika.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

public final class TtsDtos {
    private TtsDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PingRequest(String type) {
        public PingRequest() { this("ping"); }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SynthesizeRequest(String type, String text, String voice, Double speed) {
        public SynthesizeRequest(String text) { this("synthesize", text, null, null); }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Response(String status, int bytes, int sample_rate, String error) {
        public boolean ok() { return "ok".equals(status); }
    }
}
