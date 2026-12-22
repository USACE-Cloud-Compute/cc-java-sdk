package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import org.junit.jupiter.api.Test;

class PayloadTest {
    static Payload readPayload() throws IOException {
        try (var input = PayloadTest.class.getResourceAsStream("/payload")) {
            return new ObjectMapper().readValue(input, Payload.class);
        }
    }

    @Test
    void getActions() throws IOException {
        var actions = readPayload().getActions();
        assertEquals(1, actions.length);
        assertEquals("action1", actions[0].getType());
    }

    @Test
    void actionAttributeIsLiteralBeforeInitialization() throws IOException {
        var attributes = readPayload().getActions()[0].getAttributes();
        assertEquals("{ENV::CC_ROOT}", attributes.get("myccroot").orElseThrow());
    }
}
