package dev.bscode.conversation.store.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.FinishReason;
import dev.bscode.api.model.ChatResult;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.conversation.Conversation;
import dev.bscode.conversation.ConversationStore;
import dev.bscode.conversation.ConversationSummary;
import dev.bscode.data.Page;
import dev.bscode.data.PageRequest;
import dev.bscode.data.jdbc.internal.JdbcDatabases;
import dev.bscode.data.sqlite.internal.SqliteDataSourceFactory;

class SqlConversationStoreTest {

    private static final ModelRef GEMMA = new ModelRef("ollama", "gemma");
    private static final ModelRef GPT = new ModelRef("openai", "gpt");

    /** A clock that moves forward one second on every reading, so that every change has its own time. */
    private static final class TickingClock extends Clock {
        private Instant now = Instant.parse("2026-12-15T10:00:00Z");

        @Override
        public synchronized Instant instant() {
            now = now.plusSeconds(1);
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @TempDir
    Path dir;
    private JdbcDatabases databases;
    private SqlConversationStore store;

    @BeforeEach
    void setUp() {
        store = open();
    }

    private SqlConversationStore open() {
        databases = new JdbcDatabases(new SqliteDataSourceFactory(dir), 4, Duration.ofSeconds(10), Clock.systemUTC());
        return new SqlConversationStore(databases, new TickingClock());
    }

    @AfterEach
    void tearDown() {
        store.deactivate();
        databases.deactivate();
    }

    @Test
    void messagesWithToolCallsComeBackInOrder() {
        ConversationSummary created = store.create("  What   time\nis it?  ", GEMMA);
        assertEquals("What time is it?", created.title());

        List<ChatMessage> first = List.of(
                ChatMessage.user("What time is it?"),
                ChatMessage.assistant("", List.of(new ToolCall("c1", "get_current_time", "{\"zone\":\"UTC\"}"),
                        new ToolCall("c2", "get_date", null))),
                ChatMessage.toolResult("c1", "10:00"),
                ChatMessage.toolResult("c2", "2026-12-15"),
                ChatMessage.assistant("It is 10:00 on 15 December.", null));
        assertTrue(store.append(created.id(), null, first));
        assertTrue(store.append(created.id(), GPT, List.of(ChatMessage.user("Thanks!"), ChatMessage.assistant("You're welcome.", null))));

        Conversation loaded = store.load(created.id()).orElseThrow();
        assertEquals(7, loaded.messages().size());
        assertEquals(first, loaded.messages().subList(0, 5));
        assertEquals("{}", loaded.messages().get(1).toolCalls().get(1).arguments());
        assertEquals(ChatMessage.user("Thanks!"), loaded.messages().get(5));
        assertEquals(7, loaded.summary().messageCount());
        assertEquals(GPT, loaded.summary().model(), "the model of the last messages");
        assertTrue(loaded.summary().updated().isAfter(loaded.summary().created()));
    }

    @Test
    void listIsNewestFirstInPages() {
        ConversationSummary a = store.create("a", null);
        ConversationSummary b = store.create("b", null);
        ConversationSummary c = store.create("c", GEMMA);
        store.append(a.id(), null, List.of(ChatMessage.user("again")));

        Page<ConversationSummary> first = store.list(PageRequest.first(2));
        assertEquals(List.of("a", "c"), first.items().stream().map(ConversationSummary::title).toList());
        assertTrue(first.hasMore());
        assertEquals(1, first.items().get(0).messageCount());
        assertEquals(GEMMA, first.items().get(1).model());
        assertNull(store.load(b.id()).orElseThrow().summary().model());

        Page<ConversationSummary> second = store.list(first.next());
        assertEquals(List.of("b"), second.items().stream().map(ConversationSummary::title).toList());
        assertFalse(second.hasMore());
        assertEquals(c.id(), first.items().get(1).id());
    }

    @Test
    void renameKeepsThePlaceInTheList() {
        ConversationSummary a = store.create("a", null);
        store.create("b", null);
        assertTrue(store.rename(a.id(), "renamed"));
        assertEquals(List.of("b", "renamed"), store.list(PageRequest.first(10)).items().stream()
                .map(ConversationSummary::title).toList());
        assertThrows(IllegalArgumentException.class, () -> store.rename(a.id(), "  "));
        assertEquals(ConversationStore.MAX_TITLE_LENGTH, store.create("x".repeat(500), null).title().length());
    }

    @Test
    void providerDataComesBackWithItsMessage() {
        ConversationSummary c = store.create("thinking", GEMMA);
        ChatMessage answer = ChatMessage.assistant(new ChatResult("", List.of(new ToolCall("c1", "t", "{}")),
                FinishReason.TOOL_CALLS, Map.of("anthropic", "[{\"type\":\"thinking\",\"signature\":\"s1\"}]",
                        "gemini", "{\"c1\":\"sig\"}")));
        store.append(c.id(), null, List.of(ChatMessage.user("hi"), answer, ChatMessage.toolResult("c1", "ok")));

        List<ChatMessage> loaded = store.load(c.id()).orElseThrow().messages();

        assertEquals(answer, loaded.get(1));
        assertEquals(Map.of(), loaded.get(0).providerData());
    }

    @Test
    void deleteRemovesTheMessagesToo() {
        ConversationSummary a = store.create("a", null);
        store.append(a.id(), null, List.of(ChatMessage.assistant(new ChatResult("", List.of(new ToolCall("c1", "t", "{}")),
                FinishReason.TOOL_CALLS, Map.of("test", "data"))),
                ChatMessage.toolResult("c1", "ok")));
        assertTrue(store.delete(a.id()));
        assertFalse(store.delete(a.id()));
        assertTrue(store.load(a.id()).isEmpty());
        assertTrue(store.list(PageRequest.first(10)).items().isEmpty());
    }

    @Test
    void unknownIdsChangeNothing() {
        assertFalse(store.append("nope", GEMMA, List.of(ChatMessage.user("hi"))));
        assertFalse(store.rename("nope", "x"));
        assertTrue(store.load("nope").isEmpty());
    }

    @Test
    void conversationsSurviveARestart() {
        ConversationSummary a = store.create("kept", GEMMA);
        store.append(a.id(), null, List.of(ChatMessage.user("hello")));
        store.deactivate();
        databases.deactivate();

        store = open();
        Conversation loaded = store.load(a.id()).orElseThrow();
        assertEquals("kept", loaded.summary().title());
        assertEquals(List.of(ChatMessage.user("hello")), loaded.messages());
    }
}
