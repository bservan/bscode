package dev.bscode.tools.workspace;

/** A call that can't be done as asked; its message goes back to the model. */
final class ToolFailure extends Exception {

    private static final long serialVersionUID = 1L;

    ToolFailure(String message) {
        super(message);
    }
}
