package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.action_runner.ActionRunner;
import usace.cc.plugin.api.action_runner.ActionRunner.ActionRunnerException;
import usace.cc.plugin.api.action_runner.ActionRunnerBase;
import usace.cc.plugin.api.action_runner.ActionRunnerRegistry;

public class ActionDispatchTest {
    enum Scenario { ORDER_AND_REPEATS, MISSING_RUNNER, FAILED_RUNNER }

    @TestFactory
    Stream<DynamicTest> dispatch(@TempDir Path temp) {
        return PluginManagerTest.cases(temp, Scenario.values(), ActionDispatchTest.class);
    }

    private static final List<RecordingRunner> calls = new ArrayList<>();
    private static final ActionRunnerException failure = new ActionRunnerException("solve failed");

    public static class RecordingRunner extends ActionRunnerBase implements ActionRunner {
        @Override
        public String GetName() {
            return getName();
        }

        @Override
        public void Run() throws ActionRunnerException {
            calls.add(this);
        }
    }

    public static class FailingRunner extends RecordingRunner {
        @Override
        public void Run() throws ActionRunnerException {
            super.Run();
            throw failure;
        }
    }

    public static void main(String[] args) throws Exception {
        var manager = PluginManager.getInstance();
        var registry = ActionRunnerRegistry.getInstance();
        registry.registerActionRunnerClass("prepare", RecordingRunner.class);
        switch (Scenario.valueOf(args[0])) {
            case ORDER_AND_REPEATS -> {
                registry.registerActionRunnerClass("solve", RecordingRunner.class);
                manager.RunActions();
                assertEquals(List.of("prepare", "solve", "prepare"), names());
                assertNotSame(calls.get(0), calls.get(2));
                var first = calls.get(0).getAction();
                assertEquals("model/input", first.getInputs()[0].getPaths().get("default"));
                assertNull(first.getAttributes().getAttributes());
                assertNull(calls.get(1).getAction().getAttributes().getAttributes());
            }
            case MISSING_RUNNER -> {
                registry.registerActionRunnerClass("Solve", RecordingRunner.class);
                registry.registerActionRunnerClass("run-unsteady", RecordingRunner.class);
                var error = assertThrows(ActionRunnerException.class, manager::RunActions);
                assertTrue(error.getMessage().contains("solve"));
                assertEquals(List.of("prepare"), names());
            }
            case FAILED_RUNNER -> {
                registry.registerActionRunnerClass("solve", FailingRunner.class);
                var error = assertThrows(ActionRunnerException.class, manager::RunActions);
                assertSame(failure, error.getCause());
                assertEquals(List.of("prepare", "solve"), names());
            }
        }
        for (int i = 0; i < calls.size(); i++) {
            assertSame(manager, calls.get(i).getPm());
            assertSame(manager.getPayload().getActions()[i], calls.get(i).getAction());
        }
    }

    private static List<String> names() {
        return calls.stream().map(RecordingRunner::getName).toList();
    }
}
