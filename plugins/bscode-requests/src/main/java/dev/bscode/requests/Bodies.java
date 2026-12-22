package dev.bscode.requests;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Locale;

import dev.bscode.i18n.Messages;

/** How an answer's bytes are shown: text in its charset, or a hex dump. */
public final class Bodies {
    private static final Messages MSG = Messages.of(Bodies.class);

    /** Text longer than this is cut on screen (the Save button keeps everything). */
    public static final int SHOWN = 2 * 1024 * 1024;

    private Bodies() {
    }

    /** The charset a Content-Type names, else UTF-8. */
    public static Charset charset(String contentType) {
        if (contentType != null) {
            for (String part : contentType.split(";")) {
                String p = part.strip();
                if (p.toLowerCase(Locale.ROOT).startsWith("charset=")) {
                    String name = p.substring(8).strip().replace("\"", "");
                    try {
                        return Charset.forName(name);
                    } catch (RuntimeException e) {
                        return StandardCharsets.UTF_8;
                    }
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    /** Pictures, archives and anything with NUL bytes near the start. */
    public static boolean isBinary(byte[] body, String contentType) {
        if (contentType != null) {
            String type = contentType.toLowerCase(Locale.ROOT);
            if (type.startsWith("text/") || type.contains("json") || type.contains("xml") || type.contains("javascript")
                    || type.contains("x-www-form-urlencoded") || type.contains("event-stream")) {
                return false;
            }
            if (type.startsWith("image/") || type.startsWith("audio/") || type.startsWith("video/")
                    || type.contains("octet-stream") || type.contains("zip") || type.contains("pdf")) {
                return true;
            }
        }
        for (int i = 0; i < Math.min(body.length, 8192); i++) {
            if (body[i] == 0) return true;
        }
        return false;
    }

    /** What the body view shows. */
    public static String show(byte[] body, String contentType, boolean pretty) {
        if (body.length == 0) return "";
        if (isBinary(body, contentType)) {
            int shown = Math.min(body.length, 4096);
            String dump = hex(body, shown);
            return shown < body.length ? dump + "\n" + MSG.get("requests.body.more", body.length - shown) : dump;
        }
        String text = new String(body, 0, Math.min(body.length, SHOWN), charset(contentType));
        if (pretty) {
            String formatted = Json.pretty(text);
            if (formatted != null) text = formatted;
        }
        return body.length > SHOWN ? text + "\n" + MSG.get("requests.body.more", body.length - SHOWN) : text;
    }

    /** Offset, 16 bytes in hex, and the printable ones as text. */
    static String hex(byte[] body, int length) {
        StringBuilder out = new StringBuilder();
        HexFormat hex = HexFormat.of();
        for (int row = 0; row < length; row += 16) {
            out.append(String.format(Locale.ROOT, "%08x  ", row));
            StringBuilder text = new StringBuilder();
            for (int i = row; i < row + 16; i++) {
                if (i < length) {
                    out.append(hex.toHexDigits(body[i])).append(' ');
                    char c = (char) (body[i] & 0xff);
                    text.append(c >= 0x20 && c < 0x7f ? c : '.');
                } else {
                    out.append("   ");
                }
                if (i == row + 7) out.append(' ');
            }
            out.append(' ').append(text).append('\n');
        }
        return out.toString();
    }

    /** A size people read: bytes, KB or MB. */
    public static String size(long bytes) {
        if (bytes < 1024) return MSG.get("requests.size.b", bytes);
        if (bytes < 1024 * 1024) return MSG.get("requests.size.kb", bytes / 1024.0);
        return MSG.get("requests.size.mb", bytes / (1024.0 * 1024.0));
    }
}
