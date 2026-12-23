package usace.cc.plugin.api;
 
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import usace.cc.plugin.api.IOManager.InvalidDataStoreException;
import usace.cc.plugin.api.action_runner.ActionRunnerRegistry;
import usace.cc.plugin.api.action_runner.ActionRunner;
import usace.cc.plugin.api.action_runner.ActionRunner.ActionRunnerException;
import usace.cc.plugin.api.action_runner.ActionRunnerBase;
import usace.cc.plugin.api.cloud.aws.CcStoreS3;
import usace.cc.plugin.api.local.CcStoreLocal;

public final class PluginManager {

    private CcStore cs;
    private Payload payload;
    public Logger log;
    private String eventIdentifier;
    private static PluginManager instance = null;
    
    public static PluginManager getInstance() throws InvalidDataStoreException{
        if (instance==null){
            instance = new PluginManager();
        }
        return instance;
    }
    
    
    private PluginManager() throws InvalidDataStoreException{
        eventIdentifier=System.getenv(EnvironmentVariables.CC_EVENT_IDENTIFIER);
        this.log = new Logger("PluginManager");

        String storeType = System.getenv(EnvironmentVariables.CC_STORE_TYPE);
        if (storeType == null || storeType.isEmpty()) {
            storeType = "S3"; // Default to S3 if not specified
        }
        switch (storeType) {
            case "FS":
                cs = new CcStoreLocal();
                break;
            case "S3":
                try {
                    cs = new CcStoreS3();
                } catch (RuntimeException e) {
                    throw new InvalidDataStoreException(e);
                }
                break;
            default:
                throw new InvalidDataStoreException(
                    new IllegalArgumentException("Unsupported store type: " + storeType));
        }

        try {
            this.payload = cs.getPayload();
            this.connectStores(payload.getStores());
            for (Action action : payload.getActions()) {
                action.setParent(payload);
                this.connectStores(action.getStores());
            }
            substituteVariables();
        } catch (Exception e) {
            throw new InvalidDataStoreException(e);
        }
        
    }
    
    public Payload getPayload(){
        return payload;
    }

    public String getEventIdentifier() {
        return this.eventIdentifier;
    }

    public void RunActions() throws ActionRunnerException{
        for (Action action:this.getPayload().getActions()){
            Optional<Class<? extends ActionRunner>> runnerClassOpt = ActionRunnerRegistry.getInstance().getActionRunnerClass(action.getName());
            if(runnerClassOpt.isPresent()){
                try{
                    Constructor<? extends ActionRunner> constructor = runnerClassOpt.get().getConstructor();
                    ActionRunner runner = constructor.newInstance();
                    if(runner instanceof ActionRunnerBase){
                        ActionRunnerBase baseRunner =(ActionRunnerBase)runner;
                        baseRunner.setPm(instance);
                        baseRunner.setAction(action);
                        baseRunner.setName(action.getName()); 
                        baseRunner.log=new Logger(baseRunner.getName());
                    }
                    runner.Run();
                } catch(Exception ex){
                    throw new ActionRunnerException(ex);
                }
            } else {
                throw new ActionRunnerException(String.format("invalid action name: %s",action.getName()));
            }
        }
    }

    //Private methods
    private void connectStores(DataStore[] stores) throws Exception{
        if(stores !=null){
            for (DataStore store : stores){
                Optional<ConnectionDataStore> dsOpt = DataStoreTypeRegistry.newStore(store.getStoreType());
                if (dsOpt.isPresent()){
                    var dsInstance = dsOpt.get();
                    var conn = dsInstance.connect(store);
                    store.setSession(conn);
                }
            }
        }
    }

    private void substituteVariables(){
        var newattrs = substituteAttributes(payload.getAttributes().getAttributes(), null);
        this.payload.setAttributes(newattrs);

        var attrs = this.payload.getAttributes();

        for (DataSource ds : this.payload.getInputs()){ 
            substitutePaths(ds,attrs);
        }

        for (DataSource ds : this.payload.getOutputs()){ 
            substitutePaths(ds,attrs);
        }

        for (Action action :this.payload.getActions()){
            var mergedAttr = attrs;
            var actionAttrs = action.getAttributes().getAttributes();
            if (actionAttrs != null) {
                action.setAttributes(substituteAttributes(actionAttrs, attrs.getAttributes()));
                mergedAttr = attrs.merge(action.getAttributes());
            }
  
            for (DataSource ds : action.getInputs()){ 
                substitutePaths(ds,mergedAttr);
            }
    
            for (DataSource ds : action.getOutputs()){ 
                substitutePaths(ds,mergedAttr);
            }
        }
    }


    // A null lookup scope allows only ENV while the payload is being initialized.
    private Map<String,Object> substituteAttributes(Map<String,Object> attrs, Map<String,Object> payloadAttrs){
        Map<String,Object> newparams = new HashMap<>();
        for (Map.Entry<String, Object> entry : attrs.entrySet()) {
            var val = entry.getValue();
            if (val instanceof String){
                var results=Substituter.parameterSubstitution(entry.getKey(),(String)val, payloadAttrs, payloadAttrs != null);
                newparams.putAll(results);
            } else if (val instanceof Map){
                var lvals = (Map<String,Object>)val;
                var mapparams = substituteAttributes(lvals, payloadAttrs);
                newparams.put(entry.getKey(), mapparams);
            } else if (val instanceof List<?>){
                var lvals = (List<?>)val;
                var newlist = new ArrayList<Object>();
                for(Object lval : lvals){
                    if (lval instanceof String){
                       var results=Substituter.parameterSubstitution(entry.getKey(),(String)lval, payloadAttrs, payloadAttrs != null);
                       for (Map.Entry<String,String> result: results.entrySet()){
                            newlist.add(result.getValue());
                       }
                    } else {
                        newlist.add(lval);
                    }
                }
                newparams.put(entry.getKey(), newlist);
            } else {
                newparams.put(entry.getKey(), val);
            }            
        }
        return newparams;
    }

    private void substitutePaths(DataSource ds, PayloadAttributes attrs){
        var param = Substituter.parameterSubstitution("name",ds.getName(),attrs.getAttributes(),true); 
        ds.setName(param.get("name"));
        
        var paths = ds.getPaths();
        if (paths!=null){
            var keys = Set.copyOf(paths.keySet());
            for (String key : keys){
                var newPaths = Substituter.parameterSubstitution(key,paths.get(key), attrs.getAttributes(),true);
                paths.remove(key);
                paths.putAll(newPaths);
            }
            ds.setPaths(paths);
        }
       

        var datapathsOpt = ds.getDataPaths();
        if (datapathsOpt.isPresent()){
            var datapaths = datapathsOpt.get();
            var datakeys = Set.copyOf(datapaths.keySet());
            for (String key : datakeys){
                var newPaths = Substituter.parameterSubstitution(key,datapaths.get(key), attrs.getAttributes(),true);
                datapaths.remove(key);
                datapaths.putAll(newPaths);
            }
            ds.setDataPaths(datapaths);
        }
    }
}
