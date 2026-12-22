package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.cloud.aws.PayloadFixtureClient;
import usace.cc.plugin.api.local.CcStoreLocal;

/** Go 7fa12ab parsing observations and Java round-trip results are documented in README.md. */
class GoPayloadCompatibilityTest {
    enum Fixture {
        omitted, nullCollections, empty, actions, attributes, largeInteger, stores, missingNames,
        unknownStoreType, unknownRoot, unknownAction, unknownStore, unknownInput, unknownOutput,
        legacyAttributes, paramsOnly, paramsAndAttributes, mixedCase, wrongShape
    }

    private static JsonNode fixtures() throws IOException {
        try (var input = GoPayloadCompatibilityTest.class.getResourceAsStream("/go-payloads.json")) {
            var cases = new ObjectMapper().readTree(input);
            assertEquals(Fixture.values().length, cases.size());
            for (var fixture : Fixture.values()) {
                assertTrue(cases.required(fixture.name()).isObject(), fixture.name());
            }
            return cases;
        }
    }

    @TestFactory
    Stream<DynamicTest> s3Reader() throws IOException {
        var cases = fixtures();
        return Arrays.stream(Fixture.values()).map(fixture -> DynamicTest.dynamicTest(fixture.name(), () -> {
            byte[] data = new ObjectMapper().writeValueAsBytes(cases.get(fixture.name()));
            check(fixture, cases.get(fixture.name()), () -> PayloadFixtureClient.read(data));
        }));
    }

    enum Reader { FILESYSTEM }

    @TestFactory
    Stream<DynamicTest> filesystemReader(@TempDir Path temp) {
        return PluginManagerTest.cases(temp, Reader.values(), GoPayloadCompatibilityTest.class);
    }

    // One isolated JVM supplies the local store environment. No plugin initialization is needed.
    public static void main(String[] args) throws Exception {
        var cases = fixtures();
        var store = new CcStoreLocal();
        Path payload = Path.of(System.getenv("FSB_ROOT_PATH"), "cc_store", "job", "payload");
        assertAll(Arrays.stream(Fixture.values()).map(fixture -> () -> {
            Files.writeString(payload, cases.get(fixture.name()).toString());
            assertAll(fixture.name(), () -> check(fixture, cases.get(fixture.name()), store::getPayload));
        }));
    }

    private static void check(Fixture fixture, JsonNode original, ThrowingSupplier<Payload> read) throws Throwable {
        switch (fixture) {
            case omitted, nullCollections -> {
                var payload = read.get();
                assertNull(payload.getAttributes().getAttributes());
                assertEmptyIO(payload);
                assertNull(payload.getActions());
            }
            case empty -> {
                var payload = read.get();
                assertEquals(Map.of(), payload.getAttributes().getAttributes());
                assertEmptyIO(payload);
                assertEquals(0, payload.getActions().length);
            }
            case actions -> {
                var actions = read.get().getActions();
                assertEquals(List.of("run", "save", "run"), Arrays.stream(actions).map(Action::getName).toList());
                assertEquals(List.of("engine", "export", "engine"), Arrays.stream(actions).map(Action::getType).toList());
                assertEquals("first", actions[0].getDescription());
                assertNull(actions[0].getAttributes().getAttributes());
                assertNull(actions[1].getAttributes().getAttributes());
                assertEquals(Map.of(), actions[2].getAttributes().getAttributes());
                var parent = new ObjectMapper().treeToValue(fixtures().get("stores"), Payload.class);
                for (var action : actions) {
                    assertEmptyIO(action);
                    action.setParent(parent);
                    assertSame(parent.getStores()[1], action.getStore("work").orElseThrow());
                    assertSame(parent.getInputs()[0], action.getDataSource(
                            new GetDataSourceInput("model", DataSourceIOType.INPUT)).orElseThrow());
                    assertSame(parent.getOutputs()[0], action.getDataSource(
                            new GetDataSourceInput("result", DataSourceIOType.OUTPUT)).orElseThrow());
                }
            }
            case attributes -> {
                var payload = read.get();
                assertAttributes(payload.getAttributes(), Map.of(
                        "code", "001", "count", 12, "ratio", 2.5, "flag", true,
                        "items", List.of("a", false, 3), "nested", Map.of("token", "{ENV::EVENT_ID}")));
                assertAttributes(payload.getActions()[0].getAttributes(), Map.of(
                        "code", "002", "count", 7, "ratio", 1.5, "flag", false,
                        "items", List.of("b", true, 4), "nested", Map.of("token", "local")));
            }
            case stores -> {
                var payload = read.get();
                var library = payload.getStores()[0];
                assertEquals("library", library.getName());
                assertEquals(StoreType.S3, library.getStoreType());
                assertEquals("example", library.getDsProfile());
                assertEquals("models", library.getParameters().get("root").orElseThrow());
                var work = payload.getStores()[1];
                assertEquals(StoreType.FS, work.getStoreType());
                assertNull(work.getDsProfile());
                assertEquals("local", work.getParameters().get("root").orElseThrow());
                assertSource(payload.getInputs()[0], "model", "library", "a.json");
                assertEquals(Map.of("grid", "g"), payload.getInputs()[0].getDataPaths().orElseThrow());
                assertSource(payload.getOutputs()[0], "result", "work", "b.json");
                var action = payload.getActions()[0];
                assertEquals("action", action.getStores()[0].getParameters().get("root").orElseThrow());
                assertSource(action.getInputs()[0], "model", "work", "override.json");
                assertSource(action.getOutputs()[0], "result", "work", "local.json");
                action.setParent(payload);
                assertSame(library, action.getStore("library").orElseThrow());
                assertSame(action.getStores()[0], action.getStore("work").orElseThrow());
                assertSame(action.getInputs()[0], action.getDataSource(
                        new GetDataSourceInput("model", DataSourceIOType.ANY)).orElseThrow());
            }
            case unknownRoot -> {
                var payload = read.get();
                assertEquals(true, payload.getAttributes().getAttributes().get("keep"));
                payload.setAttributes(Map.of("keep", false));
                var written = roundTrip(payload, original, "");
                assertFalse(written.requiredAt("/attributes/keep").booleanValue());
                assertTrue(written.at("/attributes/keep").isBoolean());
            }
            case unknownAction -> {
                var payload = read.get();
                var action = payload.getActions()[0];
                assertEquals("run", action.getName());
                assertUnknownFieldPreserved(payload, action, original, "/actions/0");
            }
            case unknownStore -> {
                var payload = read.get();
                var store = payload.getStores()[0];
                assertEquals("work", store.getName());
                assertUnknownFieldPreserved(payload, store, original, "/stores/0");
            }
            case unknownInput, unknownOutput -> {
                var payload = read.get();
                boolean input = fixture == Fixture.unknownInput;
                var source = input ? payload.getInputs()[0] : payload.getOutputs()[0];
                assertEquals(input ? "model" : "result", source.getName());
                assertUnknownFieldPreserved(payload, source, original, input ? "/inputs/0" : "/outputs/0");
            }
            case missingNames -> {
                var payload = read.get();
                assertNull(payload.getStores()[0].getName());
                assertNull(payload.getActions()[0].getName());
            }
            case legacyAttributes, paramsOnly, paramsAndAttributes -> {
                var payload = read.get();
                boolean root = fixture == Fixture.legacyAttributes;
                IOManager scope = root ? payload : payload.getActions()[0];
                String path = root ? "" : "/actions/0";
                String legacy = root ? "/payloadAttributes" : "/actions/0/params";
                if (fixture == Fixture.paramsOnly) {
                    assertNull(scope.getAttributes().getAttributes());
                } else {
                    assertEquals(Map.of("value", "current"), scope.getAttributes().getAttributes());
                }
                scope.setAttributes(Map.of("value", "edited"));
                var written = new ObjectMapper().valueToTree(payload);
                assertEquals(original.requiredAt(legacy), written.requiredAt(legacy));
                assertEquals("edited", written.requiredAt(path + "/attributes/value").textValue());
            }
            case mixedCase -> {
                var payload = read.get();
                assertEquals(1, payload.getActions().length);
                var action = payload.getActions()[0];
                assertEquals("run", action.getName());
                assertEquals("engine", action.getType());
                var written = new ObjectMapper().valueToTree(payload);
                assertFalse(written.has("Actions"));
                var item = written.requiredAt("/actions/0");
                assertFalse(item.has("Name"));
                assertFalse(item.has("Type"));
                assertEquals("run", item.required("name").textValue());
                assertEquals("engine", item.required("type").textValue());
            }
            case wrongShape -> {
                var failure = assertThrows(MismatchedInputException.class, read::get);
                assertEquals("actions", failure.getPath().get(0).getFieldName());
            }
            default -> checkJavaDifference(fixture, read);
        }
    }

    @Test
    void caseMatchingLeavesMapKeysAndExtensionsIntact() throws IOException {
        var mapper = new ObjectMapper();
        var payload = mapper.readValue("""
                {"payloadAttributes":{"ignored":true},"aCtIoNs":[{"DESCRIPTION":"first",
                 "PaRaMs":{"unused":1},"ATTRIBUTES":{"Id":1,"id":2}}]}
                """, Payload.class);
        assertNull(payload.getAttributes().getAttributes());
        var action = payload.getActions()[0];
        assertEquals("first", action.getDescription());
        assertEquals(Map.of("Id", 1, "id", 2), action.getAttributes().getAttributes());
        assertEquals(1, mapper.valueToTree(payload).requiredAt("/actions/0/PaRaMs/unused").intValue());
    }

    @Test
    void extensionsStayInTheirOwnScope() throws IOException {
        var mapper = new ObjectMapper();
        var original = mapper.readTree("""
                {"future":{"values":[true,null,9007199254740993]}, "extra":null,
                 "actions":[{"future":"local","inputs":[{"future":[1,2]}]}]}
                """);
        var payload = mapper.treeToValue(original, Payload.class);
        payload.getActions()[0].getInputs()[0].setName("edited");
        var written = mapper.readTree(mapper.writeValueAsBytes(payload));
        for (String key : List.of("/future", "/extra", "/actions/0/future", "/actions/0/inputs/0/future")) {
            assertEquals(original.requiredAt(key), written.requiredAt(key), key);
        }
        assertEquals("edited", written.requiredAt("/actions/0/inputs/0/name").textValue());
    }

    private static void assertUnknownFieldPreserved(Payload payload, Object item, JsonNode original, String path)
            throws IOException {
        var mapper = new ObjectMapper();
        mapper.readerForUpdating(item).readValue("{\"name\":\"edited\"}");
        var written = roundTrip(payload, original, path);
        assertEquals("edited", written.requiredAt(path + "/name").textValue());
    }

    private static JsonNode roundTrip(Payload payload, JsonNode original, String path) throws IOException {
        var mapper = new ObjectMapper();
        var written = mapper.readTree(mapper.writeValueAsBytes(payload));
        String key = path + "/future";
        assertEquals(original.requiredAt(key), written.requiredAt(key), key);
        return written;
    }

    private static void assertAttributes(PayloadAttributes attrs, Map<String, Object> expected) {
        var values = attrs.getAttributes();
        assertEquals(expected.size() + 1, values.size());
        expected.forEach((key, value) -> {
            assertEquals(value, values.get(key), key);
            assertEquals(value, attrs.get(key).orElseThrow(), key);
        });
        assertTrue(values.containsKey("nothing"));
        assertNull(values.get("nothing"));
        assertFalse(values.containsKey("missing"));
        assertTrue(attrs.get("nothing").isEmpty());
        assertTrue(attrs.get("missing").isEmpty());
    }

    private static void assertSource(DataSource source, String name, String store, String path) {
        assertEquals(name, source.getName());
        assertEquals(store, source.getStoreName());
        assertEquals(Map.of("default", path), source.getPaths());
    }

    private static void assertEmptyIO(IOManager scope) {
        assertTrue(scope.getStore("missing").isEmpty());
        for (var type : DataSourceIOType.values()) {
            assertTrue(scope.getDataSource(new GetDataSourceInput("missing", type)).isEmpty());
        }
        assertEquals(0, scope.getStores().length);
        assertEquals(0, scope.getInputs().length);
        assertEquals(0, scope.getOutputs().length);
    }

    // These are characterizations, not requirements. Move resolved cases into check().
    private static void checkJavaDifference(Fixture fixture, ThrowingSupplier<Payload> read) throws Throwable {
        switch (fixture) {
            case largeInteger -> {
                var attrs = read.get().getAttributes();
                assertEquals(9007199254740993L, attrs.getAttributes().get("event"));
                assertEquals(9007199254740993L, attrs.get("event").orElseThrow());
            }
            case unknownStoreType -> {
                var failure = assertThrows(InvalidFormatException.class, read::get);
                assertEquals(StoreType.class, failure.getTargetType());
                assertEquals("S4", failure.getValue());
            }
            default -> throw new AssertionError("Unclassified fixture " + fixture);
        }
    }
}
