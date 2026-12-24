package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

class JsonTest {
    /** 모양이 다른 값은 없는 것으로 본다 */
    @Test
    void wrongShapesAreMissing() {
        JsonObject o = FakeNet.json("{text:'글',number:7,list:[1,null,{a:1}],nothing:null}");
        for (String key : List.of("number", "list", "nothing", "없는 것")) assertNull(Json.str(o, key), key);
        for (String key : List.of("text", "list", "nothing", "없는 것")) assertEquals(0, Json.num(o, key), key);
        for (String key : List.of("text", "number", "list", "nothing", "없는 것")) assertFalse(Json.flag(o, key), key);
        for (String key : List.of("text", "list", "nothing", "없는 것")) assertNull(Json.obj(o, key), key);
        for (String key : List.of("text", "nothing", "없는 것")) assertEquals(List.of(), Json.list(o, key), key);
        assertEquals(List.of(FakeNet.json("{a:1}")), Json.list(o, "list"));
        assertNull(Json.str(null, "text"));
        assertNull(Json.obj(null, "text"));
        assertEquals(List.of(), Json.list(null, "list"));
    }
}
