package usace.cc.plugin.api;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OptionalAttributeTest {
    @Test
    void returnsAssignableValuesAndLeavesBlankValidationToPlugins() {
        var attrs = new PayloadAttributes(Map.of("name", "  ", "count", 0));
        assertEquals("  ", attrs.get("name", String.class).orElseThrow());
        assertEquals(Optional.of(0), attrs.get("count", Number.class));
        assertEquals(Optional.of(0), attrs.get("count"));
        assertEquals(Optional.empty(), attrs.get("absent"));
    }

    @Test
    void missingMapKeyAndNullValueAreMissingAttributes() {
        assertEmpty(new PayloadAttributes(null));
        assertEmpty(new PayloadAttributes(Map.of()));
        assertEmpty(new PayloadAttributes(Collections.singletonMap("name", null)));
    }

    private static void assertEmpty(PayloadAttributes attrs) {
        assertTrue(attrs.get("name").isEmpty());
        assertTrue(attrs.get("name", String.class).isEmpty());
    }

    @Test
    void bothOverloadsReturnTheSameString() {
        var attrs = new PayloadAttributes(Map.of("name", "Muncie"));
        Optional<String> legacy = attrs.get("name");
        assertEquals(Optional.of("Muncie"), legacy);
        assertEquals(legacy, attrs.get("name", String.class));
    }

    @Test
    void wrongTypePreservesCastFailureWithoutExposingValue() {
        var attrs = new PayloadAttributes(Map.of("count", "12345"));
        var error = assertThrows(IllegalArgumentException.class,
                () -> attrs.get("count", Integer.class));
        assertTrue(error.getCause() instanceof ClassCastException);
        assertTrue(error.getMessage().contains("count"));
        assertTrue(error.getMessage().contains("Integer"));
        assertFalse(error.getMessage().contains("12345"));
    }
}
