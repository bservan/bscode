package dev.bscode.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

class BrowserTest {

    @Test
    void onlyWebAndMailLinksAreOpened() {
        assertTrue(Browser.canOpen(URI.create("https://example.com/a?b=1&c=2")));
        assertTrue(Browser.canOpen(URI.create("HTTP://example.com")));
        assertTrue(Browser.canOpen(URI.create("mailto:someone@example.com")));
        for (String link : List.of("file:///etc/passwd", "javascript:alert(1)", "ftp://example.com",
                "ssh://host", "http:relative", "/local/path", "C:/Windows/system32/calc.exe", "x-scheme:run")) {
            assertFalse(Browser.canOpen(URI.create(link)), link);
            assertThrows(IllegalArgumentException.class, () -> Browser.command(URI.create(link), "Linux"), link);
        }
    }

    @Test
    void eachSystemUsesItsOwnOpenerAndTheLinkStaysOneArgument() {
        URI link = URI.create("https://example.com/a?b=1&c=%5E2");
        assertEquals(List.of("xdg-open", "https://example.com/a?b=1&c=%5E2"), Browser.command(link, "Linux"));
        assertEquals(List.of("open", "https://example.com/a?b=1&c=%5E2"), Browser.command(link, "Mac OS X"));
        assertEquals(List.of("rundll32", "url.dll,FileProtocolHandler", "https://example.com/a?b=1&c=%5E2"),
                Browser.command(link, "Windows 11"));
        assertEquals(List.of("xdg-open", "https://xn--bcher-kva.example/"),
                Browser.command(URI.create("https://xn--bcher-kva.example/"), "FreeBSD"));
    }
}
