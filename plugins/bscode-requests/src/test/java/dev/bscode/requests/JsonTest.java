package dev.bscode.requests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class JsonTest {

    @Test
    void indentsObjectsAndArraysKeepingValuesAsWritten() {
        assertEquals("""
                {
                  "a": 1.50,
                  "b": [
                    true,
                    null
                  ],
                  "c": {},
                  "d": []
                }""", Json.pretty("{\"a\":1.50,\"b\":[true, null],\"c\":{ },\"d\":[]}"));
    }

    @Test
    void leavesStringsAlone() {
        assertEquals("""
                {
                  "x": "a,{b}:[c] \\"q\\" \\\\"
                }""", Json.pretty("{\"x\":\"a,{b}:[c] \\\"q\\\" \\\\\"}"));
    }

    @Test
    void answersNullForWhatIsNotJson() {
        assertNull(Json.pretty("hello"));
        assertNull(Json.pretty("\"just a string\""));
        assertNull(Json.pretty("{\"a\":1"));
        assertNull(Json.pretty("{\"a\":1]"));
        assertNull(Json.pretty("{\"a\":\"open}"));
        assertNull(Json.pretty("{} {}"));
        assertNull(Json.pretty("[1] x"));
        assertNull(Json.pretty(""));
        assertNull(Json.pretty(null));
    }
}
