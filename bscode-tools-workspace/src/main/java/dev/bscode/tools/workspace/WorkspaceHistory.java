package dev.bscode.tools.workspace;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import dev.bscode.api.tool.RunEdits;

/** Bounded in-memory snapshots, shared by all workspace calls; discarded on plugin shutdown. */
@Component(service = {RunEdits.class, WorkspaceHistory.class})
public class WorkspaceHistory implements RunEdits {
    private static final dev.bscode.i18n.Messages MSG = dev.bscode.i18n.Messages.of(WorkspaceHistory.class);
    private static final int MAX_RUNS = 20;
    private static final long MAX_CHARS = 16 * 1024 * 1024;
    private record Entry(Path root, Path file, String shown, String before, String after) { }
    private final java.util.Set<String> invalid = new java.util.HashSet<>();
    /** A run's file edits, and the folders it created (deepest last), removed again by undo when empty. */
    private record Run(Map<Path, Entry> edits, java.util.LinkedHashSet<Path> folders) {
        Run() { this(new LinkedHashMap<>(), new java.util.LinkedHashSet<>()); }
    }
    private final Map<String, Run> runs = new LinkedHashMap<>();

    synchronized String apply(String runId, Workspace ws, FileTools.Change change) throws IOException, ToolFailure {
        // Recheck the path and content immediately before writing, not just when showing a preview.
        Path file = ws.resolveForWriting(change.shown());
        if (!Objects.equals(content(file), change.before())) {
            throw new ToolFailure("The file changed before the edit could be applied: " + change.shown());
        }
        List<Path> missing = missingFolders(ws.root(), file);
        String result = FileTools.apply(change);
        if (runId != null && !runId.isBlank() && !invalid.contains(runId)) {
            Run run = runs.computeIfAbsent(runId, k -> new Run());
            Map<Path, Entry> edits = run.edits();
            run.folders().addAll(missing);
            Entry previous = edits.get(file);
            // Do not silently include intervening user/command changes in an undo snapshot.
            if (previous != null && !Objects.equals(previous.after(), change.before())) {
                edits.remove(file);
                invalid.add(runId);
                runs.remove(runId); // this run's baseline is no longer safe to restore
            } else {
                edits.put(file, new Entry(ws.root(), file, change.shown(),
                        previous == null ? change.before() : previous.before(), change.after()));
            }
            trim();
        }
        return result;
    }

    /** The folders between the project folder and {@code file} that don't exist yet, outermost first. */
    private static List<Path> missingFolders(Path root, Path file) {
        List<Path> missing = new ArrayList<>();
        for (Path dir = file.getParent(); dir != null && dir.startsWith(root) && !dir.equals(root);
                dir = dir.getParent()) {
            if (Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) break;
            missing.add(0, dir);
        }
        return missing;
    }

    private void trim() {
        while (runs.size() > MAX_RUNS || size() > MAX_CHARS) {
            runs.remove(runs.keySet().iterator().next());
        }
    }

    private long size() {
        return runs.values().stream().flatMap(r -> r.edits().values().stream())
                .mapToLong(e -> (e.before() == null ? 0L : e.before().length()) + e.after().length()).sum();
    }

    @Override
    public synchronized boolean available(String runId) {
        Run run = runs.get(runId);
        return run != null && !run.edits().isEmpty();
    }

    @Override
    public synchronized List<String> undo(String runId) throws IOException {
        Run run = runs.get(runId);
        if (run == null) {
            throw new IOException(MSG.get("undo.expired"));
        }
        Map<Path, Entry> edits = run.edits();
        List<String> conflicts = new ArrayList<>();
        for (Entry e : edits.values()) {
            if (!matches(e)) {
                conflicts.add(e.shown());
            }
        }
        if (!conflicts.isEmpty()) {
            return List.copyOf(conflicts);
        }
        var iterator = edits.values().iterator();
        while (iterator.hasNext()) {
            Entry e = iterator.next();
            // Recheck even after the preflight: outside programs do not share this lock.
            if (!matches(e)) {
                return List.of(e.shown());
            }
            if (e.before() == null) {
                Files.delete(e.file());
            } else {
                Files.writeString(e.file(), e.before(), StandardCharsets.UTF_8);
            }
            iterator.remove();
        }
        removeEmptyFolders(run);
        runs.remove(runId);
        return List.of();
    }

    /** Deletes the folders the run created, deepest first, as long as nothing else was put in them. */
    private static void removeEmptyFolders(Run run) {
        List<Path> folders = new ArrayList<>(run.folders());
        java.util.Collections.reverse(folders);
        for (Path dir : folders) {
            try {
                // A real folder only (never a link put in its place); delete refuses one that isn't empty.
                if (Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)
                        && dir.toRealPath().equals(dir.toAbsolutePath().normalize())) {
                    Files.delete(dir);
                }
            } catch (IOException notEmptyOrGone) {
                // Keep it: someone put something there, or it is already gone.
            }
        }
    }

    private static boolean matches(Entry e) throws IOException {
        try {
            Workspace ws = new Workspace(e.root());
            Path p = ws.resolveForWriting(e.shown());
            // Refuse symlink aliases, including replaced parent directories.
            if (!p.toRealPath().equals(p.toAbsolutePath().normalize())) {
                return false;
            }
            return Objects.equals(content(p), e.after());
        } catch (ToolFailure | java.nio.file.NoSuchFileException ex) {
            return false;
        }
    }

    private static String content(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (Files.size(file) > MAX_CHARS * 4) throw new IOException(MSG.get("undo.large"));
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    @Deactivate
    synchronized void close() {
        runs.clear();
        invalid.clear();
    }
}
