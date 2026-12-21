package dev.bscode.connection;

import java.util.List;
import java.util.Optional;

import org.osgi.annotation.versioning.ConsumerType;

/**
 * One configured endpoint. Register it as a service from the component that holds the endpoint (often
 * the same object as its {@code ModelProvider} or {@code ToolProvider}). Texts are in the current
 * language ({@code I18n.locale()}).
 */
@ConsumerType
public interface Connection {

    /** Unique and stable while the app runs, e.g. {@code openai:ollama}. */
    String id();

    /** As the user named it. */
    String name();

    /** What kind of endpoint, for people: "OpenAI-compatible model server", "MCP server". */
    String type();

    /** Where it goes: a URL or a command. Never a secret. */
    String target();

    /** What {@link ConnectionStatus#resources()} lists, for people ("Models", "Tools"), or null. */
    default String resourcesTitle() {
        return null;
    }

    /** The last known status. Cheap and non-blocking: any thread, the FX thread included. */
    ConnectionStatus status();

    /** Tests the connection now and returns the new status. Blocks: never on the FX thread. */
    ConnectionStatus check();

    /**
     * What the user can do now besides Test, e.g. sign in or out. Cheap and non-blocking, like
     * {@link #status()}: the Connections page asks again whenever it shows the card.
     */
    default List<ConnectionAction> actions() {
        return List.of();
    }

    /** The settings that describe this connection, to open them from the Connections page. */
    default Optional<SettingsRef> settings() {
        return Optional.empty();
    }
}
