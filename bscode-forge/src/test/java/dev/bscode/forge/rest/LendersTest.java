package dev.bscode.forge.rest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class LendersTest {

    @Test
    void gitHubLendsOnlyForGitHubCom() {
        List<Map<String, Object>> configs = List.of(Map.of("name", "off", "enabled", false, "token", "t0"),
                Map.of("name", "a", "token", ""), Map.of("name", "b", "token", "secret:x/token"));
        assertEquals("secret:x/token", Lenders.github("GitHub.com", configs).orElseThrow().tokenRef());
        assertEquals("b", Lenders.github("github.com", configs).orElseThrow().from());
        assertTrue(Lenders.github("ghe.example.com", configs).isEmpty());
    }

    @Test
    void gitLabLendsATypedTokenOnTheSameServer() {
        List<Map<String, Object>> configs = List.of(
                Map.of("name", "oauth", "signIn", "oauth", "token", "x", "url", "https://gitlab.com"),
                Map.of("name", "other", "signIn", "token", "token", "y", "url", "https://git.example.com"),
                Map.of("name", "dflt", "signIn", "token", "token", "z"));
        assertEquals(Optional.of("z"), Lenders.gitlab("gitlab.com", configs).map(Lenders.Lent::tokenRef));
        assertEquals(Optional.of("y"), Lenders.gitlab("git.example.com", configs).map(Lenders.Lent::tokenRef));
        assertTrue(Lenders.gitlab("elsewhere.com", configs).isEmpty());
        assertFalse(Lenders.gitlab("gitlab.com", configs).toString().contains("z"), "never prints the token");
    }

    @Test
    void ownTokenWinsAndNothingResolvesToNoHeader() throws Exception {
        assertEquals("Bearer mine", HostSite.bearer("mine", () -> Optional.of(new Lenders.Lent("b", "lent")), null));
        assertEquals("Bearer lent", HostSite.bearer("", () -> Optional.of(new Lenders.Lent("b", "lent")), null));
        assertEquals(null, HostSite.bearer(" ", Optional::empty, null));
        assertEquals(null, HostSite.bearer("env:BSCODE_SURELY_UNSET_VARIABLE", Optional::empty, null));
    }
}
