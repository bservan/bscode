package dev.bscode.ui.files;

import dev.bscode.i18n.Messages;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class ProjectFiles {
    private static final Messages MSG = Messages.of(ProjectFiles.class);
    private static final int LIMIT = 4 * 1024 * 1024;
    final Path root;
    /** The folder as it was given: it can differ from {@link #root} (a link above it, a Windows short name). */
    private final Path given;

    ProjectFiles(Path folder) throws IOException {
        root = folder.toRealPath();
        given = folder.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new NotDirectoryException(folder.toString());
    }

    record Entry(Path path, boolean directory) {}
    record Document(Path path, byte[] original, String text, String eol, boolean bom) {}

    /**
     * The path inside the project, under {@link #root}: refused when it leads outside, through a link or into .git.
     * It may start with the project folder in either form, the real one or the one it was opened with.
     */
    private Path checked(Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        Path relative = normalized.startsWith(root) ? root.relativize(normalized)
                : normalized.startsWith(given) ? given.relativize(normalized) : null;
        if (relative == null) throw new IOException(MSG.get("files.path"));
        Path inside = root.resolve(relative).normalize();
        if (!inside.equals(inside.toRealPath())) throw new IOException(MSG.get("files.path"));
        for (Path part : relative) {
            if (part.toString().equalsIgnoreCase(".git")) throw new IOException(MSG.get("files.path"));
        }
        return inside;
    }

    List<Entry> list(Path directory) throws IOException {
        try (var stream = Files.list(checked(directory))) {
            return stream.filter(p -> !Files.isSymbolicLink(p) && !p.getFileName().toString().equalsIgnoreCase(".git"))
                    .map(p -> new Entry(p, Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)))
                    .filter(e -> e.directory() || Files.isRegularFile(e.path(), LinkOption.NOFOLLOW_LINKS))
                    .sorted(Comparator.comparing(Entry::directory).reversed()
                            .thenComparing(e -> e.path().getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }
    }

    Path create(Path directory, String name, boolean folder) throws IOException {
        Path leaf = Path.of(name);
        if (name.isBlank() || leaf.isAbsolute() || leaf.getNameCount() != 1 || name.equals(".")
                || name.equals("..") || name.equalsIgnoreCase(".git") || !leaf.toString().equals(name))
            throw new IOException(MSG.get("files.path"));
        Path target = checked(directory).resolve(leaf);
        return folder ? Files.createDirectory(target) : Files.createFile(target);
    }

    private byte[] bytes(Path path) throws IOException {
        if (!Files.isRegularFile(checked(path), LinkOption.NOFOLLOW_LINKS)) throw new IOException(MSG.get("files.text"));
        try (var in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = in.readNBytes(LIMIT + 1);
            if (bytes.length > LIMIT) throw new IOException(MSG.get("files.size"));
            return bytes;
        }
    }

    Document read(Path path) throws IOException {
        byte[] original = bytes(path);
        String raw;
        try {
            raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(original)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new IOException(MSG.get("files.text"), e);
        }
        // TextArea filters control characters. Refuse documents it cannot round-trip.
        if (raw.chars().anyMatch(c -> c < 32 && c != '\n' && c != '\r' && c != '\t' || c == 127))
            throw new IOException(MSG.get("files.text"));
        String rest = raw.replace("\r\n", "");
        boolean crlf = rest.length() != raw.length();
        boolean cr = rest.contains("\r");
        boolean lf = rest.contains("\n");
        if ((crlf && (cr || lf)) || (cr && lf)) throw new IOException(MSG.get("files.mixed"));
        boolean bom = raw.startsWith("\uFEFF");
        String eol = crlf ? "\r\n" : cr ? "\r" : "\n";
        String text = raw.substring(bom ? 1 : 0).replace(eol, "\n");
        return new Document(path, original, text, eol, bom);
    }

    Document save(Document doc, String text) throws IOException {
        byte[] next = ((doc.bom() ? "\uFEFF" : "") + text.replace("\n", doc.eol())).getBytes(StandardCharsets.UTF_8);
        if (next.length > LIMIT) throw new IOException(MSG.get("files.size"));
        Path path = checked(doc.path());
        Path tmp = Files.createTempFile(path.getParent(), ".bscode-edit-", ".tmp");
        try {
            Files.write(tmp, next);
            var permissions = Files.getFileAttributeView(path, PosixFileAttributeView.class);
            if (permissions != null) Files.setPosixFilePermissions(tmp, permissions.readAttributes().permissions());
            if (!Files.isWritable(path) || !Arrays.equals(bytes(path), doc.original()))
                throw new IOException(MSG.get("files.conflict", path.getFileName()));
            Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return new Document(path, next, text, doc.eol(), doc.bom());
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
