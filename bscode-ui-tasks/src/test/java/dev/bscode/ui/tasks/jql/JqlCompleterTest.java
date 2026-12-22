package dev.bscode.ui.tasks.jql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.jira.JqlReference;
import dev.bscode.ui.tasks.jql.JqlCompleter.Completion;
import dev.bscode.ui.tasks.jql.JqlCompleter.SuggestionKind;

class JqlCompleterTest {

    private static final String STATUS_TYPE = "com.atlassian.jira.issue.status.Status";
    private static final String USER_TYPE = "com.atlassian.jira.user.ApplicationUser";
    private static final String SPRINT_TYPE = "com.atlassian.greenhopper.service.sprint.Sprint";

    private static final JqlReference REFERENCE = new JqlReference(List.of(
            new JqlReference.Field("status", "Status", true, true, List.of("=", "!=", "in", "not in", "was", "changed"),
                    List.of(STATUS_TYPE)),
            new JqlReference.Field("assignee", "Assignee", true, true, List.of("=", "!=", "in", "is", "is not", "was"),
                    List.of(USER_TYPE)),
            new JqlReference.Field("description", "Description", true, false, List.of("~", "!~", "is", "is not"),
                    List.of("java.lang.String")),
            new JqlReference.Field("sprint", "Sprint", true, true, List.of("=", "in", "not in"), List.of(SPRINT_TYPE)),
            new JqlReference.Field("\"Story Points\"", "Story Points - cf[10016]", true, true, List.of("=", ">"),
                    List.of("java.lang.Number")),
            new JqlReference.Field("updated", "Updated", true, true, List.of("=", ">", ">=", "<"), List.of("java.util.Date"))),
            List.of(new JqlReference.Function("currentUser()", "currentUser()", false, List.of(USER_TYPE)),
                    new JqlReference.Function("openSprints()", "openSprints()", true, List.of(SPRINT_TYPE)),
                    new JqlReference.Function("now()", "now()", false, List.of("java.util.Date"))),
            List.of("and", "or"));

    private final JqlCompleter completer = new JqlCompleter(REFERENCE);

    /** The suggestions with the caret at the end. */
    private List<String> at(String jql) {
        return completer.complete(jql, jql.length()).suggestions().stream().map(JqlCompleter.Suggestion::insert).toList();
    }

    @Test
    void descIsOfferedAfterAnOrderByFieldOnly() {
        assertEquals(List.of("DESC"), at("project = APP ORDER BY created DE"));
        assertEquals(List.of("ASC", "DESC"), at("project = APP ORDER BY created "));
        assertEquals(List.of(), at("project = APP AND summary ~ DE").stream().filter(s -> s.equals("DESC")).toList(),
                "not where a value goes");
        assertFalse(at("DE").contains("DESC"), "not where a field goes");
        assertFalse(at("status = Open DE").contains("DESC"), "not after a whole clause");
    }

    @Test
    void fieldsAtTheStartAndAfterAndOr() {
        assertEquals(List.of("status", "sprint", "\"Story Points\""), at("s"));
        assertEquals(List.of("assignee"), at("status = Open AND a"));
        assertEquals(List.of("assignee"), at("status = Open OR (a"));
        assertEquals(List.of("\"Story Points\""), at("st").subList(1, 2), "by display name too");
        assertTrue(at("").contains("ORDER BY"), "a query may be only an ORDER BY");
        assertFalse(at("status = Open AND ").contains("ORDER BY"));
        assertTrue(at("NOT s").contains("status"), "NOT before a clause");
    }

    @Test
    void aFieldsOwnOperatorsFollowIt() {
        assertEquals(List.of("=", "!=", "IN", "NOT IN", "WAS", "CHANGED"), at("status "));
        assertEquals(List.of("IN", "IS", "IS NOT"), at("assignee i"));
        assertEquals(List.of("~", "!~", "IS", "IS NOT"), at("description "));
        assertEquals(List.of("=", "!=", "~", "!~", ">", ">=", "<", "<=", "IN", "NOT IN", "IS", "IS NOT"), at("unknownField "),
                "a field Jira didn't describe");
        assertEquals(List.of("IN"), at("status not "));
        assertEquals(List.of("NOT", "EMPTY", "NULL"), at("assignee is "));
        assertEquals(List.of("EMPTY", "NULL"), at("assignee is not "));
    }

    @Test
    void valuesComeFromTheServerAndFunctionsOfTheFieldsType() {
        Completion c = completer.complete("status = In", 11);
        assertEquals("status", c.valueField(), "the server is asked for status values");
        assertEquals("In", c.typed());
        assertEquals(List.of("currentUser()"), at("assignee = "));
        assertEquals("assignee", completer.complete("assignee = ", 11).valueField());
        assertEquals(List.of("openSprints()"), at("sprint in "), "IN takes a list function");
        assertNull(completer.complete("sprint in ", 10).valueField(), "a list needs ( first");
        assertEquals("status", completer.complete("status in (Open, ", 16).valueField());
        assertTrue(completer.complete("status in (Open, ", 16).inList());
        assertEquals("status", completer.complete("status = \"In Pro", 16).valueField(), "inside quotes");
        assertEquals("In Pro", completer.complete("status = \"In Pro", 16).typed());
    }

    @Test
    void afterAWholeClauseOnlyKeywords() {
        assertEquals(List.of("AND", "OR", "ORDER BY"), at("status = Open "));
        assertEquals(List.of("AND", "OR", "ORDER BY"), at("assignee = currentUser() "));
        assertEquals(List.of("AND", "OR", "ORDER BY"), at("status in (Open, \"In Progress\") "));
        assertEquals(List.of("AND", "OR"), at("(status = Open "), "no ORDER BY inside parentheses");
        assertEquals(List.of("AND", "OR", "ORDER BY"), at("(status = Open) "));
        assertEquals(List.of("OR", "ORDER BY"), at("status = Open o"));
        assertTrue(at("status was Open ").contains("BEFORE"), "history predicates after WAS");
        assertTrue(at("status changed ").contains("AFTER"));
        assertFalse(at("status = Open ").contains("BEFORE"));
        assertEquals(List.of("AND", "OR", "ORDER BY"), at("assignee is EMPTY "));
    }

    @Test
    void orderByTakesOrderableFieldsAndDirections() {
        assertEquals(List.of("BY"), at("status = Open ORDER "));
        assertEquals(List.of("status", "assignee", "sprint", "\"Story Points\"", "updated"), at("ORDER BY "),
                "not description: it can't be sorted by");
        assertEquals(List.of("updated"), at("status = Open ORDER BY created DESC, u"));
        assertEquals(List.of(), at("ORDER BY created DESC "), "after a direction only a comma");
    }

    @Test
    void takingASuggestionReplacesTheWordAndAddsASpace() {
        String jql = "project = APP ORDER BY created DE";
        Completion c = completer.complete(jql, jql.length());
        JqlCompleter.Applied a = c.apply(jql, c.suggestions().getFirst());
        assertEquals("project = APP ORDER BY created DESC ", a.jql());
        assertEquals(a.jql().length(), a.caret());

        String mid = "stat = Open";
        Completion m = completer.complete(mid, 2);
        assertEquals("status = Open", m.apply(mid, m.suggestions().getFirst()).jql(), "the whole word, the space kept");
        assertEquals(7, m.apply(mid, m.suggestions().getFirst()).caret(), "after the space");

        String fn = "sprint in openSprints()";
        Completion f = completer.complete(fn, fn.length());
        assertTrue(f.spaceBefore());
        assertEquals("sprint in openSprints() AND ", f.apply(fn, f.suggestions().getFirst()).jql());

        String list = "status in (Op";
        Completion l = completer.complete(list, list.length());
        JqlCompleter.Applied v = l.apply(list, new JqlCompleter.Suggestion("Open", "Open", "", SuggestionKind.VALUE));
        assertEquals("status in (Open", v.jql(), "no space before the comma");
    }

    @Test
    void withoutAReferenceStillTheGrammar() {
        JqlCompleter bare = new JqlCompleter(JqlReference.EMPTY);
        String jql = "x = 1 ORDER BY created d";
        assertEquals(List.of("DESC"), bare.complete(jql, jql.length()).suggestions().stream()
                .map(JqlCompleter.Suggestion::insert).toList());
        assertEquals(List.of("AND", "OR", "ORDER BY"), bare.complete("x = 1 ", 6).suggestions().stream()
                .map(JqlCompleter.Suggestion::insert).toList());
    }

    @Test
    void lexerKeepsQuotesBracketsAndOperators() {
        List<JqlLexer.Token> t = JqlLexer.tokens("cf[10016] >= 3 AND summary ~ \"a \\\" b\" OR x!=y");
        assertEquals(List.of("cf[10016]", ">=", "3", "AND", "summary", "~", "\"a \\\" b\"", "OR", "x", "!=", "y"),
                t.stream().map(JqlLexer.Token::text).toList());
        assertFalse(t.get(6).unterminated());
        assertEquals("a \\\" b", t.get(6).unquoted());
        JqlLexer.Token open = JqlLexer.tokens("summary ~ \"half").getLast();
        assertTrue(open.unterminated());
        assertEquals("half", open.unquoted());
        assertTrue(JqlLexer.tokens("\"ends with \\\"").getLast().unterminated(), "an escaped quote doesn't close it");
    }

    @Test
    void aProjectIsAddedInFrontAndTheSortingStaysLast() {
        assertEquals("project = \"APP\" AND (status = Open OR assignee = currentUser()) ORDER BY updated DESC",
                JqlQueries.inProject("status = Open OR assignee = currentUser() ORDER BY updated DESC", "APP"));
        assertEquals("project = \"APP\" ORDER BY created", JqlQueries.inProject("ORDER BY created", "APP"));
        assertEquals("project = \"APP\"", JqlQueries.inProject("  ", "APP"));
        assertEquals("status = Open", JqlQueries.inProject("status = Open", null));
        assertEquals(new JqlQueries.Parts("summary ~ \"order by\"", "order by rank"),
                JqlQueries.split("summary ~ \"order by\" order by rank"), "not inside quotes");
        assertEquals(new JqlQueries.Parts("(a = 1)", ""), JqlQueries.split("(a = 1)"));
    }
}
