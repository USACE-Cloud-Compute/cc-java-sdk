package usace.cc.plugin.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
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
        assertEquals("default", attrs.get("name", String.class).orElse("default"));
        var missing = new IllegalStateException("Missing name");
        assertSame(missing, assertThrows(IllegalStateException.class,
                () -> attrs.get("name", String.class).orElseThrow(() -> missing)));
    }

    @Test
    void defaultsPreserveZeroFalseAndEmptyStrings() {
        var attrs = new PayloadAttributes(Map.of("iterations", 0, "debug", false, "name", ""));
        assertEquals(0, attrs.get("iterations", Integer.class).orElse(5));
        assertFalse(attrs.get("debug", Boolean.class).orElse(true));
        assertEquals("", attrs.get("name", String.class).orElse("default"));
    }

    @Test
    void defaultsDoNotMaskInvalidTypes() {
        var attrs = new PayloadAttributes(Map.of("iterations", "not-a-number", "debug", "maybe"));
        assertThrows(IllegalArgumentException.class,
                () -> attrs.get("iterations", Integer.class).orElse(5));
        assertThrows(IllegalArgumentException.class,
                () -> attrs.get("debug", Boolean.class).orElse(false));
    }

    @Test
    void integerLookupDoesNotNarrowOrTruncateJsonNumbers() throws IOException {
        var attrs = new ObjectMapper().readValue("""
                {"attributes":{"max":2147483647,"above":2147483648,"below":-2147483649,"fraction":2.5}}
                """, Payload.class).getAttributes();
        assertEquals(Integer.MAX_VALUE, attrs.get("max", Integer.class).orElseThrow());
        assertEquals(2147483648L, attrs.get("above", Long.class).orElseThrow());
        assertEquals(-2147483649L, attrs.get("below", Long.class).orElseThrow());
        for (String key : List.of("above", "below", "fraction")) {
            assertThrows(IllegalArgumentException.class, () -> attrs.get(key, Integer.class), key);
        }
    }

    @Test
    void listLookupChecksOnlyTheContainer() throws IOException {
        var attrs = new ObjectMapper().readValue("""
                {"attributes":{"values":[1,"a"]}}
                """, Payload.class).getAttributes();
        assertEquals(List.of(1, "a"), attrs.get("values", List.class).orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> attrs.get("values", Integer[].class));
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
