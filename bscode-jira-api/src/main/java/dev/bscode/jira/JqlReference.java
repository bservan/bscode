package dev.bscode.jira;

import java.util.List;
import java.util.Objects;

/**
 * What a site's JQL knows: its fields (with their operators), functions and reserved words, as Jira's
 * own query editor gets them.
 */
public record JqlReference(List<Field> fields, List<Function> functions, List<String> reservedWords) {

    public JqlReference {
        fields = List.copyOf(fields);
        functions = List.copyOf(functions);
        reservedWords = List.copyOf(reservedWords);
    }

    /** Nothing known: completion offers only JQL's keywords. */
    public static final JqlReference EMPTY = new JqlReference(List.of(), List.of(), List.of());

    /**
     * A field that can be searched or sorted by.
     *
     * @param name        what a query writes, e.g. {@code status}, {@code "Story Points"} or {@code cf[10016]}
     * @param displayName shown to people
     * @param operators   e.g. {@code =}, {@code !=}, {@code in}, {@code is not}
     * @param types       the Java types of its values, e.g. {@code com.atlassian.jira.issue.status.Status}
     */
    public record Field(String name, String displayName, boolean searchable, boolean orderable, List<String> operators,
            List<String> types) {

        public Field {
            Objects.requireNonNull(name, "name");
            displayName = displayName == null || displayName.isBlank() ? name : displayName;
            operators = List.copyOf(operators);
            types = List.copyOf(types);
        }
    }

    /**
     * A function, e.g. {@code currentUser()} or {@code openSprints()}.
     *
     * @param list whether it returns several values (for {@code in})
     */
    public record Function(String name, String displayName, boolean list, List<String> types) {

        public Function {
            Objects.requireNonNull(name, "name");
            displayName = displayName == null || displayName.isBlank() ? name : displayName;
            types = List.copyOf(types);
        }
    }
}
