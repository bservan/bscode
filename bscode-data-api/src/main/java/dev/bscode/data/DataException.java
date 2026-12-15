package dev.bscode.data;

/** A database failed: it cannot be reached, a statement failed, or a constraint was violated. */
public class DataException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DataException(String message) {
        super(message);
    }

    public DataException(String message, Throwable cause) {
        super(message, cause);
    }
}
