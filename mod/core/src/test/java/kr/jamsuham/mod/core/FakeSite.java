package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 진짜 HTTP 로 답하는 우리 서버 흉내. 요청마다 정해 둔 답을 한다 */
final class FakeSite implements AutoCloseable {
    interface Handler {
        void answer(HttpExchange ex) throws IOException;
    }

    /** 받은 요청 하나. [at] = 온 때 (nanoTime 의 ms) */
    record Got(String line, Headers headers, String body, long at) {}

    /** 열려 있는 소식 연결 하나 */
    final class Live {
        private final HttpExchange ex;

        private Live(HttpExchange ex) {
            this.ex = ex;
        }

        /** 끊긴 연결에 쓰면 오류가 난다 */
        void raw(String text) throws IOException {
            OutputStream out = ex.getResponseBody();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        void event(String name, String json) throws IOException {
            raw("event: " + name + "\ndata: " + FakeNet.json(json) + "\n\n");
        }

        /** 닫고, 닫은 때를 돌려준다 */
        long close() {
            long at = now();
            ex.close();
            return at;
        }
    }

    private final HttpServer http;
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private final Map<String, Handler> answers = new ConcurrentHashMap<>();
    final List<Got> got = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Live> lives = new LinkedBlockingQueue<>();

    FakeSite() throws IOException {
        http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        http.setExecutor(threads);
        http.createContext("/", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String line = ex.getRequestMethod() + " " + ex.getRequestURI();
            got.add(new Got(line, ex.getRequestHeaders(), body, now()));
            String known = line.replaceAll("\\?.*", "").replaceAll("/g[a-z0-9]{12}$", "/*");
            answers.getOrDefault(known, json(404, "{error:not_found,message:'없는 주소'}")).answer(ex);
        });
        http.start();
    }

    static long now() {
        return System.nanoTime() / 1_000_000;
    }

    URI uri() {
        return URI.create("http://127.0.0.1:" + http.getAddress().getPort());
    }

    /** [line] 은 "POST /api/presence" 처럼 (물음표 뒤는 빼고, 모드가 새로 만든 서버 번호는 *) */
    void on(String line, Handler answer) {
        answers.put(line, answer);
    }

    static Handler json(int status, String json) {
        return text(status, "application/json; charset=utf-8", FakeNet.json(json).toString());
    }

    static Handler text(int status, String type, String text) {
        return ex -> {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", type);
            ex.sendResponseHeaders(status, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        };
    }

    /** 끝내 답하지 않는다 */
    static Handler silent() {
        return ex -> { };
    }

    /** 소식을 열고 [servers] 가 든 hello 를 보낸다. 열린 것은 {@link #live} 로 꺼낸다 */
    Handler hello(String... servers) {
        return ex -> {
            ex.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
            ex.sendResponseHeaders(200, 0);
            Live live = new Live(ex);
            live.event("hello", "{serverTime:" + System.currentTimeMillis() + ",member:{id:m1,name:'홍길동'},ops:true,accounts:" + World.accounts()
                    + ",servers:[" + String.join(",", servers) + "],presence:[]}");
            lives.add(live);
        };
    }

    /** 다음 소식 연결이 열릴 때까지 기다린다 */
    Live live() throws InterruptedException {
        Live live = lives.poll(10, TimeUnit.SECONDS);
        assertNotNull(live, "소식 연결이 열리지 않았다");
        return live;
    }

    /** [line] 으로 시작하는 요청의 [n]번째(0부터)가 올 때까지 기다린다 */
    Got request(String line, int n) throws InterruptedException {
        for (long end = now() + 10_000; now() < end; Thread.sleep(5)) {
            List<Got> found = all(line);
            if (found.size() > n) return found.get(n);
        }
        throw new AssertionError(line + " " + (n + 1) + "번째가 오지 않았다. 온 것: " + got.stream().map(Got::line).toList());
    }

    List<Got> all(String line) {
        return got.stream().filter(g -> g.line.startsWith(line)).toList();
    }

    static JsonObject body(Got g) {
        return FakeNet.json(g.body);
    }

    @Override
    public void close() {
        http.stop(0);
        threads.shutdownNow();
    }
}
