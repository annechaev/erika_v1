package com.erika.ai;

import com.erika.config.ErikaProperties;

import com.erika.services.SearchService;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;

/**
 * LangChain4j wiring for the local llama-server (OpenAI-compatible API).
 * Replaces the former hand-rolled {@code AiClient}: {@link OpenAiChatModel}
 * performs HTTP/JSON/tool-call parsing and {@link AiServices} runs the
 * tool-calling loop internally. The main assistant keeps dialog history via
 * {@link HistoryChatMemory} (system prompt + last {@code ai.historyMaxPairs}
 * user/assistant pairs); {@link #assistantWithoutTools()} stays stateless.
 */
public final class AiConfig {
    private static final String SYSTEM_PROMPT =
            "You are Erika, a voice assistant. Answer briefly, in Russian, "
            + "in one or two sentences, without reasoning out loud. "
            + "Use the web_search tool when the answer needs up-to-date or factual "
            + "information you are unsure about, then answer from the search results.";

    private AiConfig() {}

    public static ChatModel chatModel() {
        String base = ErikaProperties.INSTANCE.ai.url;
        if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return OpenAiChatModel.builder()
                .baseUrl(base + "/v1")
                .apiKey("not-needed") // llama-server is local and unauthenticated
                .modelName(ErikaProperties.INSTANCE.ai.model)
                .temperature(ErikaProperties.INSTANCE.ai.temperature)
                .maxTokens(ErikaProperties.INSTANCE.ai.maxTokens)
                .timeout(Duration.ofMillis(ErikaProperties.INSTANCE.ai.timeoutMs))
                // One retry: transient local-server hiccups; Stop interrupts the
                // caller thread, so retries cannot outlive the session wait.
                .maxRetries(1)
                .logRequests(ErikaProperties.INSTANCE.ai.debugLog)
                .logResponses(ErikaProperties.INSTANCE.ai.debugLog)
                // No first-class builder option for this; customParameters are
                // forwarded verbatim into the request body. Gemma 4 must not burn
                // the whole max_tokens budget on reasoning_content.
                .customParameters(Map.of("chat_template_kwargs",
                        Map.of("enable_thinking", false)))
                .build();
    }

    /** Build the assistant. When search is disabled, no tools are registered. */
    public static Assistant assistant(SearchService search) {
        return assistant(search, null);
    }

    public static Assistant assistant(SearchService search, java.util.function.Consumer<String> status) {
        // Seed the system prompt into memory once; do NOT also call
        // .systemMessage(...) here, or it would be re-added on every chat().
        HistoryChatMemory memory = new HistoryChatMemory("main", ErikaProperties.INSTANCE.ai.historyMaxPairs);
        memory.add(SystemMessage.from(SYSTEM_PROMPT));
        var builder = AiServices.builder(Assistant.class)
                .chatModel(chatModel())
                .chatMemory(memory);
        if (ErikaProperties.INSTANCE.search.enabled) {
            builder.tools(new SearchTools(search, status));
        }
        return builder.build();
    }

    /** Assistant without tools, for answering from already-fetched browser context. */
    public static Assistant assistantWithoutTools() {
        return AiServices.builder(Assistant.class)
                .chatModel(chatModel())
                .systemMessage(SYSTEM_PROMPT)
                .build();
    }

    /** Liveness check for the startup status line: GET /health, 200 = OK. */
    public static boolean ping() {
        try {
            String base = ErikaProperties.INSTANCE.ai.url;
            if (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/health"))
                    .timeout(Duration.ofSeconds(5)).GET().build();
            return HttpClient.newHttpClient()
                    .send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) {
            return false;
        }
    }
}
