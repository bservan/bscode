package dev.bscode.tools.workspace;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.fasterxml.jackson.databind.JsonNode;

import dev.bscode.diff.Diff;
import dev.bscode.diff.FileDiff;
import dev.bscode.diff.UnifiedDiff;

/** Reading, listing, searching and changing files in the workspace. Texts here go to the model. */
final class FileTools {

    static final int READ_LINES = 2000;
    static final int LINE_CHARS = 2000;
    static final int LIST_MAX = 1000;
    static final int SEARCH_MAX = 200;
    static final int RESULT_DIFF_LINES = 80;

    private FileTools() {
    }

    static String read(Workspace ws, JsonNode args) throws ToolFailure, IOException {
        String given = required(args, "path");
        Path file = ws.resolve(given);
        if (Files.isDirectory(file)) {
            throw new ToolFailure("This is a folder; use list_files: " + given);
        }
        if (!Files.isRegularFile(file)) {
            throw new ToolFailure("No such file: " + given);
        }
        if (TextFiles.looksBinary(file)) {
            throw new ToolFailure("Not a text file (binary content): " + given);
        }
        int offset = Math.max(1, args.path("offset").asInt(1));
        int limit = args.path("limit").asInt(READ_LINES);
        limit = limit <= 0 ? READ_LINES : Math.min(limit, READ_LINES);
        StringBuilder sb = new StringBuilder();
        int lineNo = 0;
        int shown = 0;
        try (BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                lineNo++;
                if (lineNo < offset || shown >= limit) {
                    continue;
                }
                if (line.length() > LINE_CHARS) {
                    line = line.substring(0, LINE_CHARS) + " [line cut at " + LINE_CHARS + " characters]";
                }
                sb.append(String.format("%6d\t", lineNo)).append(line).append('\n');
                shown++;
            }
        } catch (java.nio.charset.MalformedInputException e) {
            throw new ToolFailure("Not a UTF-8 text file: " + given);
        }
        if (lineNo == 0) {
            return "(the file is empty)";
        }
        if (shown == 0) {
            return "(the file has only " + lineNo + " lines)";
        }
        int last = offset + shown - 1;
        if (offset > 1 || last < lineNo) {
            sb.append("[lines ").append(offset).append('-').append(last).append(" of ").append(lineNo)
                    .append("; use offset and limit for more]\n");
        }
        return sb.toString();
    }

    static String list(Workspace ws, JsonNode args) throws ToolFailure, IOException {
        String given = args.path("path").asText(".");
        Path dir = ws.resolve(given);
        if (!Files.isDirectory(dir)) {
            throw new ToolFailure("Not a folder: " + given);
        }
        Glob matcher = Glob.of(args.path("pattern").asText(""));
        List<Path> files = FileList.files(ws, dir, LIST_MAX * 20);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        int more = 0;
        for (Path f : files) {
            if (matcher != null && !matcher.matches(dir.relativize(f))) {
                continue;
            }
            if (count < LIST_MAX) {
                sb.append(ws.relative(f)).append('\n');
                count++;
            } else {
                more++;
            }
        }
        if (count == 0) {
            return "(no files)";
        }
        if (more > 0 || files.size() > LIST_MAX * 20) {
            sb.append("[").append(more > 0 ? "and " + more + " more" : "more").append(" files; narrow it with path or pattern]\n");
        }
        return sb.toString();
    }

    static String search(Workspace ws, JsonNode args) throws ToolFailure, IOException {
        String regex = required(args, "pattern");
        Pattern pattern;
        try {
            pattern = Pattern.compile(regex, args.path("ignore_case").asBoolean(false)
                    ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0);
        } catch (PatternSyntaxException e) {
            throw new ToolFailure("Not a valid regular expression: " + e.getDescription());
        }
        String given = args.path("path").asText(".");
        Path where = ws.resolve(given);
        List<Path> files;
        if (Files.isRegularFile(where)) {
            files = List.of(where);
        } else if (Files.isDirectory(where)) {
            Glob matcher = Glob.of(args.path("glob").asText(""));
            files = FileList.files(ws, where, 200_000).stream()
                    .filter(f -> matcher == null || matcher.matches(where.relativize(f)))
                    .toList();
        } else {
            throw new ToolFailure("No such file or folder: " + given);
        }
        StringBuilder sb = new StringBuilder();
        int matches = 0;
        for (Path f : files) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            if (Files.size(f) > TextFiles.MAX_BYTES || TextFiles.looksBinary(f)) {
                continue;
            }
            int lineNo = 0;
            try (BufferedReader in = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                for (String line = in.readLine(); line != null; line = in.readLine()) {
                    lineNo++;
                    Matcher m = pattern.matcher(line);
                    if (!m.find()) {
                        continue;
                    }
                    if (++matches > SEARCH_MAX) {
                        sb.append("[more than ").append(SEARCH_MAX)
                                .append(" matches; narrow it with path, glob or a more exact pattern]\n");
                        return sb.toString();
                    }
                    String text = line.length() > 300 ? line.substring(0, 300) + " [...]" : line;
                    sb.append(ws.relative(f)).append(':').append(lineNo).append(": ").append(text.strip()).append('\n');
                }
            } catch (java.nio.charset.MalformedInputException e) {
                // not UTF-8 text: skip
            }
        }
        return matches == 0 ? "(no matches)" : sb.toString();
    }

    /** What an edit or write would make of a file. */
    record Change(Path file, String shown, String before, String after) {
        FileDiff diff() {
            return Diff.files(shown, before, shown, after);
        }
    }

    static Change planEdit(Workspace ws, JsonNode args) throws ToolFailure, IOException {
        String given = required(args, "path");
        Path file = ws.resolveForWriting(given);
        String shown = ws.relative(file);
        String oldString = args.path("old_string").asText("");
        String newString = args.path("new_string").asText("");
        if (oldString.isEmpty()) {
            if (Files.exists(file)) {
                throw new ToolFailure("old_string is empty but the file exists; give the text to replace, "
                        + "or use write_file to replace the whole file: " + shown);
            }
            return new Change(file, shown, null, newString); // a new file
        }
        String before = TextFiles.read(file, shown);
        if (before.contains("\r\n") && !oldString.contains("\r")) { // the file uses Windows line breaks
            oldString = oldString.replace("\n", "\r\n");
            newString = newString.replace("\n", "\r\n");
        }
        if (oldString.equals(newString)) {
            throw new ToolFailure("old_string and new_string are the same; nothing would change.");
        }
        int count = count(before, oldString);
        if (count == 0) {
            throw new ToolFailure("old_string was not found in " + shown
                    + ". It must match the file exactly, including spaces and indentation; read the file again.");
        }
        boolean all = args.path("replace_all").asBoolean(false);
        if (count > 1 && !all) {
            throw new ToolFailure("old_string occurs " + count + " times in " + shown
                    + "; add surrounding lines to make it unique, or set replace_all to change every one.");
        }
        String after = all ? before.replace(oldString, newString) : replaceOnce(before, oldString, newString);
        return new Change(file, shown, before, after);
    }

    static Change planWrite(Workspace ws, JsonNode args) throws ToolFailure, IOException {
        String given = required(args, "path");
        if (!args.has("content") || !args.get("content").isTextual()) {
            throw new ToolFailure("content is missing.");
        }
        Path file = ws.resolveForWriting(given);
        String shown = ws.relative(file);
        String before = Files.exists(file) ? TextFiles.read(file, shown) : null;
        return new Change(file, shown, before, args.get("content").asText());
    }

    /** Applies a change and reports it to the model, with the diff (shortened). */
    static String apply(Change change) throws IOException {
        Path parent = change.file().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(change.file(), change.after(), StandardCharsets.UTF_8);
        FileDiff diff = change.diff();
        String verb = change.before() == null ? "Created " : "Changed ";
        StringBuilder sb = new StringBuilder(verb).append(change.shown()).append(" (+").append(diff.added())
                .append(" -").append(diff.removed()).append(" lines).\n");
        List<String> lines = UnifiedDiff.format(diff).lines().toList(); // with ---/+++: the chat shows it as a diff
        lines.stream().limit(RESULT_DIFF_LINES).forEach(l -> sb.append(l).append('\n'));
        if (lines.size() > RESULT_DIFF_LINES) {
            sb.append("[diff cut; read the file to see the rest]\n");
        }
        return sb.toString();
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length())) {
            count++;
        }
        return count;
    }

    private static String replaceOnce(String text, String part, String replacement) {
        int i = text.indexOf(part);
        return text.substring(0, i) + replacement + text.substring(i + part.length());
    }

    static String required(JsonNode args, String name) throws ToolFailure {
        JsonNode v = args.get(name);
        if (v == null || !v.isTextual() || v.asText().isBlank()) {
            throw new ToolFailure(name + " is missing.");
        }
        return v.asText();
    }
}
