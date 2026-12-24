package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 우리 서버 흉내. 요청을 쌓아 두고 시험이 하나씩 보고 답한다 */
final class FakeNet implements Net {
    final class Sent {
        final String line;
        final String token;
        final JsonObject body;
        final long timeoutMs;
        private final Consumer<Answer> done;

        private Sent(String line, String token, JsonObject body, long timeoutMs, Consumer<Answer> done) {
            this.line = line;
            this.token = token;
            this.body = body;
            this.timeoutMs = timeoutMs;
            this.done = done;
        }

        void ok() {
            ok("{ok:true}");
        }

        void ok(String json) {
            done.accept(new Answer(200, json(json)));
        }

        void refuse(int status, String json) {
            done.accept(new Answer(status, json(json)));
        }

        void noAnswer() {
            done.accept(new Answer(0, null));
        }

        @Override
        public String toString() {
            return line + " " + body;
        }
    }

    /** 열려 있는 소식 연결 하나 */
    final class Stream {
        final String path;
        final String token;
        private final Listener listener;
        boolean open = true;

        private Stream(String path, String token, Listener listener) {
            this.path = path;
            this.token = token;
            this.listener = listener;
        }

        void event(String name, String json) {
            listener.event(name, json(json).toString());
        }

        void raw(String name, String data) {
            listener.event(name, data);
        }

        void refuse(int status, String code) {
            open = false;
            listener.closed(new Answer(status, json("{error:" + code + ",message:'까닭'}")));
        }

        void drop() {
            open = false;
            listener.closed(new Answer(0, null));
        }
    }

    /** 아직 답하지 않은 요청 */
    final List<Sent> waiting = new ArrayList<>();
    /** 지금까지 연 소식 연결 (마지막이 지금 것) */
    final List<Stream> streams = new ArrayList<>();
    boolean closed;

    static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Override
    public void send(String method, String path, String token, JsonObject body, long timeoutMs, Consumer<Answer> done) {
        waiting.add(new Sent(method + " " + path, token, body, timeoutMs, done));
    }

    @Override
    public Runnable events(String path, String token, Listener listener) {
        Stream s = new Stream(path, token, listener);
        streams.add(s);
        return () -> s.open = false;
    }

    @Override
    public void close() {
        closed = true;
    }

    Stream stream() {
        return streams.isEmpty() ? null : streams.get(streams.size() - 1);
    }

    /** 게임을 켤 때마다 새로 만드는 번호 (소식 주소에 적혀 온다) */
    String run() {
        assertNotNull(stream(), "소식을 열지 않았다");
        return stream().path.substring(stream().path.indexOf("run=") + 4);
    }

    /** [line](예: "POST presence") 요청이 왔는지 보고 꺼낸다. [body] 안의 RUN 은 이 게임의 번호 */
    Sent take(String line, String body) {
        for (Sent s : waiting) {
            if (!s.line.equals(line)) continue;
            assertEquals(body == null ? null : json(body.replace("RUN", run())), s.body, line);
            waiting.remove(s);
            return s;
        }
        return fail(line + " 이 오지 않았다. 온 것: " + waiting);
    }

    /** 답하지 않은 요청이 없다 = 더 보낸 것이 없다 */
    void nothing() {
        assertEquals("[]", waiting.toString());
    }
}
