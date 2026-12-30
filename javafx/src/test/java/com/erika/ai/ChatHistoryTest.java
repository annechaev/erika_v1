package com.erika.ai;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChatHistoryTest {

    private static ChatMessage user(String t) { return UserMessage.from(t); }
    private static ChatMessage ai(String t) { return AiMessage.from(t); }
    private static ChatMessage sys(String t) { return SystemMessage.from(t); }

    private static ChatMessage toolResult(String id, String name) {
        return ToolExecutionResultMessage.builder()
                .id(id).toolName(name).text("result-" + id).build();
    }

    private static List<ChatMessage> pairs(int n) {
        List<ChatMessage> h = new ArrayList<>();
        for (int i = 1; i <= n; i++) {
            h.add(user("u" + i));
            h.add(ai("a" + i));
        }
        return h;
    }

    @Test
    void tenPairsKeepsLastThreePlusAllSystem() {
        List<ChatMessage> h = new ArrayList<>();
        h.add(sys("system"));
        h.addAll(pairs(10));
        List<ChatMessage> out = ChatHistory.trimHistory(h, 3);
        assertEquals(List.of("system", "u8", "a8", "u9", "a9", "u10", "a10"),
                texts(out));
    }

    @Test
    void twoPairsUnchanged() {
        List<ChatMessage> h = pairs(2);
        assertEquals(h, ChatHistory.trimHistory(h, 3));
    }

    @Test
    void startsWithAssistantDropped() {
        List<ChatMessage> h = new ArrayList<>(List.of(ai("orphan"), toolResult("1", "web_search")));
        h.addAll(pairs(2));
        List<ChatMessage> out = ChatHistory.trimHistory(h, 3);
        assertEquals(List.of("u1", "a1", "u2", "a2"), texts(out));
        assertTrue(out.get(0).type() == dev.langchain4j.data.message.ChatMessageType.USER);
    }

    @Test
    void systemMidHistoryPreservedAtFront() {
        List<ChatMessage> h = new ArrayList<>(pairs(5));
        h.add(3, sys("late-system"));
        List<ChatMessage> out = ChatHistory.trimHistory(h, 3);
        assertEquals(List.of("late-system", "u3", "a3", "u4", "a4", "u5", "a5"), texts(out));
    }

    @Test
    void toolPairCutWholeNoDangling() {
        // pair 1: user + AI(tool call) + tool result; pairs 2..5 plain
        List<ChatMessage> h = new ArrayList<>(List.of(
                user("u1"), AiMessage.from("call"), toolResult("1", "web_search"), ai("a1")));
        for (int i = 2; i <= 5; i++) { h.add(user("u" + i)); h.add(ai("a" + i)); }
        List<ChatMessage> out = ChatHistory.trimHistory(h, 3);
        assertEquals(List.of("u3", "a3", "u4", "a4", "u5", "a5"), texts(out));
    }

    @Test
    void toolPairKeptWholeWhenInWindow() {
        List<ChatMessage> h = new ArrayList<>(List.of(
                user("u1"), AiMessage.from("call"), toolResult("1", "web_search"), ai("a1")));
        List<ChatMessage> out = ChatHistory.trimHistory(h, 3);
        assertEquals(4, out.size());
        assertEquals("result-1", ((ToolExecutionResultMessage) out.get(2)).text());
    }

    @Test
    void emptyReturnsEmpty() {
        assertTrue(ChatHistory.trimHistory(List.of(), 3).isEmpty());
        assertTrue(ChatHistory.trimHistory(null, 3).isEmpty());
    }

    @Test
    void inputNotMutated() {
        List<ChatMessage> h = pairs(6);
        List<ChatMessage> copy = new ArrayList<>(h);
        ChatHistory.trimHistory(h, 3);
        assertEquals(copy, h);
    }

    @Test
    void maxPairsZeroKeepsOnlySystem() {
        List<ChatMessage> h = new ArrayList<>(List.of(sys("s")));
        h.addAll(pairs(2));
        assertEquals(List.of("s"), texts(ChatHistory.trimHistory(h, 0)));
    }

    @Test
    void memoryTrimsOnAddAndKeepsCurrentUser() {
        HistoryChatMemory mem = new HistoryChatMemory("t", 3);
        mem.add(sys("system"));
        for (int i = 1; i <= 5; i++) { mem.add(user("u" + i)); mem.add(ai("a" + i)); }
        // 5 completed pairs -> last 3
        assertEquals(List.of("system", "u3", "a3", "u4", "a4", "u5", "a5"), texts(mem.messages()));
        // Current user message is added before the request: it must not displace history
        mem.add(user("u6"));
        assertEquals(List.of("system", "u3", "a3", "u4", "a4", "u5", "a5", "u6"), texts(mem.messages()));
        // Once the AI reply arrives, trim back to maxPairs
        mem.add(ai("a6"));
        assertEquals(List.of("system", "u4", "a4", "u5", "a5", "u6", "a6"), texts(mem.messages()));
    }

    private static List<String> texts(List<ChatMessage> msgs) {
        List<String> out = new ArrayList<>();
        for (ChatMessage m : msgs) {
            if (m instanceof UserMessage u) out.add(u.singleText());
            else if (m instanceof AiMessage a) out.add(a.text());
            else if (m instanceof SystemMessage s) out.add(s.text());
            else if (m instanceof ToolExecutionResultMessage t) out.add(t.text());
            else out.add(m.type().name());
        }
        return out;
    }
}
