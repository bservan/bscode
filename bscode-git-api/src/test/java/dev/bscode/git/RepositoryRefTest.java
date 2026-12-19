package dev.bscode.git;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class RepositoryRefTest {

    private static String ref(String url) {
        return RepositoryRef.parse(url).map(r -> r.host() + " " + r.path()).orElse("-");
    }

    @Test
    void everyFormGitAcceptsForAServer() {
        assertEquals("github.com octo/hello", ref("https://github.com/octo/hello.git"));
        assertEquals("github.com octo/hello", ref("https://github.com/octo/hello"));
        assertEquals("github.com octo/hello", ref("https://github.com/octo/hello/"));
        assertEquals("github.com octo/hello", ref("git@github.com:octo/hello.git"));
        assertEquals("github.com octo/hello", ref("github.com:octo/hello"));
        assertEquals("gitlab.example.com group/sub/app", ref("ssh://git@GitLab.Example.com:2222/group/sub/app.git"));
        assertEquals("gitlab.example.com group/sub/app", ref("https://gitlab.example.com:8443/group/sub/app.git"));
        assertEquals("example.com repo", ref("git://example.com/repo"));
        assertEquals("example.com a/b", ref("git+ssh://example.com/a/b.git"));
    }

    @Test
    void localPathsAndOddURLsAreNoServer() {
        for (String url : List.of("/srv/git/app.git", "../other", "./x", "C:\\repos\\app", "C:/repos/app",
                "file:///srv/git/app.git", "https://github.com/", "https://github.com", "", "  ")) {
            assertEquals("-", ref(url), url);
        }
    }

    @Test
    void namesOwnersAndWebPages() {
        RepositoryRef r = RepositoryRef.parse("git@gitlab.com:group/sub/app.git").orElseThrow();
        assertEquals("app", r.name());
        assertEquals("group/sub", r.owner());
        assertEquals("https://gitlab.com/group/sub/app", r.webUri().toString());
        assertEquals("", RepositoryRef.parse("https://example.com/solo").orElseThrow().owner());
    }

    @Test
    void credentialsInURLsAreDropped() {
        assertEquals("https://github.com/o/r.git", RepositoryRef.withoutCredentials("https://user:ghp_secret@github.com/o/r.git"));
        assertEquals("https://github.com/o/r.git", RepositoryRef.withoutCredentials("https://ghp_secret@github.com/o/r.git"));
        assertEquals("https://host", RepositoryRef.withoutCredentials("https://u:p@host"));
        assertEquals("ssh://git@host/o/r.git", RepositoryRef.withoutCredentials("ssh://git@host/o/r.git"));
        assertEquals("ssh://host/o/r.git", RepositoryRef.withoutCredentials("ssh://git:pw@host/o/r.git"));
        assertEquals("git@github.com:o/r.git", RepositoryRef.withoutCredentials("git@github.com:o/r.git"));
        GitRemote remote = new GitRemote("origin", "https://user:token@github.com/o/r.git");
        assertEquals("https://github.com/o/r.git", remote.url());
        assertTrue(!remote.toString().contains("token"));
    }

    @Test
    void theMainRemoteIsTheTrackedOneThenOrigin() {
        GitRemote origin = new GitRemote("origin", "git@github.com:me/fork.git");
        GitRemote upstream = new GitRemote("upstream", "git@github.com:org/app.git");
        Path root = Path.of("/x").toAbsolutePath();
        assertEquals(Optional.of(upstream),
                new GitStatus(root, "main", null, "upstream/main", 0, 0, 0, List.of(origin, upstream)).mainRemote());
        assertEquals(Optional.of(origin),
                new GitStatus(root, "main", null, null, 0, 0, 0, List.of(origin, upstream)).mainRemote());
        assertEquals(Optional.of(upstream),
                new GitStatus(root, "main", null, null, 0, 0, 0, List.of(upstream)).mainRemote());
        assertEquals(Optional.empty(), new GitStatus(root, "main", null, null, 0, 0, 0,
                List.of(upstream, new GitRemote("other", "x"))).mainRemote());
        assertEquals("abcdef1", new GitStatus(root, null, "abcdef1234", null, 0, 0, 0, List.of()).shortHead());
    }
}
