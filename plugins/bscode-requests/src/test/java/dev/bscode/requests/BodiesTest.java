package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

class BodiesTest {

    @Test
    void decodesInTheCharsetTheServerNamed() {
        byte[] latin = "café".getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("café", Bodies.show(latin, "text/plain; charset=\"ISO-8859-1\"", false));
        assertEquals(StandardCharsets.UTF_8, Bodies.charset("text/plain; charset=no-such-thing"));
        assertEquals(StandardCharsets.UTF_8, Bodies.charset(null));
    }

    @Test
    void formatsJsonOnlyWhenAsked() {
        byte[] json = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);
        assertEquals("{\n  \"a\": 1\n}", Bodies.show(json, "application/json", true));
        assertEquals("{\"a\":1}", Bodies.show(json, "application/json", false));
    }

    @Test
    void showsBinaryAsHex() {
        byte[] data = {0x48, 0x69, 0x00, (byte) 0xff};
        assertTrue(Bodies.isBinary(data, null));
        assertTrue(Bodies.isBinary("x".getBytes(), "image/png"));
        assertFalse(Bodies.isBinary("x".getBytes(), "application/problem+json"));
        assertEquals("00000000  48 69 00 ff" + " ".repeat(38) + " Hi..\n", Bodies.show(data, null, true));
    }

    @Test
    void sizesReadLikeSizes() {
        assertEquals("512 B", Bodies.size(512));
        assertEquals("1.5 KB", Bodies.size(1536));
        assertEquals("2 MB", Bodies.size(2L * 1024 * 1024));
    }
}
