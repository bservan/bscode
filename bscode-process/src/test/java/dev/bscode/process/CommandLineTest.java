package dev.bscode.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class CommandLineTest {

    @Test
    void splitsAtSpacesAndKeepsQuotedWordsTogether() {
        assertEquals(List.of("npx", "-y", "@modelcontextprotocol/server-everything"),
                CommandLine.split("  npx -y   @modelcontextprotocol/server-everything "));
        assertEquals(List.of("docker", "run", "-e", "A=b c", "img"), CommandLine.split("docker run -e \"A=b c\" img"));
        assertEquals(List.of("say", "it's"), CommandLine.split("say \"it's\""));
        assertEquals(List.of("a b", ""), CommandLine.split("'a b' ''"));
        assertEquals(List.of("one two"), CommandLine.split("one\\ two"));
    }

    @Test
    void keepsWindowsPathBackslashes() {
        assertEquals(List.of("C:\\tools\\server.exe", "--port", "1"), CommandLine.split("C:\\tools\\server.exe --port 1"));
        assertEquals(List.of("C:\\Program Files\\x.exe"), CommandLine.split("\"C:\\Program Files\\x.exe\""));
    }

    @Test
    void unclosedQuoteIsAnError() {
        assertThrows(IllegalArgumentException.class, () -> CommandLine.split("npx \"oops"));
    }

    @Test
    void windowsLaunchersRunThroughCmd() {
        List<String> npx = List.of("npx", "-y", "pkg");
        assertEquals(List.of("cmd.exe", "/c", "npx", "-y", "pkg"), CommandLine.forPlatform(npx, "Windows 11"));
        assertEquals(List.of("server.exe"), CommandLine.forPlatform(List.of("server.exe"), "Windows 11"));
        assertEquals(List.of("C:\\x\\run"), CommandLine.forPlatform(List.of("C:\\x\\run"), "Windows 11"));
        assertEquals(npx, CommandLine.forPlatform(npx, "Linux"));
    }

}
