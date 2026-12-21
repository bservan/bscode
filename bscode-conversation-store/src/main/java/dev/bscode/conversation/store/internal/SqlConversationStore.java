package dev.bscode.conversation.store.internal;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;

import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.api.model.Role;
import dev.bscode.api.tool.ToolCall;
import dev.bscode.conversation.Conversation;
import dev.bscode.conversation.ConversationStore;
import dev.bscode.conversation.ConversationSummary;
import dev.bscode.data.Database;
import dev.bscode.data.Databases;
import dev.bscode.data.Page;
import dev.bscode.data.PageRequest;
import dev.bscode.data.Row;
import dev.bscode.data.Session;

/**
 * Conversations in the {@code conversations} database. A static reference: when the data layer goes,
 * this service goes with it (and its users, which take it dynamically, carry on without saving).
 */
@Component
public class SqlConversationStore implements ConversationStore {

    private static final String SUMMARY = "SELECT c.id, c.title, c.provider_id, c.model_id, c.created_at, c.updated_at, c.workspace, "
            + "(SELECT COUNT(*) FROM message m WHERE m.conversation_id = c.id) AS message_count FROM conversation c";

    private final Database db;
    private final Clock clock;

    @Activate
    public SqlConversationStore(@Reference Databases databases) {
        this(databases, Clock.systemUTC());
    }

    SqlConversationStore(Databases databases, Clock clock) {
        this.db = databases.open(ConversationSchema.DATABASE, ConversationSchema.SCHEMA);
        this.clock = clock;
    }

    @Deactivate
    void deactivate() {
        db.close();
    }

    @Override
    public ConversationSummary create(String title, ModelRef model, Path workspace) {
        if (workspace != null && !workspace.isAbsolute()) {
            throw new IllegalArgumentException("The project folder must be an absolute path: " + workspace);
        }
        String clean = cleanTitle(title);
        String id = UUID.randomUUID().toString();
        Instant now = clock.instant();
        db.execute(s -> s.update("INSERT INTO conversation (id, title, provider_id, model_id, created_at, updated_at, workspace) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)", id, clean, providerOf(model), modelOf(model), now, now,
                workspace == null ? null : workspace.toString()));
        return new ConversationSummary(id, clean, model, now, now, 0, workspace);
    }

    @Override
    public boolean append(String id, ModelRef model, List<ChatMessage> messages) {
        Instant now = clock.instant();
        return db.write(s -> {
            int changed = model == null
                    ? s.update("UPDATE conversation SET updated_at = ? WHERE id = ?", now, id)
                    : s.update("UPDATE conversation SET updated_at = ?, provider_id = ?, model_id = ? WHERE id = ?",
                            now, model.providerId(), model.modelId(), id);
            if (changed == 0) {
                return false;
            }
            int next = s.queryOne("SELECT MAX(seq) AS last FROM message WHERE conversation_id = ?",
                    r -> r.isNull("last") ? 0 : r.getInt("last") + 1, id).orElse(0);
            List<Object[]> rows = new ArrayList<>();
            List<Object[]> calls = new ArrayList<>();
            List<Object[]> data = new ArrayList<>();
            for (ChatMessage m : messages) {
                int seq = next++;
                rows.add(new Object[] {id, seq, m.role(), m.content(), m.toolCallId(), now});
                for (int i = 0; i < m.toolCalls().size(); i++) {
                    ToolCall call = m.toolCalls().get(i);
                    calls.add(new Object[] {id, seq, i, call.id(), call.name(), call.arguments()});
                }
                m.providerData().forEach((name, value) -> data.add(new Object[] {id, seq, name, value}));
            }
            s.batch("INSERT INTO message (conversation_id, seq, role, content, tool_call_id, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?)", rows);
            s.batch("INSERT INTO tool_call (conversation_id, seq, idx, call_id, name, arguments) VALUES (?, ?, ?, ?, ?, ?)",
                    calls);
            s.batch("INSERT INTO message_data (conversation_id, seq, name, data_value) VALUES (?, ?, ?, ?)", data);
            return true;
        });
    }

    @Override
    public Page<ConversationSummary> list(PageRequest page) {
        List<ConversationSummary> oneMore = db.read(s -> s.query(SUMMARY + " ORDER BY c.updated_at DESC, c.id LIMIT ? OFFSET ?",
                SqlConversationStore::summary, page.limit() + 1, page.offset()));
        return Page.of(oneMore, page);
    }

    @Override
    public Page<ConversationSummary> list(PageRequest page, Path workspace) {
        List<ConversationSummary> oneMore = db.read(s -> workspace == null
                ? s.query(SUMMARY + " WHERE c.workspace IS NULL ORDER BY c.updated_at DESC, c.id LIMIT ? OFFSET ?",
                        SqlConversationStore::summary, page.limit() + 1, page.offset())
                : s.query(SUMMARY + " WHERE c.workspace = ? ORDER BY c.updated_at DESC, c.id LIMIT ? OFFSET ?",
                        SqlConversationStore::summary, workspace.toString(), page.limit() + 1, page.offset()));
        return Page.of(oneMore, page);
    }

    @Override
    public Page<ConversationSummary> search(String query, PageRequest page, Path workspace) {
        if (query == null || query.isBlank()) {
            return list(page, workspace);
        }
        String pattern = "%" + query.strip().replace("!", "!!").replace("%", "!%")
                .replace("_", "!_") + "%";
        String sql = SUMMARY + " WHERE " + (workspace == null ? "c.workspace IS NULL" : "c.workspace = ?")
                + " AND (LOWER(c.title) LIKE LOWER(?) ESCAPE '!' OR EXISTS"
                + " (SELECT 1 FROM message m WHERE m.conversation_id = c.id"
                + " AND LOWER(m.content) LIKE LOWER(?) ESCAPE '!'))"
                + " ORDER BY c.updated_at DESC, c.id LIMIT ? OFFSET ?";
        List<Object> args = new ArrayList<>();
        if (workspace != null) {
            args.add(workspace.toString());
        }
        args.addAll(List.of(pattern, pattern, page.limit() + 1, page.offset()));
        return Page.of(db.read(s -> s.query(sql, SqlConversationStore::summary, args.toArray())), page);
    }

    @Override
    public Optional<Conversation> load(String id) {
        return db.read(s -> s.queryOne(SUMMARY + " WHERE c.id = ?", SqlConversationStore::summary, id)
                .map(summary -> new Conversation(summary, messages(s, id))));
    }

    private static List<ChatMessage> messages(Session s, String id) {
        Map<Integer, List<ToolCall>> calls = new HashMap<>();
        s.query("SELECT seq, call_id, name, arguments FROM tool_call WHERE conversation_id = ? ORDER BY seq, idx", r -> {
            calls.computeIfAbsent(r.getInt("seq"), k -> new ArrayList<>())
                    .add(new ToolCall(r.getString("call_id"), r.getString("name"), r.getString("arguments")));
            return null;
        }, id);
        Map<Integer, Map<String, String>> data = new HashMap<>();
        s.query("SELECT seq, name, data_value FROM message_data WHERE conversation_id = ?", r -> {
            data.computeIfAbsent(r.getInt("seq"), k -> new HashMap<>()).put(r.getString("name"), r.getString("data_value"));
            return null;
        }, id);
        return s.query("SELECT seq, role, content, tool_call_id FROM message WHERE conversation_id = ? ORDER BY seq",
                r -> new ChatMessage(r.getEnum("role", Role.class), r.getString("content"),
                        calls.get(r.getInt("seq")), r.getString("tool_call_id"), data.get(r.getInt("seq"))), id);
    }

    @Override
    public boolean rename(String id, String title) {
        String clean = cleanTitle(title);
        return db.write(s -> s.update("UPDATE conversation SET title = ? WHERE id = ?", clean, id)) > 0;
    }

    @Override
    public boolean delete(String id) {
        // Children first: the schema cascades too, but not every database enforces foreign keys.
        return db.write(s -> {
            s.update("DELETE FROM message_data WHERE conversation_id = ?", id);
            s.update("DELETE FROM tool_call WHERE conversation_id = ?", id);
            s.update("DELETE FROM message WHERE conversation_id = ?", id);
            return s.update("DELETE FROM conversation WHERE id = ?", id) > 0;
        });
    }

    private static ConversationSummary summary(Row r) {
        String provider = r.getString("provider_id");
        String model = r.getString("model_id");
        return new ConversationSummary(r.getString("id"), r.getString("title"),
                provider != null && model != null ? new ModelRef(provider, model) : null,
                r.getInstant("created_at"), r.getInstant("updated_at"), r.getInt("message_count"),
                r.isNull("workspace") ? null : Path.of(r.getString("workspace")));
    }

    static String cleanTitle(String title) {
        String clean = title == null ? "" : title.strip().replaceAll("\\s+", " ");
        if (clean.isEmpty()) {
            throw new IllegalArgumentException("A conversation needs a title");
        }
        return clean.length() <= MAX_TITLE_LENGTH ? clean : clean.substring(0, MAX_TITLE_LENGTH - 1) + "…";
    }

    private static String providerOf(ModelRef model) {
        return model == null ? null : model.providerId();
    }

    private static String modelOf(ModelRef model) {
        return model == null ? null : model.modelId();
    }
}
