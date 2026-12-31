package com.erika.ai;

import com.erika.services.SearchService;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Browser-context AI path, ported verbatim from the former
 * {@code SessionService.askAiWithBrowserContext} /
 * {@code assistantWithoutToolsChat} / {@code extractJsonString}.
 * First ask the model (no tools) if a web search is needed; only on
 * need_search=true, fetch page text for the model's query, then answer from it.
 */
public final class BrowserAiFlow {
    static final int BROWSER_MIN_TEXT = 50;
    static final int BROWSER_MAX_CONTEXT = 4000;

    public String askAiWithBrowserContext(String userText, SearchService search,
                                          Consumer<String> onStatus,
                                          BooleanSupplier stopped) throws Exception {
        if (stopped.getAsBoolean()) throw new InterruptedException("Session stopped");
        String decision;
        try {
            onStatus.accept("Ожидание ответа ИИ…");
            decision = AiConfig.assistantWithoutTools().chat(
                    "Определи, нужен ли поиск в интернете для ответа на вопрос. "
                    + "Ответь ТОЛЬКО JSON, без пояснений: "
                    + "{\"need_search\": true, \"query\": \"краткий поисковый запрос\"} "
                    + "или {\"need_search\": false}.\nВопрос: " + userText);
        } catch (Exception e) {
            // Gate failed: answer directly, do not call the browser.
            System.out.println("[browser] need_search gate failed: " + e);
            decision = null;
        }
        boolean needSearch = decision != null && decision.contains("\"need_search\"")
                && !decision.contains("\"need_search\": false") && !decision.contains("\"need_search\":false")
                && decision.contains("true");
        if (!needSearch) {
            System.out.println("[browser] need_search=false, skipping browser");
            onStatus.accept("Ожидание ответа ИИ…");
            String answer = assistantWithoutToolsChat(userText);
            if (answer == null || answer.isBlank()) {
                throw new IllegalStateException("AI server returned an empty response");
            }
            return answer.trim();
        }
        String query = extractJsonString(decision, "query");
        if (query == null || query.isBlank()) query = userText;
        System.out.println("[browser] need_search=true, query=\"" + query + "\"");
        if (stopped.getAsBoolean()) throw new InterruptedException("Session stopped");
        onStatus.accept("Ищу в интернете…");
        String context = search.searchBrowserText(query);
        if (context == null || context.length() < BROWSER_MIN_TEXT) {
            onStatus.accept("Не удалось получить данные из браузера, попробуйте позже");
            return "Не удалось получить данные из браузера. Попробуйте ещё раз позже.";
        }
        if (stopped.getAsBoolean()) throw new InterruptedException("Session stopped");
        String prompt = "Ответь на вопрос пользователя, используя приведённые данные. "
                + "Если данных недостаточно — скажи об этом. "
                + "Не начинай ответ вступлением о поиске: фраза «Сейчас поищу» уже произнесена отдельно.\n\n"
                + "Вопрос пользователя: " + userText + "\n\n"
                + "Данные из браузера:\n" + context.substring(0, Math.min(context.length(), BROWSER_MAX_CONTEXT));
        onStatus.accept("Ожидание ответа ИИ…");
        String answer;
        try {
            answer = AiConfig.assistantWithoutTools().chat(prompt);
        } catch (Exception e) {
            System.out.println("[browser] model call failed: " + e);
            return "Не удалось получить ответ от модели. Попробуйте ещё раз.";
        }
        if (answer == null || answer.isBlank()) {
            return "Не удалось получить ответ от модели. Попробуйте ещё раз.";
        }
        return answer.trim();
    }

    public String assistantWithoutToolsChat(String prompt) {
        try { return AiConfig.assistantWithoutTools().chat(prompt); }
        catch (Exception e) {
            System.out.println("[browser] model call failed: " + e);
            return null;
        }
    }

    /** Extract a JSON string field value, e.g. "query", from raw model output; null if absent. */
    public static String extractJsonString(String json, String key) {
        if (json == null) return null;
        int k = json.indexOf("\"" + key + "\"");
        if (k < 0) return null;
        int colon = json.indexOf(':', k + key.length() + 2);
        if (colon < 0) return null;
        int i = colon + 1;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder sb = new StringBuilder();
        for (i++; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') return sb.toString();
            if (c == '\\' && i + 1 < json.length()) { i++; sb.append(json.charAt(i)); }
            else sb.append(c);
        }
        return null;
    }
}
