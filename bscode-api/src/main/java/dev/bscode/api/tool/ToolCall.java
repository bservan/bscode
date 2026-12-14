package dev.bscode.api.tool;

/**
 * A call the model asked for.
 *
 * @param arguments the arguments as a JSON string
 */
public record ToolCall(String id, String name, String arguments) {

    public ToolCall {
        arguments = arguments == null || arguments.isBlank() ? "{}" : arguments;
    }
}
