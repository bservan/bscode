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
        return open(dir);
    }

    private SqlConversationStore open(Path where) {
        databases = new JdbcDatabases(new SqliteDataSourceFactory(where), 4, Duration.ofSeconds(10), Clock.systemUTC());
        return new SqlConversationStore(databases, new TickingClock());
    }

    @AfterEach
    void tearDown() {
        store.deactivate();
        databases.deactivate();
    }

    @Test
    void searchMatchesTitlesAndMessagesLiterallyWithinWorkspace() {
        Path project = dir.resolve("project");
        var title = store.create("Needle title", null, project);
        var body = store.create("Other", null, project);
        store.append(body.id(), null, List.of(ChatMessage.user("NEEDLE 100%_!"),
                ChatMessage.assistant("needle again", null)));
        store.create("needle outside", null);
        var first = store.search("needle", PageRequest.first(1), project);
        assertEquals(List.of(body.id()), first.items().stream().map(ConversationSummary::id).toList());
        assertTrue(first.hasMore());
        assertEquals(title.id(), store.search("needle", first.next(), project).items().getFirst().id());
        assertEquals(1, store.search("%_!", PageRequest.first(50), project).items().size());
        assertEquals(1, store.search("needle", PageRequest.first(50), null).items().size());
        assertEquals(store.list(PageRequest.first(50), project), store.search("  ", PageRequest.first(50), project));
        store.rename(title.id(), "Renamed");
        store.delete(body.id());
        assertTrue(store.search("needle", PageRequest.first(50), project).items().isEmpty());
        assertEquals(1, store.search("renamed", PageRequest.first(50), project).items().size());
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

    @Test
    void projectConversationsAreListedByFolder() {
        Path app = dir.resolve("app").toAbsolutePath();
        Path lib = dir.resolve("lib").toAbsolutePath();
        ConversationSummary plain = store.create("plain", null);
        ConversationSummary inApp = store.create("in app", GEMMA, app);
        ConversationSummary inLib = store.create("in lib", null, lib);
        assertEquals(app, inApp.workspace());
        assertEquals(List.of(plain.id()), ids(store.list(new PageRequest(0, 10), null)));
        assertEquals(List.of(inApp.id()), ids(store.list(new PageRequest(0, 10), app)));
        assertEquals(List.of(inLib.id()), ids(store.list(new PageRequest(0, 10), lib)));
        assertEquals(3, store.list(new PageRequest(0, 10)).items().size(), "all of them");
        assertEquals(app, store.load(inApp.id()).orElseThrow().summary().workspace());
        assertEquals(null, store.load(plain.id()).orElseThrow().summary().workspace());
        assertThrows(IllegalArgumentException.class, () -> store.create("x", null, Path.of("relative")));
    }

    private static List<String> ids(dev.bscode.data.Page<ConversationSummary> page) {
        return page.items().stream().map(ConversationSummary::id).toList();
    }

    @Test
    void conversationsSavedBeforeProjectsExistedStillLoad() {
        store.deactivate();
        databases.deactivate();
        Path older = dir.resolve("older"); // a database made by the version before projects
        databases = new JdbcDatabases(new SqliteDataSourceFactory(older), 4, Duration.ofSeconds(10), Clock.systemUTC());
        var old = new dev.bscode.data.Schema(ConversationSchema.SCHEMA.migrations().subList(0, 2));
        var db = databases.open(ConversationSchema.DATABASE, old);
        db.execute(s -> s.update("INSERT INTO conversation (id, title, created_at, updated_at) VALUES (?, ?, ?, ?)",
                "old-1", "from before", java.time.Instant.EPOCH, java.time.Instant.EPOCH));
        db.close();
        databases.deactivate();

        store = open(older);
        ConversationSummary old1 = store.load("old-1").orElseThrow().summary();
        assertEquals("from before", old1.title());
        assertEquals(null, old1.workspace());
        assertEquals(List.of("old-1"), ids(store.list(new PageRequest(0, 10), null)));
    }
}
