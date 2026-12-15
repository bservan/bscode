package dev.bscode.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class SchemaAndPageTest {

    private static Migration m(int version) {
        return Migration.of(version, "m" + version, s -> { });
    }

    @Test
    void migrationsAreSortedAndMustHaveNoGaps() {
        assertEquals(List.of(1, 2, 3), Schema.of(m(3), m(1), m(2)).migrations().stream().map(Migration::version).toList());
        assertEquals(3, Schema.of(m(1), m(2), m(3)).version());
        assertEquals(0, Schema.of().version());
        assertThrows(IllegalArgumentException.class, () -> Schema.of(m(1), m(3)));
        assertThrows(IllegalArgumentException.class, () -> Schema.of(m(1), m(1)));
        assertThrows(IllegalArgumentException.class, () -> Schema.of(m(2)));
        assertThrows(IllegalArgumentException.class, () -> m(0));
    }

    @Test
    void aPageDropsTheExtraItemThatSaysThereIsMore() {
        PageRequest first = PageRequest.first(2);
        Page<String> page = Page.of(List.of("a", "b", "c"), first);
        assertEquals(List.of("a", "b"), page.items());
        assertTrue(page.hasMore());
        assertEquals(new PageRequest(2, 2), page.next());

        Page<String> last = Page.of(List.of("c"), page.next());
        assertFalse(last.hasMore());
        assertNull(last.next());
        assertThrows(IllegalArgumentException.class, () -> new PageRequest(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> PageRequest.first(0));
    }
}
