package dev.bscode.ui.chat;

import java.util.List;

import dev.bscode.diff.FileDiff;
import dev.bscode.diff.UnifiedDiff;

/** Diffs in tool output: shown as diffs, and counted as the run's changes when a tool reports one. */
final class ToolDiffs {

    private ToolDiffs() {
    }

    /** The file diffs in a tool's output (unified format), e.g. what edit_file returns or git diff prints. */
    static List<FileDiff> in(String text) {
        if (text == null || !text.contains("\n+++ ")) {
            return List.of();
        }
        try {
            return UnifiedDiff.parse(text).stream().filter(d -> !d.hunks().isEmpty() && d.path() != null).toList();
        } catch (RuntimeException e) {
            return List.of(); // not a diff after all
        }
    }

    /**
     * The changes a tool reports having made: output that is one summary line and then the unified diff
     * of what it changed (as the project's file tools write it). A diff a command merely printed
     * ({@code git diff}) is not a change.
     */
    static List<FileDiff> changes(String text) {
        if (text == null) {
            return List.of();
        }
        int firstBreak = text.indexOf('\n');
        if (firstBreak < 0 || !text.startsWith("--- ", firstBreak + 1)) {
            return List.of();
        }
        return in(text);
    }
}
