package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.ThrowingSupplier;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.cloud.aws.PayloadFixtureClient;
import usace.cc.plugin.api.local.CcStoreLocal;

/** Parsing only. Go 7fa12ab observations and Java differences are documented in README.md. */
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
            check(fixture, () -> PayloadFixtureClient.read(data));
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
            assertAll(fixture.name(), () -> check(fixture, store::getPayload));
        }));
    }

    private static void check(Fixture fixture, ThrowingSupplier<Payload> read) throws Throwable {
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
                var attrs = payload.getAttributes().getAttributes();
                assertEquals("001", attrs.get("code"));
                assertEquals(12, attrs.get("count"));
                assertEquals(2.5, attrs.get("ratio"));
                assertEquals(true, attrs.get("flag"));
                assertTrue(attrs.containsKey("nothing"));
                assertNull(attrs.get("nothing"));
                assertEquals(List.of("a", false, 3), attrs.get("items"));
                assertEquals(Map.of("token", "{ENV::EVENT_ID}"), attrs.get("nested"));
                assertEquals(Map.of("count", 7, "flag", false),
                        payload.getActions()[0].getAttributes().getAttributes());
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
            case unknownStore -> assertEquals("work", read.get().getStores()[0].getName());
            case unknownInput -> assertEquals("model", read.get().getInputs()[0].getName());
            case unknownOutput -> assertEquals("result", read.get().getOutputs()[0].getName());
            case missingNames -> {
                var payload = read.get();
                assertNull(payload.getStores()[0].getName());
                assertNull(payload.getActions()[0].getName());
            }
            case wrongShape -> {
                var failure = assertThrows(MismatchedInputException.class, read::get);
                assertEquals("actions", failure.getPath().get(0).getFieldName());
            }
            default -> checkJavaDifference(fixture, read);
        }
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
            case largeInteger -> assertEquals(9007199254740993L,
                    read.get().getAttributes().getAttributes().get("event"));
            case unknownStoreType -> {
                var failure = assertThrows(InvalidFormatException.class, read::get);
                assertEquals(StoreType.class, failure.getTargetType());
                assertEquals("S4", failure.getValue());
            }
            default -> {
                String field = switch (fixture) {
                    case unknownRoot, unknownAction -> "future";
                    case paramsOnly, paramsAndAttributes -> "params";
                    case legacyAttributes -> "payloadAttributes";
                    case mixedCase -> "Actions";
                    default -> throw new AssertionError("Unclassified fixture " + fixture);
                };
                var failure = assertThrows(UnrecognizedPropertyException.class, read::get);
                assertEquals(field, failure.getPropertyName());
            }
        }
    }
}
