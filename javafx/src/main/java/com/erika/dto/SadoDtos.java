package com.erika.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

public final class SadoDtos {
    private SadoDtos() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EndRequest(String type) {
        public EndRequest() { this("end"); }
    }

    /** Server text frames: ready / partial / sentence / final / error / informational. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(String type, String text, String message) {}
}
