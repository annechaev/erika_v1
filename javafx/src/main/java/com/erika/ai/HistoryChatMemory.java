package com.erika.ai;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.memory.ChatMemory;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link ChatMemory} that trims on every {@link #add}: stores all
 * {@code SYSTEM} messages plus the last {@code maxPairs} user/assistant pairs
 * (see {@link ChatHistory#trimHistory}). Used by {@link AiConfig} instead of
 * {@code MessageWindowChatMemory}, which drops messages one-by-one and can
 * leave a dangling tool result. The system prompt is seeded once by the caller;
 * do not also set {@code systemMessage} on the {@code AiServices} builder,
 * or it would be re-added on every call.
 */
public final class HistoryChatMemory implements ChatMemory {
    private final Object id;
    private final int maxPairs;
    private final List<ChatMessage> messages = new ArrayList<>();

    public HistoryChatMemory(Object id, int maxPairs) {
        this.id = id;
        this.maxPairs = maxPairs;
    }

    @Override public Object id() { return id; }

    @Override
    public synchronized void add(ChatMessage message) {
        if (message == null) return;
        messages.add(message);
        // AiServices adds the current USER message before fetching messages()
        // for the request, so trimming to maxPairs there would displace the
        // oldest history pair. Keep maxPairs history pairs + the in-flight
        // USER; once its AI/tool messages arrive, trim back to maxPairs.
        int limit = message.type() == dev.langchain4j.data.message.ChatMessageType.USER
                ? maxPairs + 1 : maxPairs;
        List<ChatMessage> trimmed = ChatHistory.trimHistory(messages, limit);
        messages.clear();
        messages.addAll(trimmed);
    }

    @Override
    public synchronized List<ChatMessage> messages() {
        return new ArrayList<>(messages);
    }

    @Override
    public synchronized void clear() { messages.clear(); }
}
