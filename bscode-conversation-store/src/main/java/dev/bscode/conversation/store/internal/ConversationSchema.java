package dev.bscode.conversation.store.internal;

import dev.bscode.data.Migration;
import dev.bscode.data.Schema;

/**
 * Tables of the {@code conversations} database. Plain SQL that SQLite, PostgreSQL, MySQL and H2 all accept.
 * Times are epoch milliseconds. Never change a released migration: add one.
 */
final class ConversationSchema {

    static final String DATABASE = "conversations";

    static final Schema SCHEMA = Schema.of(
            Migration.of(1, "conversations, messages and tool calls", s -> {
                s.execute("CREATE TABLE conversation ("
                        + "id VARCHAR(36) PRIMARY KEY, "
                        + "title VARCHAR(200) NOT NULL, "
                        + "provider_id VARCHAR(200), "
                        + "model_id VARCHAR(200), "
                        + "created_at BIGINT NOT NULL, "
                        + "updated_at BIGINT NOT NULL)");
                s.execute("CREATE INDEX conversation_updated ON conversation (updated_at)");
                s.execute("CREATE TABLE message ("
                        + "conversation_id VARCHAR(36) NOT NULL REFERENCES conversation (id) ON DELETE CASCADE, "
                        + "seq INTEGER NOT NULL, "
                        + "role VARCHAR(20) NOT NULL, "
                        + "content TEXT NOT NULL, "
                        + "tool_call_id VARCHAR(200), "
                        + "created_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (conversation_id, seq))");
                s.execute("CREATE TABLE tool_call ("
                        + "conversation_id VARCHAR(36) NOT NULL, "
                        + "seq INTEGER NOT NULL, "
                        + "idx INTEGER NOT NULL, "
                        + "call_id VARCHAR(200), "
                        + "name VARCHAR(200) NOT NULL, "
                        + "arguments TEXT NOT NULL, "
                        + "PRIMARY KEY (conversation_id, seq, idx), "
                        + "FOREIGN KEY (conversation_id, seq) REFERENCES message (conversation_id, seq) ON DELETE CASCADE)");
            }),
            Migration.of(2, "provider data kept with answers (thinking, signatures)", s -> {
                s.execute("CREATE TABLE message_data ("
                        + "conversation_id VARCHAR(36) NOT NULL, "
                        + "seq INTEGER NOT NULL, "
                        + "name VARCHAR(100) NOT NULL, "
                        + "data_value TEXT NOT NULL, "
                        + "PRIMARY KEY (conversation_id, seq, name), "
                        + "FOREIGN KEY (conversation_id, seq) REFERENCES message (conversation_id, seq) ON DELETE CASCADE)");
            }),
            Migration.of(3, "the project folder a conversation works in", s -> {
                // No index: a long VARCHAR can't be indexed everywhere (MySQL), and the table is small.
                s.execute("ALTER TABLE conversation ADD COLUMN workspace VARCHAR(4000)");
            }));

    private ConversationSchema() {
    }
}
