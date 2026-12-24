package kr.jamsuham.mod.core;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SseTest {
    private final List<String> got = new ArrayList<>();
    private final SseParser parser = new SseParser((name, data) -> got.add(name + "|" + data));

    private void feed(String text) {
        byte[] b = text.getBytes(UTF_8);
        parser.feed(b, 0, b.length);
    }

    @Test
    void oneEvent() {
        feed("event: status\ndata: {\"sid\":\"a\"}\n\n");
        assertEquals(List.of("status|{\"sid\":\"a\"}"), got);
    }

    @Test
    void notBeforeTheBlankLine() {
        feed("event: status\ndata: 1\n");
        assertEquals(List.of(), got);
        feed("\n");
        assertEquals(List.of("status|1"), got);
    }

    /** 한 바이트씩 와도 같다: 줄 가운데, 한글 한 글자 가운데에서 나뉜다 */
    @Test
    void splitAnywhere() {
        byte[] b = "event: entry\ndata: {\"name\":\"바다마을\"}\n\n".getBytes(UTF_8);
        for (byte x : b) parser.feed(new byte[] {x}, 0, 1);
        assertEquals(List.of("entry|{\"name\":\"바다마을\"}"), got);
    }

    @Test
    void severalEventsAtOnce() {
        feed("event: a\ndata: 1\n\nevent: b\ndata: 2\n\n");
        assertEquals(List.of("a|1", "b|2"), got);
    }

    @Test
    void crlfAndLoneCr() {
        feed("event: a\r\ndata: 1\r\n\r\n");
        feed("event: b\rdata: 2\r\r");
        assertEquals(List.of("a|1", "b|2"), got);
    }

    /** \r 과 \n 이 따로 와도 빈 줄이 하나 더 생기지 않는다 */
    @Test
    void crlfSplitBetween() {
        feed("event: a\r");
        feed("\ndata: 1\r");
        feed("\n\r");
        feed("\n");
        assertEquals(List.of("a|1"), got);
    }

    @Test
    void commentsAreSkipped() {
        feed(": ping\n\n: ping\n\nevent: a\n: 사이의 주석\ndata: 1\n\n");
        assertEquals(List.of("a|1"), got);
    }

    @Test
    void multipleDataLinesAreJoined() {
        feed("event: a\ndata: 첫 줄\ndata: 둘째 줄\ndata\n\n");
        assertEquals(List.of("a|첫 줄\n둘째 줄\n"), got);
    }

    @Test
    void onlyOneSpaceIsRemoved() {
        feed("event:a\ndata:  두 칸\n\n");
        assertEquals(List.of("a| 두 칸"), got);
    }

    @Test
    void otherFieldsAreIgnored() {
        feed("id: 7\nretry: 3000\n\nid: 8\nevent: a\nretry: 1\ndata: 1\n\n");
        assertEquals(List.of("a|1"), got);
    }

    /** data 가 없으면 소식이 아니고, 그 이름이 다음 소식으로 넘어가지도 않는다 */
    @Test
    void eventWithoutDataIsDropped() {
        feed("event: a\n\ndata: 1\n\n");
        assertEquals(List.of("message|1"), got);
    }

    /** 끝없이 큰 소식은 버리고 그다음 것부터 다시 읽는다 */
    @Test
    void tooBigEventIsDropped() {
        String half = "x".repeat(SseParser.MAX / 2 + 10);
        feed("event: big\ndata: " + half + "\ndata: " + half + "\n\n");
        feed("event: a\ndata: 1\n\n");
        assertEquals(List.of("a|1"), got);
    }

    @Test
    void tooLongLineIsDropped() {
        feed("event: big\ndata: ");
        for (int i = 0; i < 5; i++) feed("x".repeat(SseParser.MAX / 4));
        feed("\n\nevent: a\ndata: 1\n\n");
        assertEquals(List.of("a|1"), got);
    }
}
