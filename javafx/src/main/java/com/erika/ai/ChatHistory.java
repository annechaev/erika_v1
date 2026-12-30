package com.erika.ai;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageType;

import java.util.ArrayList;
import java.util.List;

/** Sliding history window: all {@code SYSTEM} messages, then the last {@code maxPairs} pairs. */
public final class ChatHistory {
    private ChatHistory() {}

    /**
     * Returns a new chronological list: every {@code SYSTEM} message first (in
     * original order, not counted toward the limit), followed by the last
     * {@code maxPairs} pairs. A pair starts at a {@code USER} message and runs
     * until the next {@code USER} (or end), so {@code AI} messages and their
     * {@code TOOL_EXECUTION_RESULT} messages are cut only as a whole group —
     * never leaving a tool result without its preceding AI call. Leading
     * non-{@code USER} messages (orphan {@code AI}/{@code TOOL_EXECUTION_RESULT})
     * are dropped so the window starts with {@code USER}. The input list is not mutated.
     */
    public static List<ChatMessage> trimHistory(List<ChatMessage> history, int maxPairs) {
        if (history == null || history.isEmpty()) return new ArrayList<>();
        List<ChatMessage> systems = new ArrayList<>();
        List<ChatMessage> rest = new ArrayList<>();
        for (ChatMessage m : history) {
            if (m != null && m.type() == ChatMessageType.SYSTEM) systems.add(m);
            else if (m != null) rest.add(m);
        }
        // Index of the maxPairs-th-from-last USER in rest; everything from there on is kept.
        int start = rest.size();
        if (maxPairs > 0) {
            int seen = 0;
            for (int i = rest.size() - 1; i >= 0; i--) {
                if (rest.get(i).type() == ChatMessageType.USER && ++seen == maxPairs) { start = i; break; }
            }
            if (seen < maxPairs) start = 0; // fewer pairs than the limit: keep all
        } else {
            start = rest.size(); // maxPairs <= 0: no pairs at all
        }
        // Drop a leading orphan group (AI/tool results before the first USER).
        while (start < rest.size() && rest.get(start).type() != ChatMessageType.USER) start++;
        List<ChatMessage> out = new ArrayList<>(systems);
        out.addAll(rest.subList(start, rest.size()));
        return out;
    }
}
