package usace.cc.plugin.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.event.Level;

import static org.assertj.core.api.Assertions.assertThat;

public class LoggingTest {
    @TempDir Path root;

    public static class BrokenStore {
        public BrokenStore() {
            throw new IllegalStateException("secret-password https://example.org/?X-Amz-Signature=secret payload-body");
        }
    }

    public static void main(String[] args) {
        var log = new Logger("PluginManager");
        log.debug("starting");
        log.info("ready", "count", 2, "ok", true);
        log.warn("retry");
        log.error("failed", "errorType", "IOException");
        log.action("running", "action", "compute");
        log.sendMessage("done", "progress", 100);
        DataStoreTypeRegistry.registry.put(StoreType.FS, BrokenStore.class);
        if (DataStoreTypeRegistry.newStore(StoreType.FS).isPresent()) throw new AssertionError();
    }

    private List<String> run(String level, String event) throws Exception {
        Path args = root.resolve("classpath.args");
        String classpath = System.getProperty("sdk.test.classpath").replace('\\', '/');
        Files.writeString(args, "-cp \"" + classpath + "\"");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "@" + args, "-Dlogback.configurationFile=cc-slog.xml", LoggingTest.class.getName());
        builder.environment().put("CC_LOGGING_LEVEL", level);
        builder.environment().put("CC_MANIFEST_ID", "m1");
        builder.environment().put("CC_PAYLOAD_ID", "p1");
        builder.environment().put("AWS_SECRET_ACCESS_KEY", "secret-key");
        builder.environment().put("CC_EVENT_IDENTIFIER", event);
        Path output = root.resolve("output");
        var process = builder.redirectErrorStream(true).redirectOutput(output.toFile()).start();
        int exit = process.waitFor();
        String text = Files.readString(output);
        assertThat(exit).as(text).isZero();
        assertThat(text).doesNotContain("secret", "X-Amz", "payload-body");
        return text.lines().toList();
    }

    private ObjectNode record(String line) throws Exception {
        var json = (ObjectNode) new ObjectMapper().readTree(line);
        OffsetDateTime.parse(json.remove("time").textValue());
        return json;
    }

    @Test
    void matchesGoLogger() throws Exception {
        var lines = run("debug", "");
        var expected = Files.readAllLines(Path.of("src/test/resources/logging/go.jsonl"));
        assertThat(lines).hasSize(expected.size() + 1);
        for (int i = 0; i < expected.size(); i++) {
            assertThat(record(lines.get(i))).isEqualTo(record(expected.get(i)));
        }
        var failure = record(lines.get(expected.size()));
        assertThat(failure.path("level").asText()).isEqualTo("ERROR");
        assertThat(failure.path("storeType").asText()).isEqualTo("FS");
        assertThat(failure.path("errorType").asText()).isEqualTo("IllegalStateException");
    }

    @Test
    void errorsAndStatusSurviveFiltering() throws Exception {
        assertThat(Logger.parseLevel(null)).isEqualTo(Level.INFO);
        assertThat(Logger.parseLevel("invalid")).isEqualTo(Level.INFO);
        assertThat(Logger.parseLevel("1")).isEqualTo(Level.DEBUG);
        assertThat(Logger.parseLevel("60")).isEqualTo(Level.WARN);
        var lines = run("70", "event-7");
        assertThat(record(lines.get(0)).path("event").asText()).isEqualTo("event-7");
        assertThat(lines).hasSize(3);
        assertThat(record(lines.get(0)).get("level").asText()).isEqualTo("ERROR");
        assertThat(record(lines.get(1)).get("level").asText()).isEqualTo("SENDMESSAGE");
    }
}
