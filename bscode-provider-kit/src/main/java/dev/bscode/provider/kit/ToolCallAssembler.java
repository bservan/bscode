package dev.bscode.provider.kit;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.bscode.api.tool.ToolCall;

/**
 * Collects tool calls whose pieces arrive spread over many streamed events, keyed by whatever the
 * protocol uses (an index, a content block number…), in the order they first appear. Not thread-safe:
 * one per streamed answer.
 */
public final class ToolCallAssembler {

    /** One tool call being assembled. */
    public static final class Part {
        private String id;
        private String name;
        private final StringBuilder arguments = new StringBuilder();

        public Part id(String id) {
            if (id != null && !id.isEmpty()) {
                this.id = id;
            }
            return this;
        }

        public Part name(String name) {
            if (name != null && !name.isEmpty()) {
                this.name = name;
            }
            return this;
        }

        /** Appends a piece of the JSON arguments. */
        public Part arguments(String piece) {
            if (piece != null) {
                arguments.append(piece);
            }
            return this;
        }

        /** Replaces the arguments (protocols that send them whole). */
        public Part setArguments(String json) {
            arguments.setLength(0);
            return arguments(json);
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }
    }

    private final Map<Object, Part> parts = new LinkedHashMap<>();

    /** The call with this key, created on first use. */
    public Part part(Object key) {
        return parts.computeIfAbsent(key, k -> new Part());
    }

    public boolean isEmpty() {
        return parts.isEmpty();
    }

    /**
     * The complete calls. A call without an id gets a generated one ({@code call_<n>_<random>}); empty
     * arguments become {@code {}}; a part that never got a name is dropped.
     */
    public List<ToolCall> calls() {
        List<ToolCall> calls = new ArrayList<>();
        int n = 0;
        for (Part p : parts.values()) {
            if (p.name == null) {
                continue;
            }
            String args = p.arguments.toString().strip();
            calls.add(new ToolCall(p.id != null ? p.id : newId(n), p.name, args.isEmpty() ? "{}" : args));
            n++;
        }
        return calls;
    }

    /** A tool call id for protocols that don't give one. */
    public static String newId(int index) {
        return "call_" + index + "_" + UUID.randomUUID().toString().substring(0, 8);
    }
}
