package com.erika.websearch.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SearchResult(String title, String snippet, String url, String content) {
    public SearchResult(String title, String snippet, String url) {
        this(title, snippet, url, snippet);
    }

    @JsonCreator
    public static SearchResult create(@JsonProperty("title") String title,
                                      @JsonProperty("snippet") String snippet,
                                      @JsonProperty("url") String url,
                                      @JsonProperty("content") String content,
                                      @JsonProperty("text") String text) {
        String s = firstNonBlank(snippet, content, text);
        return new SearchResult(title == null ? "" : title, s, url == null ? "" : url, s);
    }

    public static SearchResult of(String title, String snippet, String url) {
        return new SearchResult(nz(title), nz(snippet), nz(url), nz(snippet));
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) if (v != null && !v.isBlank()) return v;
        return "";
    }

    private static String nz(String s) { return s == null ? "" : s.strip(); }
}
