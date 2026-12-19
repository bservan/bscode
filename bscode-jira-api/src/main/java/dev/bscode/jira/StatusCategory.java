package dev.bscode.jira;

/** Jira's three kinds of status, whatever a site names them. */
public enum StatusCategory {
    TO_DO, IN_PROGRESS, DONE, UNKNOWN;

    /** From Jira's {@code statusCategory.key}: {@code new}, {@code indeterminate}, {@code done}. */
    public static StatusCategory ofKey(String key) {
        if (key == null) {
            return UNKNOWN;
        }
        return switch (key) {
            case "new" -> TO_DO;
            case "indeterminate" -> IN_PROGRESS;
            case "done" -> DONE;
            default -> UNKNOWN;
        };
    }
}
