package dev.bscode.tools.workspace;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Reading files as UTF-8 text, refusing binary files and ones too large to handle. */
final class TextFiles {

    /** Files larger than this are not read whole (edit, write preview). */
    static final long MAX_BYTES = 4L * 1024 * 1024;

    private TextFiles() {
    }

    /** The file's text, or a failure that says why it isn't text. */
    static String read(Path file, String shown) throws ToolFailure, IOException {
        if (!Files.isRegularFile(file)) {
            throw new ToolFailure(Files.exists(file) ? "Not a file: " + shown : "No such file: " + shown);
        }
        if (Files.size(file) > MAX_BYTES) {
            throw new ToolFailure("The file is too large (" + Files.size(file) / 1024 + " KB): " + shown
                    + ". Read parts of it with offset and limit.");
        }
        byte[] bytes = Files.readAllBytes(file);
        return decode(bytes, shown);
    }

    static String decode(byte[] bytes, String shown) throws ToolFailure {
        if (looksBinary(bytes)) {
            throw new ToolFailure("Not a text file (binary content): " + shown);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new ToolFailure("Not a UTF-8 text file: " + shown);
        }
    }

    /** A NUL byte in the first 8 KB: what git takes as binary too. */
    static boolean looksBinary(byte[] bytes) {
        for (int i = 0; i < Math.min(bytes.length, 8192); i++) {
            if (bytes[i] == 0) {
                return true;
            }
        }
        return false;
    }

    static boolean looksBinary(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return looksBinary(in.readNBytes(8192));
        } catch (IOException e) {
            return true;
        }
    }
}
