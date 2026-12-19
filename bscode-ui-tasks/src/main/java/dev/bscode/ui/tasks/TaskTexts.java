package dev.bscode.ui.tasks;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.bscode.i18n.Messages;
import dev.bscode.jira.JiraIssue;
import dev.bscode.net.http.MissingSignInException;
import dev.bscode.jira.StatusCategory;
import dev.bscode.net.http.HttpStatusException;
import dev.bscode.ui.kit.Ui.Tone;

/** Texts and colors the page builds from Jira's data. */
final class TaskTexts {

    private static final Messages MSG = Messages.of(TaskTexts.class);

    private TaskTexts() {
    }

    static Tone tone(StatusCategory category) {
        return switch (category) {
            case IN_PROGRESS -> Tone.ACCENT;
            case DONE -> Tone.SUCCESS;
            case TO_DO, UNKNOWN -> Tone.NEUTRAL;
        };
    }

    /** What went wrong, for the person: a refused sign-in says where to fix it. */
    static String problem(String site, Exception e) {
        if (e instanceof MissingSignInException) {
            return MSG.get("tasks.error.no.signin", site, message(e));
        }
        if (e instanceof HttpStatusException h && h.isAuthentication()) {
            return MSG.get("tasks.error.signin", site, message(e));
        }
        return MSG.get("tasks.error", site, message(e));
    }

    private static String message(Throwable e) {
        String m = e.getMessage();
        return m == null || m.isBlank() ? e.getClass().getSimpleName() : m;
    }

    static String date(Instant when, Locale locale, ZoneId zone) {
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale)
                .withZone(zone).format(when);
    }

    /** "Bug · High · Ann · updated 19 Dec 2026, 10:15": the parts that are known. */
    static String meta(JiraIssue issue, boolean withAssignee, Locale locale, ZoneId zone) {
        List<String> parts = new ArrayList<>();
        if (issue.type() != null) {
            parts.add(issue.type());
        }
        if (issue.priority() != null) {
            parts.add(issue.priority());
        }
        if (withAssignee) {
            parts.add(issue.assignee() == null ? MSG.get("tasks.unassigned") : issue.assignee());
        }
        if (issue.updated() != null) {
            parts.add(MSG.get("tasks.updated", date(issue.updated(), locale, zone)));
        }
        return String.join(" · ", parts);
    }
}
