package dev.bscode.api.ui;

import java.util.Map;

import org.osgi.annotation.versioning.ProviderType;

/**
 * Shows another page, as if the user had picked it: offered by the shell. Any thread. Take it as an
 * OPTIONAL DYNAMIC reference; pages may be missing (check {@link #has}).
 */
@ProviderType
public interface Navigator {

    /** Shows the page with this {@link UiContribution#id()} and passes it the arguments; false when there is none. */
    boolean open(String pageId, Map<String, String> arguments);

    /** Whether a page with this id is there. */
    boolean has(String pageId);
}
