package com.erika.ai;

import com.erika.config.ErikaProperties;
import com.erika.services.SearchService;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Chooses browser-context vs. plain assistant.chat, as {@code SessionService.askAi} did. */
public final class AiRouter {
    private AiRouter() {}

    public static String askAi(String userText, Assistant assistant, SearchService search,
                               Consumer<String> onStatus, BooleanSupplier stopped,
                               BrowserAiFlow browserFlow) throws Exception {
        if (stopped.getAsBoolean()) throw new InterruptedException("Session stopped");
        if ("browser".equals(ErikaProperties.INSTANCE.search.backend) && ErikaProperties.INSTANCE.search.enabled) {
            return browserFlow.askAiWithBrowserContext(userText, search, onStatus, stopped);
        }
        onStatus.accept("Ожидание ответа ИИ…");
        String answer = assistant.chat(userText);
        if (stopped.getAsBoolean()) throw new InterruptedException("Session stopped");
        if (answer == null || answer.isBlank()) {
            throw new IllegalStateException("AI server returned an empty response");
        }
        return answer.trim();
    }
}
