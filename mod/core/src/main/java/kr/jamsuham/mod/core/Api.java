package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** 진짜 HTTP. 일꾼 스레드에서 부르고, 답은 통신 스레드에서 온다 */
final class Api implements Net {
    /** 답 하나의 크기 한도 */
    private static final int MAX = 2 * 1024 * 1024;
    private static final Duration CONNECT = Duration.ofSeconds(5);
    /** 소식 연결을 받아 주기를 기다리는 시간 */
    private static final long OPEN_MS = 10_000;
    /** 우리 서버는 15초마다 무엇이든 보낸다. 이만큼 조용하면 말없이 죽은 연결이다 */
    private static final long SILENCE_MS = 40_000;
    private static final Answer UNREACHABLE = new Answer(0, null);

    private final Worker worker;
    private final String root;
    private final String agent;
    private final Set<Call> calls = ConcurrentHashMap.newKeySet();
    /** 만드는 데 시간이 걸려서 게임 스레드가 아니라 처음 쓸 때 일꾼 스레드에서 만든다 */
    private HttpClient client;

    Api(Jamsu.Config config, Worker worker) {
        this.worker = worker;
        root = config.server() + "/api/";
        // 머리글에 넣을 수 없는 글자가 버전에 있으면 요청이 모두 실패한다
        agent = ("jamsucraft-mod/" + config.modVersion() + " (Minecraft " + config.gameVersion() + ")").replaceAll("[^ -~]", "?");
    }

    @Override
    public void send(String method, String path, String token, JsonObject body, long timeoutMs, Consumer<Answer> done) {
        Call call = new Call(null, done);
        call.open(method, path, token, body);
        worker.after(timeoutMs, () -> call.end(UNREACHABLE));
    }

    @Override
    public Runnable events(String path, String token, Listener listener) {
        Call call = new Call(new SseParser(listener::event), listener::closed);
        call.open("GET", path, token, null);
        call.watch();
        return call::cancel;
    }

    @Override
    public void close() {
        for (Call c : calls) c.cancel();
    }

    /**
     * 주고받기 하나. 답이 다 오기·끊김·시간 초과·그만두기 가운데 먼저 온 것으로 한 번만 끝난다.
     * 시간은 직접 잰다 — {@link HttpRequest} 의 시간 제한은 자바 버전에 따라 답을 받는 시간까지 재기도 하고 아니기도 하다.
     */
    private final class Call {
        /** 실시간 소식이면 읽는 것, 아니면 null */
        private final SseParser news;
        private final Consumer<Answer> done;
        private final AtomicBoolean over = new AtomicBoolean();
        private final ByteArrayOutputStream body = new ByteArrayOutputStream();
        private boolean tooBig;
        private volatile CompletableFuture<?> exchange;
        /** 소식이 열렸다 */
        private volatile boolean live;
        /** 마지막으로 무엇이든 받은 때 */
        private volatile long heardAt = worker.now();

        Call(SseParser news, Consumer<Answer> done) {
            this.news = news;
            this.done = done;
        }

        void open(String method, String path, String token, JsonObject json) {
            if (client == null) client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT)
                    .followRedirects(HttpClient.Redirect.NEVER).build();
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(root + path)).header("User-Agent", agent).header("X-Jamsu", "1");
            if (token != null) request.header("Authorization", "Bearer " + token);
            if (json != null) request.header("Content-Type", "application/json; charset=utf-8");
            request.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.toString()));
            calls.add(this);
            exchange = client.sendAsync(request.build(), this::receive);
            exchange.whenComplete((r, error) -> end(error != null || live ? UNREACHABLE : answer(((HttpResponse<?>) r).statusCode())));
        }

        private HttpResponse.BodySubscriber<Void> receive(HttpResponse.ResponseInfo info) {
            live = news != null && info.statusCode() == 200 && info.headers().firstValue("Content-Type").orElse("").startsWith("text/event-stream");
            return HttpResponse.BodySubscribers.ofByteArrayConsumer(this::receive);
        }

        private void receive(Optional<byte[]> part) {
            if (part.isEmpty() || over.get()) return;
            byte[] b = part.get();
            heardAt = worker.now();
            if (live) news.feed(b, 0, b.length);
            else if (body.size() + b.length <= MAX) body.writeBytes(b);
            else tooBig = true;
        }

        private Answer answer(int status) {
            return new Answer(status, tooBig ? null : Json.parse(body.toString(StandardCharsets.UTF_8)));
        }

        /** 조용해진 소식 연결을 끊는다 */
        void watch() {
            if (over.get()) return;
            long left = heardAt + (live ? SILENCE_MS : OPEN_MS) - worker.now();
            if (left > 0) worker.after(left, this::watch);
            else end(UNREACHABLE);
        }

        void end(Answer answer) {
            if (cancel()) done.accept(answer);
        }

        /** 그만둔다. 이미 끝났으면 false */
        boolean cancel() {
            if (!over.compareAndSet(false, true)) return false;
            calls.remove(this);
            if (exchange != null) exchange.cancel(true);
            return true;
        }
    }
}
