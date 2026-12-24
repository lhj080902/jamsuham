package kr.jamsuham.mod.core;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;

/** 실시간 소식(SSE)을 온 만큼씩 읽는다. 줄이 다 온 뒤에 글자로 바꾸므로 줄이나 한글 한 글자의 가운데에서 나뉘어 와도 된다 */
final class SseParser {
    /** 소식 하나의 크기 한도. 넘는 것은 통째로 버린다 */
    static final int MAX = 2 * 1024 * 1024;

    private final BiConsumer<String, String> out;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private final StringBuilder data = new StringBuilder();
    private String event = "";
    private boolean hasData;
    private boolean tooBig;
    /** 바로 앞이 \r 이었다 — 뒤따르는 \n 은 같은 줄바꿈이다 */
    private boolean cr;

    /** @param out 소식 하나마다 (이름, data) */
    SseParser(BiConsumer<String, String> out) {
        this.out = out;
    }

    void feed(byte[] b, int from, int length) {
        for (int i = from; i < from + length; i++) {
            byte c = b[i];
            boolean sameBreak = c == '\n' && cr;
            cr = c == '\r';
            if (sameBreak) continue;
            if (c == '\r' || c == '\n') {
                line(line.toString(StandardCharsets.UTF_8));
                line.reset();
            } else if (line.size() + data.length() < MAX) {
                line.write(c);
            } else {
                tooBig = true;
            }
        }
    }

    private void line(String s) {
        if (s.isEmpty()) {
            if (hasData && !tooBig) out.accept(event.isEmpty() ? "message" : event, data.toString());
            event = "";
            data.setLength(0);
            hasData = false;
            tooBig = false;
            return;
        }
        int colon = s.indexOf(':');
        String field = colon < 0 ? s : s.substring(0, colon);
        String value = colon < 0 ? "" : s.substring(s.startsWith(" ", colon + 1) ? colon + 2 : colon + 1);
        if (field.equals("event")) {
            event = value;
        } else if (field.equals("data")) {
            if (hasData) data.append('\n');
            hasData = true;
            data.append(value);
        }
    }
}
