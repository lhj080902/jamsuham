package kr.jamsuham.mod.core;

import static kr.jamsuham.mod.core.World.STEVE;
import static kr.jamsuham.mod.core.World.server;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * 진짜 스레드와 진짜 HTTP 로 붙여 본다. 기다리는 시간은 {@link Fast} 가 줄이고, 시험들은 한꺼번에 돈다.
 * 무엇을 언제 하는지는 다른 시험이 다 보았으므로, 여기서는 주고받는 것만 본다.
 */
@Timeout(30)
@Execution(ExecutionMode.CONCURRENT)
class ApiTest {
    /** 시간이 {@link #X} 배로 흐르는 진짜 일꾼. 더 빠르게 하면 컴퓨터가 잠깐 바쁠 때 10초 제한에 걸린다 */
    private static final class Fast implements Worker {
        static final int X = 10;
        private final Threads real = new Threads();

        @Override
        public long now() {
            return real.now() * X;
        }

        @Override
        public long clock() {
            return real.clock();
        }

        @Override
        public void run(Runnable task) {
            real.run(task);
        }

        @Override
        public void after(long ms, Runnable task) {
            real.after((ms + X - 1) / X, task);
        }

        @Override
        public void aside(Runnable task) {
            real.aside(task);
        }

        @Override
        public void close() {
            real.close();
        }
    }

    /** 넘겨받은 일을 그 자리에서 하는 게임 */
    private static final class Game implements GameHooks {
        final List<String> notices = new CopyOnWriteArrayList<>();
        final List<String> logs = new CopyOnWriteArrayList<>();

        @Override
        public void run(Runnable task) {
            task.run();
        }

        @Override
        public void changed() {
        }

        @Override
        public void leave(String serverName, boolean startedHere) {
        }

        @Override
        public void notice(Notice notice, String... values) {
            notices.add((notice + " " + String.join(" / ", values)).trim());
        }

        @Override
        public InetSocketAddress resolve(String address) {
            return null;
        }

        @Override
        public void log(String message, Throwable error) {
            logs.add(message + " " + error);
        }
    }

    @TempDir
    Path dir;

    private final Game game = new Game();
    private FakeSite site;
    private Path file;
    private Jamsu jamsu;

    /** 자바가 HTTP 를 처음 쓸 때 드는 1초쯤을 미리 치른다. 시험이 한꺼번에 시작해서, 안 그러면 10배 빠른 10초 제한에 걸린다 */
    @BeforeAll
    static void warmUp() throws Exception {
        try (FakeSite site = new FakeSite()) {
            HttpClient.newHttpClient().send(HttpRequest.newBuilder(site.uri()).build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @BeforeEach
    void open() throws IOException {
        site = new FakeSite();
        site.on("GET /api/events", site.hello());
        file = dir.resolve("mod.json");
    }

    @AfterEach
    void close() {
        if (jamsu != null) jamsu.close();
        site.close();
        for (String log : game.logs) assertTrue(!log.contains("tok") && !log.contains("K7PM"), log);
    }

    private Jamsu.Config config() {
        return new Jamsu.Config(site.uri(), file, "26.4.1", "1.0.0", "Windows");
    }

    private void start() {
        jamsu = new Jamsu(config(), () -> STEVE, game, new Fast());
    }

    /** 연결돼 있고 [servers] 가 목록에 있다 */
    private FakeSite.Live online(String... servers) throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", site.hello(servers));
        start();
        FakeSite.Live live = site.live();
        until(() -> jamsu.state().link() == State.Link.ONLINE);
        return live;
    }

    private static void until(BooleanSupplier ok) throws InterruptedException {
        for (long end = FakeSite.now() + 10_000; !ok.getAsBoolean(); Thread.sleep(5)) assertTrue(FakeSite.now() < end, "기다려도 되지 않는다");
    }

    /** [from] 부터 [to] 까지가 (줄이지 않은) [ms] 만큼인지. 바쁜 컴퓨터에서는 늦을 수 있어 넉넉히 본다 */
    private static void took(long ms, long from, long to) {
        long real = to - from;
        assertTrue(real >= ms / Fast.X - 50 && real < ms / Fast.X + 2_000, ms / Fast.X + "ms 여야 하는데 " + real + "ms");
    }

    /** 답 하나를 기다려 까닭을 본다 */
    private static Reply<Void> answer(Consumer<Consumer<Reply<Void>>> ask) throws InterruptedException {
        List<Reply<Void>> replies = new CopyOnWriteArrayList<>();
        ask.accept(replies::add);
        until(() -> !replies.isEmpty());
        return replies.get(0);
    }

    // ------------------------------------------------------------ 연결

    @Test
    void linksWithACode() throws Exception {
        site.on("POST /api/link/claim", FakeSite.json(200, "{ok:true,token:tok,member:{name:'홍길동'}}"));
        site.on("GET /api/events", site.hello(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true)));
        start();
        assertTrue(answer(done -> jamsu.link("k7pm-4xqd", done)).ok());

        FakeSite.Got claim = site.request("POST /api/link/claim", 0);
        assertEquals(FakeNet.json("{code:K7PM4XQD,client:game,version:'26.4.1',os:Windows}"), FakeSite.body(claim));
        assertEquals("1", claim.headers().getFirst("X-Jamsu"));
        assertEquals("jamsucraft-mod/1.0.0 (Minecraft 26.4.1)", claim.headers().getFirst("User-Agent"));
        assertTrue(claim.headers().getFirst("Content-Type").startsWith("application/json"));
        assertNull(claim.headers().getFirst("Authorization"));

        FakeSite.Got events = site.request("GET /api/events", 0);
        assertTrue(events.line().matches("GET /api/events\\?only=control&run=[A-Za-z0-9]{16}"), events.line());
        assertEquals("Bearer tok", events.headers().getFirst("Authorization"));
        assertEquals("1", events.headers().getFirst("X-Jamsu"));
        until(() -> jamsu.state().link() == State.Link.ONLINE);
        assertEquals("홍길동", jamsu.state().member());
        assertEquals("바다마을", jamsu.state().server("a").name());
        assertEquals(List.of("LINKED 홍길동"), game.notices);
    }

    @Test
    void wrongCode() throws Exception {
        site.on("POST /api/link/claim", FakeSite.json(400, "{error:bad_code,message:'코드가 맞지 않습니다'}"));
        start();
        assertEquals(Reply.<Void>failed("bad_code", "코드가 맞지 않습니다"), answer(done -> jamsu.link("K7PM-4XQD", done)));
    }

    @Test
    void newsArrivesOneByOne() throws Exception {
        FakeSite.Live live = online(server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        live.event("status", "{sid:a,on:true,status:" + World.status("ONLINE") + "}");
        until(() -> jamsu.state().server("a").phase() == State.Phase.ONLINE);
        assertEquals("글 ONLINE", jamsu.state().server("a").message());
        live.raw(": ping\n\nevent: status\nda");
        live.raw("ta: {\"sid\":\"a\",\"on\":false,\"status\":{\"state\":\"STOPPED\",\"message\":\"꺼짐\"}}\n\n");
        until(() -> jamsu.state().server("a").phase() == State.Phase.OFF);
        assertEquals("꺼짐", jamsu.state().server("a").message());
    }

    /** 웹에서 이 기기를 로그아웃시켰다 */
    @Test
    void goneTokenIsDeleted() throws Exception {
        FakeSite.Live live = online();
        site.on("GET /api/events", FakeSite.json(401, "{error:login_required,message:'다시 로그인해 주세요'}"));
        live.event("bye", "{reason:logout}");
        until(() -> jamsu.state().link() == State.Link.NONE);
        until(() -> new TokenFile(file).token() == null);
        assertEquals(List.of("UNLINKED"), game.notices);
    }

    /** 약관에 동의하고 오면 1분 안에 저절로 붙는다 */
    @Test
    void termsAreAskedAgainEveryMinute() throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", FakeSite.json(403, "{error:terms_required,message:'약관'}"));
        start();
        until(() -> jamsu.state().link() == State.Link.TERMS);
        site.on("GET /api/events", site.hello());
        took(60_000, site.request("GET /api/events", 0).at(), site.request("GET /api/events", 1).at());
        until(() -> jamsu.state().link() == State.Link.ONLINE);
    }

    /** 켜 둔 게임이 너무 많다 */
    @Test
    void tooManyIsAskedAgainAfterAMinute() throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", FakeSite.json(429, "{error:too_many,message:'너무 많습니다'}"));
        start();
        took(60_000, site.request("GET /api/events", 0).at(), site.request("GET /api/events", 1).at());
        assertEquals(State.Link.CONNECTING, jamsu.state().link());
    }

    @Test
    void reconnects() throws Exception {
        long closed = online().close();
        // hello 까지 받으면 처음부터 다시 세므로 거절만 한다
        site.on("GET /api/events", FakeSite.json(503, "{error:busy,message:'바쁩니다'}"));
        long[] waits = {1_000, 2_000, 5_000, 10_000, 30_000};
        for (int i = 0; i < waits.length; i++) {
            long at = site.request("GET /api/events", i + 1).at();
            took(waits[i], closed, at);
            closed = at;
        }
    }

    /** 말없이 죽은 연결 (공유기가 끊었거나 컴퓨터가 잠들었다 깼다) */
    @Test
    void silentStreamIsDropped() throws Exception {
        FakeSite.Live live = online();
        Thread.sleep(20_000 / Fast.X);
        long last = FakeSite.now();
        live.raw(": ping\n\n");
        long next = site.request("GET /api/events", 1).at();
        took(40_000 + 1_000, last, next);
    }

    /** 붙기는 했는데 받아 준다는 말이 없다 */
    @Test
    void streamThatNeverOpens() throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", FakeSite.silent());
        start();
        // 첫 번째는 준비하는 시간이 섞인다
        took(10_000 + 2_000, site.request("GET /api/events", 1).at(), site.request("GET /api/events", 2).at());
    }

    /** 200 이지만 소식이 아닌 것: 와이파이 로그인 쪽 등 */
    @Test
    void notAStream() throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", FakeSite.text(200, "text/html", "<html>로그인</html>"));
        start();
        site.request("GET /api/events", 1);
        assertEquals(State.Link.CONNECTING, jamsu.state().link());
        assertEquals("tok", new TokenFile(file).token());
    }

    /** 연결을 끊으면 소식 연결도 정말로 닫힌다 (회원마다 8개까지라 남겨 두면 안 된다) */
    @Test
    void unlinkClosesTheConnection() throws Exception {
        FakeSite.Live live = online();
        site.on("POST /api/logout", FakeSite.json(200, "{ok:true}"));
        jamsu.unlink();
        assertEquals("Bearer tok", site.request("POST /api/logout", 0).headers().getFirst("Authorization"));
        hungUp(live);
    }

    @Test
    void closeClosesTheConnection() throws Exception {
        FakeSite.Live live = online();
        jamsu.close();
        hungUp(live);
    }

    /** 닫힌 연결에는 쓸 수 없다 */
    private static void hungUp(FakeSite.Live live) throws InterruptedException {
        until(() -> {
            try {
                live.raw(": ping\n\n");
                return false;
            } catch (IOException e) {
                return true;
            }
        });
    }

    // ------------------------------------------------------------ 요청

    @Test
    void presenceIsRepeated() throws Exception {
        FakeSite.Live live = online(server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        site.on("POST /api/presence", FakeSite.json(200, "{ok:true,took:false,leave:false}"));
        Joining j = jamsu.join("sea.example.kr", null);
        assertEquals(Joining.Step.GO, j.step());
        j.entered();
        FakeSite.Got first = site.request("POST /api/presence", 0);
        String run = site.request("GET /api/events", 0).line().replaceAll(".*run=", "");
        assertEquals(FakeNet.json("{run:" + run + ",playing:a}"), FakeSite.body(first));
        // 조용하면 새로 붙고, 새로 붙으면 바로 다시 알린다
        for (; site.all("POST /api/presence").size() < 2; Thread.sleep(100)) live.raw(": ping\n\n");
        FakeSite.Got second = site.request("POST /api/presence", 1);
        assertEquals(FakeSite.body(first), FakeSite.body(second));
        took(60_000, first.at(), second.at());
    }

    @Test
    void operatorRequest() throws Exception {
        online();
        site.on("GET /api/admin/members", FakeSite.json(200, "{ok:true,members:[{id:m9,name:'김철수',accounts:[],active:true,until:null,forever:true,sessions:2,suspended:false}]}"));
        List<Reply<List<Operator.Member>>> replies = new CopyOnWriteArrayList<>();
        jamsu.operator().members("김철수", false, replies::add);
        until(() -> !replies.isEmpty());
        assertEquals("김철수", replies.get(0).value().get(0).name());
        FakeSite.Got got = site.request("GET /api/admin/members", 0);
        assertEquals("GET /api/admin/members?q=%EA%B9%80%EC%B2%A0%EC%88%98", got.line());
        assertEquals("Bearer tok", got.headers().getFirst("Authorization"));
    }

    @Test
    void addServer() throws Exception {
        online();
        site.on("PUT /api/servers/*", FakeSite.json(200, "{ok:true}"));
        assertTrue(answer(done -> jamsu.add("바다마을", "sea.example.kr", done)).ok());
        FakeSite.Got put = site.request("PUT /api/servers/g", 0);
        JsonObject expected = FakeNet.json("{name:'바다마을',address:'sea.example.kr',account:'" + STEVE + "'}");
        assertEquals(expected, FakeSite.body(put));
    }

    /** 답을 받은 요청은 시간 제한이 지나도 또 답하지 않는다 */
    @Test
    void answersOnlyOnce() throws Exception {
        online(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        site.on("POST /api/servers/a/stop", FakeSite.json(200, "{ok:true}"));
        List<Reply<Void>> replies = new CopyOnWriteArrayList<>();
        jamsu.stop("a", replies::add);
        until(() -> !replies.isEmpty());
        Thread.sleep(12_000 / Fast.X);
        assertEquals(1, replies.size());
    }

    // ------------------------------------------------------------ 이상한 답

    private Reply<Void> stop(FakeSite.Handler answer) throws Exception {
        online(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        site.on("POST /api/servers/a/stop", answer);
        return answer(done -> jamsu.stop("a", done));
    }

    private static final Reply<Void> NO_ANSWER = Reply.failed(Reply.NO_ANSWER, null);

    @Test
    void refusal() throws Exception {
        assertEquals(new Reply<Void>(null, "in_use", "게임 중입니다", "게임 · 26.4.1 (Windows)", false, true),
                stop(FakeSite.json(409, "{error:in_use,message:'게임 중입니다',label:'게임 · 26.4.1 (Windows)',canForce:false,canTake:true}")));
    }

    /** 우리 서버 앞단이 대신 답한 것 */
    @Test
    void badGateway() throws Exception {
        assertEquals(NO_ANSWER, stop(FakeSite.text(502, "text/html", "<html>502 Bad Gateway</html>")));
    }

    /** 다른 곳으로 가라는 답을 따라가면 토큰이 그곳으로 간다 */
    @Test
    void redirectIsNotFollowed() throws Exception {
        site.on("POST /elsewhere", FakeSite.json(200, "{ok:true}"));
        site.on("GET /elsewhere", FakeSite.json(200, "{ok:true}"));
        assertEquals(NO_ANSWER, stop(ex -> {
            ex.getResponseHeaders().set("Location", "/elsewhere");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        }));
        assertEquals(List.of(), site.got.stream().filter(g -> g.line().contains("elsewhere")).toList());
    }

    @Test
    void tooBigAnswerIsCut() throws Exception {
        assertEquals(NO_ANSWER, stop(FakeSite.text(200, "application/json", "{\"ok\":true,\"x\":\"" + "x".repeat(2 * 1024 * 1024) + "\"}")));
    }

    @Test
    void neverAnswers() throws Exception {
        long from = FakeSite.now();
        assertEquals(NO_ANSWER, stop(FakeSite.silent()));
        assertTrue(FakeSite.now() - from >= 10_000 / Fast.X, "10초는 기다린다");
    }

    @Test
    void unreachable() throws Exception {
        online(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        site.close();
        assertEquals(NO_ANSWER, answer(done -> jamsu.stop("a", done)));
        until(() -> jamsu.state().link() == State.Link.CONNECTING);
        assertEquals("바다마을", jamsu.state().server("a").name());
    }

    // ------------------------------------------------------------ 게임을 끌 때 (줄이지 않은 시간으로)

    /** 이어받아 들어가 있다가 게임을 끈다. 게임 쪽은 나왔다고 하고 바로 닫는다 */
    private long quit(Joining j) {
        long from = FakeSite.now();
        j.left(LeaveReason.BY_HAND);
        jamsu.close();
        return FakeSite.now() - from;
    }

    /** 이어받아 들어가 있다 */
    private Joining inside() throws Exception {
        Files.writeString(file, "{\"token\":\"tok\"}");
        site.on("GET /api/events", site.hello(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true)));
        site.on("POST /api/servers/a/stop", FakeSite.json(200, "{ok:true}"));
        site.on("POST /api/presence", FakeSite.json(200, "{ok:true,took:true,leave:false}"));
        site.on("POST /api/servers/a/start", FakeSite.json(200, "{ok:true}"));
        jamsu = new Jamsu(config(), () -> STEVE, game);
        FakeSite.Live live = site.live();
        until(() -> jamsu.state().link() == State.Link.ONLINE);
        Joining j = jamsu.join("sea.example.kr", null);
        assertEquals(Joining.Step.STOPPING, j.step());
        site.request("POST /api/servers/a/stop", 0);
        live.event("status", "{sid:a,on:false,status:" + World.status("STOPPED") + "}");
        until(() -> j.step() == Joining.Step.GO);
        j.entered();
        until(() -> game.notices.contains("TOOK 바다마을"));
        site.request("POST /api/presence", 0);
        // 답을 받고 나서
        Thread.sleep(100);
        return j;
    }

    @Test
    void closeRestoresTheAfk() throws Exception {
        assertTrue(quit(inside()) < 1_000, "답이 오면 더 기다리지 않는다");
        List<String> lines = new ArrayList<>();
        for (FakeSite.Got g : site.got) if (g.line().startsWith("POST")) lines.add(g.line() + (g.line().endsWith("presence") ? " " + FakeSite.body(g).get("playing") : ""));
        assertEquals(List.of("POST /api/servers/a/stop", "POST /api/presence \"a\"", "POST /api/presence null", "POST /api/servers/a/start"), lines);
        jamsu.close();
        assertEquals(Joining.Step.GO, jamsu.join("sea.example.kr", null).step());
    }

    /** 우리 서버가 답하지 않아도 게임은 3초 안에 꺼진다 */
    @Test
    void closeTakesThreeSecondsAtMost() throws Exception {
        Joining j = inside();
        site.on("POST /api/presence", FakeSite.silent());
        site.on("POST /api/servers/a/start", FakeSite.silent());
        long took = quit(j);
        assertTrue(took >= 2_500 && took < 4_000, took + "ms");
        assertEquals(1, site.all("POST /api/servers/a/start").size(), "나왔다는 답이 없어도 1.5초 뒤에는 켜 달라고 한다");
    }
}
