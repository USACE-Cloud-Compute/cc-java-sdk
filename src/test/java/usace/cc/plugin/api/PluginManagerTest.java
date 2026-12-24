package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.cloud.aws.S3FailureKind;

class PluginManagerTest {
    enum Scenario {
        EVENT_IDENTIFIER, PAYLOAD_PATH, ACTION_INPUT, ACTION_OUTPUT, ACTION_ATTRIBUTE,
        ACTION_FALLBACK, LOOKUP_ORDER, SUBSTITUTION, MISSING_ENV, MISSING_ATTR, MISSING_ROOT, MISSING_PAYLOAD, MALFORMED_PAYLOAD, LEGACY_TILEDB,
        S3_MISSING_REGION, S3_BAD_ENDPOINT
    }

    @TestFactory
    Stream<DynamicTest> manager(@TempDir Path temp) {
        return cases(temp, Scenario.values(), PluginManagerTest.class);
    }

    // Each child starts with a fresh singleton and store registry.
    static Stream<DynamicTest> cases(Path temp, Enum<?>[] scenarios, Class<?> entryPoint) {
        return Arrays.stream(scenarios).map(scenario -> DynamicTest.dynamicTest(scenario.name(), () -> {
            Path root = Files.createDirectory(temp.resolve(scenario.name()));
            if (scenario != Scenario.MISSING_PAYLOAD) {
                Path job = Files.createDirectories(root.resolve("cc_store/job"));
                if (scenario == Scenario.S3_BAD_ENDPOINT) {
                    Files.writeString(job.resolve("payload"), """
                            {"stores":[{"name":"files","store_type":"S3","profile":"WORK","params":{"root":""}}]}
                            """);
                } else if (scenario == Scenario.LEGACY_TILEDB) {
                    Files.writeString(job.resolve("payload"), """
                            {"stores":[{"name":"events","store_type":"TILEDB"}]}
                            """);
                } else if (scenario == Scenario.MALFORMED_PAYLOAD) {
                    Files.writeString(job.resolve("payload"), "{");
                } else if (scenario == Scenario.MISSING_ENV || scenario == Scenario.MISSING_ATTR) {
                    String token = scenario == Scenario.MISSING_ENV ? "{ENV::ABSENT}" : "{ATTR::ABSENT}";
                    Files.writeString(job.resolve("payload"), """
                            {"attributes":{}, "actions":[{"name":"run","attributes":{"target":"private/%s"}}]}
                            """.formatted(token));
                } else if (scenario == Scenario.SUBSTITUTION) {
                    Files.writeString(job.resolve("payload"), """
                            {
                              "attributes":{
                                "root":"{ENV::CC_ROOT}", "copy":"{ATTR::root}",
                                "sites":["a","b"], "labels":{"a":"east"}
                              },
                              "inputs":[{"name":"{ATTR::root}","paths":{"default":"{ATTR::root}/in"}}],
                              "actions":[{
                                "name":"run",
                                "attributes":{
                                  "root":"local", "target":"{ATTR::root}/{ENV::CC_EVENT_IDENTIFIER}",
                                  "nested":{"source":"{ATTR::root}"},
                                  "job":"{ATTR::sites[]}/{VAR::run}",
                                  "items":["{ATTR::sites[1]}","{ATTR::labels['a']}","{ENV::EMPTY}"]
                                },
                                "inputs":[{"name":"{ATTR::root}","paths":{"file":"{ATTR::sites[]}"}}],
                                "outputs":[{"name":"result-{ATTR::root}",
                                  "paths":{"default":"{ATTR::target}/{VAR::file}","second":"{ATTR::job-1}.bin"},
                                  "data_paths":{"group":"{ATTR::root}/{ATTR::labels['a']}"}}]
                              }]
                            }
                            """);
                } else if (scenario instanceof ActionDispatchTest.Scenario) {
                    Files.writeString(job.resolve("payload"), """
                            {"attributes":{"root":"model"}, "actions":[
                              {"name":"prepare","type":"run-steady",
                               "inputs":[{"name":"source","paths":{"default":"{ATTR::root}/input"}}]},
                              {"name":"solve","type":"run-unsteady","attributes":null},
                              {"name":"prepare","type":"run-steady","attributes":{}}
                            ]}
                            """);
                } else {
                    String resource = scenario == Scenario.LOOKUP_ORDER ? "/lookup.json" : "/payload";
                    try (var input = PluginManagerTest.class.getResourceAsStream(resource)) {
                        Files.copy(input, job.resolve("payload"));
                    }
                }
            }

            // An argument file avoids the Windows command line length limit.
            Path args = root.resolve("classpath.args");
            String classpath = System.getProperty("sdk.test.classpath").replace('\\', '/');
            Files.writeString(args, "-cp \"" + classpath + "\"");
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "@" + args, entryPoint.getName(), scenario.name());
            // JaCoCo appends each child's execution data to the worker's report.
            ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                    .filter(arg -> arg.startsWith("-javaagent:") && arg.contains("jacocoagent.jar="))
                    .forEach(arg -> process.command().add(1, arg));
            var env = process.environment();
            env.clear();
            if (scenario == Scenario.SUBSTITUTION) {
                env.put("EMPTY", "");
            }
            if (scenario != Scenario.S3_MISSING_REGION) {
                env.put("CC_STORE_TYPE", "FS");
            }
            if (scenario == Scenario.S3_BAD_ENDPOINT) {
                env.put("WORK_AWS_DEFAULT_REGION", "us-east-1");
                env.put("WORK_AWS_S3_BUCKET", "bucket");
                env.put("WORK_AWS_ACCESS_KEY_ID", "private-key");
                env.put("WORK_AWS_SECRET_ACCESS_KEY", "private-secret");
                env.put("WORK_AWS_ENDPOINT", "https://invalid host/?signature=private-value");
            }
            env.put("CC_ROOT", "cc_store");
            env.put("CC_PAYLOAD_ID", "job");
            env.put("CC_EVENT_IDENTIFIER", "1");
            if (scenario != Scenario.MISSING_ROOT) {
                env.put("FSB_ROOT_PATH", root.toString());
            }
            Path log = root.resolve("child.log");
            Process child = process.redirectErrorStream(true).redirectOutput(log.toFile()).start();
            try {
                assertTrue(child.waitFor(30, TimeUnit.SECONDS), "Child JVM timed out");
                assertEquals(0, child.exitValue(), Files.readString(log));
                if (scenario == Scenario.S3_BAD_ENDPOINT) {
                    assertFalse(Files.readString(log).contains("private-"));
                }
            } finally {
                child.destroyForcibly().waitFor();
            }
        }));
    }

    public static void main(String[] args) throws Exception {
        var scenario = Scenario.valueOf(args[0]);
        if (scenario == Scenario.S3_MISSING_REGION || scenario == Scenario.S3_BAD_ENDPOINT) {
            var error = assertThrows(IOManager.InvalidDataStoreException.class, PluginManager::getInstance);
            assertEquals(S3FailureKind.CONFIGURATION, S3FailureKind.classify(error));
            if (scenario == Scenario.S3_BAD_ENDPOINT) {
                assertInstanceOf(ConnectionDataStore.FailedToConnectError.class, error.getCause());
                assertTrue(error.getMessage().contains("AWS_ENDPOINT"));
            } else {
                assertTrue(error.getMessage().contains("AWS_DEFAULT_REGION"));
            }
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                assertFalse(cause.toString().contains("private-"));
            }
            return;
        }
        if (scenario == Scenario.MISSING_ROOT) {
            var error = assertThrows(IllegalArgumentException.class, PluginManager::getInstance);
            assertTrue(error.getMessage().contains("FSB_ROOT_PATH"));
            return;
        }
        if (scenario == Scenario.MISSING_PAYLOAD) {
            var error = assertThrows(IOManager.InvalidDataStoreException.class, PluginManager::getInstance);
            assertInstanceOf(java.nio.file.NoSuchFileException.class, error.getCause());
            return;
        }
        if (scenario == Scenario.LEGACY_TILEDB) {
            var error = assertThrows(IOManager.InvalidDataStoreException.class, PluginManager::getInstance);
            var cause = assertInstanceOf(com.fasterxml.jackson.databind.exc.InvalidFormatException.class, error.getCause());
            assertEquals(StoreType.class, cause.getTargetType());
            assertEquals("TILEDB", cause.getValue());
            return;
        }
        if (scenario == Scenario.MALFORMED_PAYLOAD) {
            var error = assertThrows(IOManager.InvalidDataStoreException.class, PluginManager::getInstance);
            assertInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class, error.getCause());
            return;
        }
        if (scenario == Scenario.MISSING_ENV || scenario == Scenario.MISSING_ATTR) {
            var error = assertThrows(IOManager.InvalidDataStoreException.class, PluginManager::getInstance);
            var cause = assertInstanceOf(Substituter.InvalidSubstitutionException.class, error.getCause());
            assertTrue(cause.getMessage().contains("ABSENT"));
            assertTrue(cause.getMessage().contains("target"));
            assertFalse(error.toString().contains("private"));
            return;
        }
        var manager = PluginManager.getInstance();
        var payload = manager.getPayload();
        var action = payload.getActions()[0];
        switch (scenario) {
            case LOOKUP_ORDER -> {
                assertSame(action.getStores()[0], action.getStore("work").orElseThrow());
                assertSame(payload.getStores()[1], action.getStore("shared").orElseThrow());
                assertTrue(action.getStore("Work").isEmpty());
                assertTrue(action.getInputDataSource("Model").isEmpty());
                assertTrue(action.getOutputDataSource("Model").isEmpty());
                assertSame(action.getInputs()[0], action.getInputDataSource("model").orElseThrow());
                assertSame(action.getOutputs()[0], action.getOutputDataSource("model").orElseThrow());
                assertSame(action.getInputs()[0], action.getDataSource(
                        new GetDataSourceInput("model", DataSourceIOType.ANY)).orElseThrow());
                // A local output wins for ANY, but cannot satisfy an input request.
                assertSame(action.getOutputs()[2], action.getDataSource(
                        new GetDataSourceInput("result", DataSourceIOType.ANY)).orElseThrow());
                assertSame(payload.getInputs()[1], action.getInputDataSource("result").orElseThrow());
                assertTrue(payload.getOutputDataSource("result").isEmpty());
            }
            case SUBSTITUTION -> {
                assertEquals("{ATTR::root}", payload.getAttributes().get("copy").orElseThrow());
                assertEquals("cc_store/in", payload.getInputDataSource("cc_store").orElseThrow()
                        .getPaths().get("default"));
                var attrs = action.getAttributes().getAttributes();
                assertEquals("cc_store/1", attrs.get("target"));
                assertFalse(attrs.containsKey("job"));
                assertEquals("a/{VAR::run}", attrs.get("job-0"));
                assertEquals("b/{VAR::run}", attrs.get("job-1"));
                assertEquals(java.util.Map.of("source", "cc_store"), attrs.get("nested"));
                assertEquals(java.util.List.of("b", "east", ""), attrs.get("items"));
                assertEquals(java.util.Map.of("file-0", "a", "file-1", "b"),
                        action.getInputDataSource("local").orElseThrow().getPaths());
                var output = action.getOutputDataSource("result-local").orElseThrow();
                assertEquals("cc_store/1/{VAR::file}", output.getPaths().get("default"));
                assertEquals("b/trial.bin", output.getPath("second", java.util.Map.of("run", "trial")));
                assertEquals("b/{VAR::run}.bin", output.getPath("second"));
                assertEquals("b/{VAR::run}", attrs.get("job-1"));
                assertEquals("local/east", output.getDataPaths().orElseThrow().get("group"));
            }
            case ACTION_FALLBACK -> {
                var input = action.getInputDataSource("inputseeds").orElseThrow();
                assertSame(payload.getStore("local").orElseThrow(), action.getStore(input.getStoreName()).orElseThrow());
                assertSame(payload.getInputDataSource("test3").orElseThrow(),
                        action.getInputDataSource("test3").orElseThrow());
                assertSame(payload.getOutputDataSource("test-out1").orElseThrow(),
                        action.getOutputDataSource("test-out1").orElseThrow());
            }
            case EVENT_IDENTIFIER -> assertEquals("1", manager.getEventIdentifier());
            case PAYLOAD_PATH -> assertEquals("cc_store/test/987654/hwout.txt",
                    payload.getInputDataSource("test3").orElseThrow().getPaths().get("default"));
            case ACTION_INPUT -> assertEquals("cc_store/test/conformance/hwout.txt",
                    action.getInputDataSource("inputseeds").orElseThrow().getPaths().get("default"));
            case ACTION_OUTPUT -> assertEquals("cc_store/test/987654/hwout.txt",
                    action.getOutputDataSource("seeds").orElseThrow().getPaths().get("default"));
            case ACTION_ATTRIBUTE -> assertEquals("cc_store", action.getAttributes().get("myccroot").orElseThrow());
            default -> throw new AssertionError(scenario);
        }
    }
}
