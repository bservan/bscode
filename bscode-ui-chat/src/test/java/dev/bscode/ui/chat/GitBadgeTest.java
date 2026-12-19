package dev.bscode.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.bscode.git.GitRemote;
import dev.bscode.git.GitStatus;

class GitBadgeTest {

    private static final Path ROOT = Path.of("/work/app").toAbsolutePath();

    @Test
    void theModelHearsBranchUpstreamChangesAndRemote() {
        GitStatus s = new GitStatus(ROOT, "main", "0123456789", "origin/main", 2, 0, 3,
                List.of(new GitRemote("origin", "git@github.com:octo/app.git")));
        assertEquals("The project is a git repository, on branch main (tracking origin/main, 2 ahead, 0 behind); "
                + "3 files differ from the last commit. Its remote origin is git@github.com:octo/app.git.",
                GitBadge.forModel(s));
    }

    @Test
    void detachedWithoutRemotes() {
        GitStatus s = new GitStatus(ROOT, null, "0123456789", null, 0, 0, 1, List.of());
        assertEquals("The project is a git repository, with a detached HEAD at 0123456; 1 file differs from the "
                + "last commit.", GitBadge.forModel(s));
        assertNull(GitBadge.forModel(null));
    }
}
