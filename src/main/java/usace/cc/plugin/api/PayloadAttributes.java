package usace.cc.plugin.api;

import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonProperty;

public class PayloadAttributes {

    public PayloadAttributes(Map<String,Object> attrs){
        this.attributes=attrs;
    }

    @JsonProperty
    private Map<String,Object> attributes;
    
    public Map<String,Object> getAttributes(){
        return attributes;
    }

    public Set<Entry<String,Object>> entrySet(){
        return attributes.entrySet();
    }

    public Set<String> keySet(){
        return attributes.keySet();
    }

    private Object lookup(String name) {
        return attributes == null ? null : attributes.get(name);
    }

    /**
     * The caller is responsible for the value type. Use {@link #get(String, Class)}
     * to check the type at lookup time.
     */
    public <T> Optional<T> get(String name) {
        // The original API has no runtime class token for T.
        @SuppressWarnings("unchecked")
        T value = (T) lookup(name);
        return Optional.ofNullable(value);
    }

    /**
     * Returns an empty Optional for absent or null attributes.
     * @throws IllegalArgumentException if a present value is incompatible with type
     */
    public <T> Optional<T> get(String name, Class<T> type) {
        Object value = lookup(name);
        try {
            return Optional.ofNullable(type.cast(value));
        } catch (ClassCastException cause) {
            throw new IllegalArgumentException(
                    "Attribute '" + name + "' must be of type " + type.getTypeName(), cause);
        }
    }

    public PayloadAttributes merge(PayloadAttributes pa){
        var newmap = new HashMap<String,Object>();
        newmap.putAll(this.attributes);
        newmap.putAll(pa.attributes);
        return new PayloadAttributes(newmap);
    }
}
