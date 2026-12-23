package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.local.FileStoreLocal;

class IOManagerTest {
    enum Scenario {
        STORE, SESSION, DATA_SOURCE, INPUT, OUTPUT, STREAM, COPY_TO_LOCAL, COPY_TO_STORE, PUT, VARIABLES, MISSING_INPUT
    }

    @TestFactory
    Stream<DynamicTest> filesystem(@TempDir Path temp) {
        return PluginManagerTest.cases(temp, Scenario.values(), IOManagerTest.class);
    }

    public static void main(String[] args) throws Exception {
        var payload = PluginManager.getInstance().getPayload();
        Path root = Path.of(System.getenv("FSB_ROOT_PATH"));
        Path data = root.resolve("data");
        Path local = root.resolve("transfer.bin");
        byte[] bytes = {0, 1, 42, -1};
        switch (Scenario.valueOf(args[0])) {
            case STORE -> assertEquals(data.toString(), payload.getStore("local").orElseThrow().getRawSession());
            case SESSION -> assertInstanceOf(FileStoreLocal.class, payload.getStoreSession("local").orElseThrow());
            case DATA_SOURCE -> {
                var request = new GetDataSourceInput("image1", DataSourceIOType.INPUT);
                assertEquals("image1", payload.getDataSource(request).orElseThrow().getName());
            }
            case INPUT -> assertEquals("image1", payload.getInputDataSource("image1").orElseThrow().getName());
            case OUTPUT -> assertEquals("test-out1", payload.getOutputDataSource("test-out1").orElseThrow().getName());
            case STREAM -> {
                Files.write(data.resolve("hw.txt"), bytes);
                var source = payload.getInputDataSource("text1").orElseThrow();
                try (var stream = payload.getInputStream(source, "default")) {
                    assertArrayEquals(bytes, stream.readAllBytes());
                }
            }
            case COPY_TO_LOCAL -> {
                Files.write(data.resolve("test.webp"), bytes);
                payload.copyFileToLocal("image1", "default", local.toString());
                assertArrayEquals(bytes, Files.readAllBytes(local));
            }
            case COPY_TO_STORE -> {
                Files.write(local, bytes);
                payload.copyFileToRemote("test-out1", "default", local.toString());
                assertArrayEquals(bytes, payload.get("test4", "default", null));
            }
            case PUT -> {
                var result = payload.put(bytes, "test-out2", "default", null);
                assertEquals("", result.getFilecode());
                assertArrayEquals(bytes, payload.get("test-in1", "default", null));
            }
            case VARIABLES -> {
                var action = payload.getActions()[0];
                var input = action.getInputDataSource("test-in1").orElseThrow();
                var output = action.getOutputDataSource("test-out2").orElseThrow();
                String template = "cc_store/conformance/{VAR::run}/{VAR::run}.bin";
                var first = Map.of("run", "first");
                var second = Map.of("run", "second");
                action.put(bytes, "test-out2", "run", null, first);
                assertArrayEquals(bytes, Files.readAllBytes(data.resolve("cc_store/conformance/first/first.bin")));
                Files.writeString(local, "second");
                action.copyFileToRemote("test-out2", "run", local.toString(), second);
                assertArrayEquals(bytes, action.get(input, "run", null, first));
                assertArrayEquals(Files.readAllBytes(local), action.get("test-in1", "run", null, second));
                action.copyFileToLocal("test-in1", "run", local.toString(), first);
                assertArrayEquals(bytes, Files.readAllBytes(local));
                assertEquals(template, input.getPath("run"));
                assertEquals(template, output.getPath("run"));
            }
            case MISSING_INPUT -> assertThrows(DataStore.DataStoreException.class,
                    () -> payload.get("image1", "default", null));
        }
    }
}
