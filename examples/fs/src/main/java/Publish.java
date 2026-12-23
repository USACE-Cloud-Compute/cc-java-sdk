import usace.cc.plugin.api.PluginManager;
import usace.cc.plugin.api.action_runner.ActionRunner;
import usace.cc.plugin.api.action_runner.ActionRunnerBase;
import usace.cc.plugin.api.action_runner.ActionRunnerRegistry;

public class Publish extends ActionRunnerBase implements ActionRunner {
    public static void main(String[] args) throws Exception {
        var manager = PluginManager.getInstance();
        ActionRunnerRegistry.getInstance().registerActionRunnerClass("publish", Publish.class);
        manager.RunActions();
    }

    @Override public String GetName() {
        return getName();
    }

    @Override public void Run() throws ActionRunnerException {
        try {
            getAction().copyFilesToRemote("result", "default", "input");
        } catch (Exception failure) {
            throw new ActionRunnerException(failure);
        }
    }
}
