package dev.bscode.ui.repository;

import java.util.ArrayList;
import java.util.List;

import dev.bscode.forge.ChangeRequestDetails;
import dev.bscode.forge.ChangedFile;
import dev.bscode.git.RepositoryRef;

/** What the agent is asked when it reviews a pull request. Sent to the model, so not translated. */
final class ReviewPrompt {

    /** The model sees at most this much of the diff; the files left out are named. */
    static final int MAX_DIFF_CHARS = 120_000;

    static final String INSTRUCTIONS = """
            You are reviewing a pull request for the user, who will read your review, edit it and decide \
            whether to post it. Write it to the pull request's author.
            Look for real problems: bugs, wrong edge cases, security issues, broken error handling, races, \
            missing tests for risky changes, and code that does not do what the description says. Use the \
            read-only tools to look at the code around a change when that decides whether it is a problem. The \
            project folder is the user's local checkout and may be on another branch: the diff is what the pull \
            request changes.
            Answer in Markdown: one or two sentences on what the change does and whether it is ready, then the \
            findings, most important first, each with the file and line, what is wrong, why it matters and a \
            fix. Skip style nitpicks and praise. If you find nothing that needs changing, say so in one line.
            In the diff, each line starts with its number in the old and in the new version of the file, then             its +, - or space. A finding about one line can also be posted on that line: after the review, add             the heading `## Line comments` and, for each such comment, a heading `### path/to/file:LINE` (LINE             is the line's number in the new version; for a removed line write - and its old number, e.g.             `### src/A.java:-12`) followed by the comment. Only lines shown in the diff can get one. A finding             given as a line comment needs no more than a mention in the review above. To propose the new text of
            one added or unchanged line, end its comment with a block opened by ```suggestion that holds the
            whole new line, then ``` (the author can apply it with one click).""";

    private ReviewPrompt() {
    }

    static String build(RepositoryRef repo, ChangeRequestDetails pr, List<ChangedFile> files, int maxChars) {
        var r = pr.request();
        StringBuilder sb = new StringBuilder();
        sb.append("Review pull request #").append(r.number()).append(" in ").append(repo.path()).append(" on ")
                .append(repo.host()).append(": \"").append(r.title()).append("\"");
        if (r.sourceBranch() != null && r.targetBranch() != null) {
            sb.append(" (").append(r.sourceBranch()).append(" into ").append(r.targetBranch()).append(")");
        }
        sb.append(".\n\n");
        if (!pr.description().isBlank()) {
            sb.append("Its description:\n\n").append(pr.description().strip()).append("\n\n");
        }
        StringBuilder diff = new StringBuilder();
        List<String> left = new ArrayList<>();
        List<String> noDiff = new ArrayList<>();
        for (ChangedFile f : files) {
            if (f.patch().isBlank()) {
                noDiff.add(f.path() + (f.binary() ? " (binary)" : " (too large to show)"));
                continue;
            }
            String one = LineComments.numbered(f);
            if (diff.length() + one.length() > maxChars) {
                left.add(f.path());
            } else {
                diff.append(one);
            }
        }
        sb.append("The diff (").append(files.size()).append(files.size() == 1 ? " file" : " files")
                .append("), each line with its old and new number:\n\n");
        sb.append("```diff\n").append(diff).append("```\n");
        if (!left.isEmpty()) {
            sb.append("\nThe diff was too long to send whole. Changed but not shown above (read them with the tools "
                    + "if they matter): ").append(String.join(", ", left)).append(".\n");
        }
        if (!noDiff.isEmpty()) {
            sb.append("\nChanged without a diff: ").append(String.join(", ", noDiff)).append(".\n");
        }
        return sb.toString();
    }
}
