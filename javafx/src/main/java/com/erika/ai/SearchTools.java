package com.erika.ai;

import com.erika.services.SearchService;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;

import java.util.function.Consumer;

/** {@code web_search} tool exposed to the model via LangChain4j {@link Tool}. */
public final class SearchTools {
    private final SearchService search;
    private final Consumer<String> status;

    public SearchTools(SearchService search) { this(search, null); }

    public SearchTools(SearchService search, Consumer<String> status) {
        this.search = search;
        this.status = status;
    }

    @Tool("Search the internet for up-to-date or factual information")
    public String webSearch(@P("Search query") String query) {
        if (status != null) status.accept("Ищу в интернете…");
        if (query == null || query.isBlank()) return "No search results found.";
        return SearchService.formatForTool(search.search(query.trim()));
    }
}
