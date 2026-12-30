package com.erika.websearch.provider;

import com.erika.websearch.dto.SearchResult;
import java.util.List;

/** Explicit outcome instead of throws-for-empty: OK / EMPTY / ERROR are distinct. */
public sealed interface ProviderResult permits ProviderResult.Ok, ProviderResult.Empty, ProviderResult.Error {
    enum Status { OK, EMPTY, ERROR }
    record Ok(List<SearchResult> results) implements ProviderResult {}
    record Empty() implements ProviderResult {}
    record Error(String message) implements ProviderResult {}
    static ProviderResult ok(List<SearchResult> results) { return results.isEmpty() ? empty() : new Ok(List.copyOf(results)); }
    static ProviderResult empty() { return new Empty(); }
    static ProviderResult error(String message) { return new Error(message == null ? "" : message); }
    default Status status() {
        return this instanceof Ok ? Status.OK : this instanceof Empty ? Status.EMPTY : Status.ERROR;
    }
    default List<SearchResult> results() { return this instanceof Ok ok ? ok.results() : List.of(); }
    default String errorMessage() { return this instanceof Error e ? e.message() : ""; }
}
