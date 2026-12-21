package dev.bscode.conversation;

import java.nio.file.Path;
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
    default ConversationSummary create(String title, ModelRef model) {
        return create(title, model, null);
    }

    /**
     * Creates an empty conversation that works in a project folder.
     *
     * @param title     blank titles are not allowed
     * @param model     null when not known yet
     * @param workspace the project folder (absolute); null for a chat without one
     * @since 1.1
     */
    ConversationSummary create(String title, ModelRef model, Path workspace);

    /**
     * Adds messages at the end of a conversation, all or none.
     *
     * @param model the model used for them, or null to keep the one stored
     * @return false when there is no conversation with this id
     */
    boolean append(String id, ModelRef model, List<ChatMessage> messages);

    /** All conversations, with or without a project folder, most recently updated first. */
    Page<ConversationSummary> list(PageRequest page);

    /**
     * The conversations of one project folder, most recently updated first.
     *
     * @param workspace the folder as given to {@link #create(String, ModelRef, Path)}; null for the
     *                  conversations without a folder
     * @since 1.1
     */
    Page<ConversationSummary> list(PageRequest page, Path workspace);

    /**
     * Literal substring search in titles and message text within one workspace (null: no project).
     * Blank queries list the workspace. Case folding follows the database's LOWER implementation.
     * Results are distinct conversations, newest first. @since 1.2
     */
    Page<ConversationSummary> search(String query, PageRequest page, Path workspace);

    /** A conversation with its messages; empty when there is none with this id. */
    Optional<Conversation> load(String id);

    /** @return false when there is no conversation with this id */
    boolean rename(String id, String title);

    /** Deletes a conversation and its messages. @return false when there was none with this id */
    boolean delete(String id);
}
