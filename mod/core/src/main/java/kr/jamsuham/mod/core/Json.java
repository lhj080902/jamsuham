package kr.jamsuham.mod.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;

/** 받은 JSON 에서 값 꺼내기. 없거나 모양이 다르면 null·0·false 로 본다 — 서버가 무엇을 보내도 모드가 멈추지 않게 */
final class Json {
    private Json() {}

    /** 객체가 아니면 null */
    static JsonObject parse(String text) {
        try {
            JsonElement e = JsonParser.parseString(text);
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            return null;
        }
    }

    static String str(JsonObject o, String key) {
        JsonPrimitive p = primitive(o, key);
        return p != null && p.isString() ? p.getAsString() : null;
    }

    /** 없으면 빈 글 */
    static String text(JsonObject o, String key) {
        String s = str(o, key);
        return s == null ? "" : s;
    }

    static long num(JsonObject o, String key) {
        JsonPrimitive p = primitive(o, key);
        return p != null && p.isNumber() ? p.getAsLong() : 0;
    }

    static boolean flag(JsonObject o, String key) {
        return flag(o, key, false);
    }

    static boolean flag(JsonObject o, String key, boolean missing) {
        JsonPrimitive p = primitive(o, key);
        return p != null && p.isBoolean() ? p.getAsBoolean() : missing;
    }

    static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    /** 배열 안의 객체들 */
    static List<JsonObject> list(JsonObject o, String key) {
        List<JsonObject> out = new ArrayList<>();
        JsonElement e = o == null ? null : o.get(key);
        if (e != null && e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) if (x.isJsonObject()) out.add(x.getAsJsonObject());
        return out;
    }

    private static JsonPrimitive primitive(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsJsonPrimitive() : null;
    }
}
