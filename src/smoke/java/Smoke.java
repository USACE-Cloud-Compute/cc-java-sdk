import com.fasterxml.jackson.databind.ObjectMapper;
import usace.cc.plugin.api.Payload;
import usace.cc.plugin.api.PayloadAttributes;

public class Smoke {
    public static void main(String[] args) throws Exception {
        var payload = new ObjectMapper().readValue(
                "{\"attributes\":{\"count\":7},\"actions\":[]}", Payload.class);
        var attributes = payload.getAttributes();
        if (attributes.get("count", Integer.class).orElseThrow() != 7
                || new PayloadAttributes(null).get("missing").isPresent()) {
            throw new AssertionError("Unexpected attribute lookup");
        }
        try {
            attributes.get("count", String.class);
            throw new AssertionError("Expected a type mismatch");
        } catch (IllegalArgumentException error) {
            if (!(error.getCause() instanceof ClassCastException)) {
                throw error;
            }
        }
        System.out.println("Verified " + Payload.class.getProtectionDomain().getCodeSource().getLocation());
    }
}
