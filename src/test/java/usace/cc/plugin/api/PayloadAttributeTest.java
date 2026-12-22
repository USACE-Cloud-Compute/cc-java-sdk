package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PayloadAttributeTest {
    private PayloadAttributes attributes;

    @BeforeEach
    void setUp() throws IOException {
        attributes = PayloadTest.readPayload().getAttributes();
    }

    @Test
    void getAttributesTest() {
        assertEquals(13, attributes.entrySet().size());
    }

    @Test
    void getStringAttributeTest() {
        assertEquals("simulations", attributes.get("outputroot").orElseThrow());
    }

    @Test
    void getTestArrayAttributeTest() {
        assertEquals(List.of(1, 2, 3, 4), attributes.get("testarray").orElseThrow());
    }

    @Test
    void getTestStringArrayAttributeTest() {
        assertEquals(List.of("9", "8", "7", "6"), attributes.get("teststringarray").orElseThrow());
    }

    @Test
    void getTestNumberArrayAttributeTest() {
        assertEquals(List.of(9.9, 8.8, 7.7, 6.6), attributes.get("testnumberarray").orElseThrow());
    }

    @Test
    void getTestBoolArrayAttributeTest() {
        assertEquals(List.of(true, false, true, false), attributes.get("testboolarray").orElseThrow());
    }

    @Test
    void getTestNumberAttributeTest() {
        assertEquals(999.8888, attributes.get("testnumber").orElseThrow());
    }

    @Test
    void getTestIntAttributeTest() {
        assertEquals(99, attributes.get("testint").orElseThrow());
    }

    @Test
    void getTestBoolAttributeTest() {
        assertEquals(true, attributes.get("testbool").orElseThrow());
    }

    @Test
    void getTestObjectAttributeTest() {
        assertEquals(Map.of("key1", "val1", "key2", 999.99), attributes.get("testobject").orElseThrow());
    }
}
