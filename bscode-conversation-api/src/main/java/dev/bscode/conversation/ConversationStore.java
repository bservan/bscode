package dev.bscode.conversation;

import java.util.List;
import java.util.Optional;

import org.osgi.annotation.versioning.ProviderType;

import dev.bscode.api.agent.ModelRef;
import dev.bscode.api.model.ChatMessage;
import dev.bscode.data.Page;
import dev.bscode.data.PageRequest;

/**
 * Keeps conversations. Every method blocks (it reads or writes a database): never call one on the FX
 * thread. Failures of the storage are {@link dev.bscode.data.DataException}s.
 */
@ProviderType
public interface ConversationStore {

    /** Longest title kept; longer ones are cut. */
    int MAX_TITLE_LENGTH = 200;

    /**
     * Creates an empty conversation.
     *
     * @param title blank titles are not allowed
     * @param model null when not known yet
     */
    ConversationSummary create(String title, ModelRef model);

    /**
     * Adds messages at the end of a conversation, all or none.
     *
     * @param model the model used for them, or null to keep the one stored
     * @return false when there is no conversation with this id
     */
    boolean append(String id, ModelRef model, List<ChatMessage> messages);

    /** Conversations, most recently updated first. */
    Page<ConversationSummary> list(PageRequest page);

    /** A conversation with its messages; empty when there is none with this id. */
    Optional<Conversation> load(String id);

    /** @return false when there is no conversation with this id */
    boolean rename(String id, String title);

    /** Deletes a conversation and its messages. @return false when there was none with this id */
    boolean delete(String id);
}
