package kr.jamsuham.mod.core;

import static kr.jamsuham.mod.core.World.STEVE;
import static kr.jamsuham.mod.core.World.server;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 웹과 연결하고, 끊기고, 다시 붙는 것 */
class LinkTest {
    @TempDir
    Path dir;

    /** 소식이 끊기고 정확히 [ms] 뒤에 다시 붙는다 */
    private static void reconnectsAfter(World w, long ms) {
        int before = w.net.streams.size();
        w.pass(ms - 1);
        assertEquals(before, w.net.streams.size(), ms + "ms 보다 먼저 붙었다");
        w.pass(1);
        assertEquals(before + 1, w.net.streams.size(), ms + "ms 뒤에 붙지 않았다");
    }

    @Test
    void reconnectsLaterEachTime() {
        World w = World.online(dir);
        for (long ms : new long[] {1_000, 2_000, 5_000, 10_000, 30_000, 30_000, 30_000}) {
            w.net.stream().drop();
            w.run();
            assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
            reconnectsAfter(w, ms);
        }
        // 붙기만 한 것으로는 처음부터 세지 않고, hello 를 받아야 한다
        w.hello();
        w.net.stream().drop();
        w.run();
        reconnectsAfter(w, 1_000);
    }

    @Test
    void byeIsAClosedConnection() {
        World w = World.online(dir);
        FakeNet.Stream first = w.net.stream();
        w.event("bye", "{reason:restart}");
        assertFalse(first.open);
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        first.event("hello", "{member:{name:'늦게 온 것'}}");
        first.drop();
        w.run();
        assertEquals("홍길동", w.jamsu.state().member());
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        reconnectsAfter(w, 1_000);
    }

    // ------------------------------------------------------------ 토큰

    /** 웹에서 이 기기를 로그아웃시켰다 */
    @Test
    void goneTokenUnlinks() throws Exception {
        Files.writeString(dir.resolve("mod.json"), "{\"token\":\"tok\",\"later\":1,\"restore\":false}");
        World w = new World(dir, null);
        w.hello(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        w.event("bye", "{reason:logout}");
        w.pass(1_000);
        w.net.stream().refuse(401, "login_required");
        w.run();

        State s = w.jamsu.state();
        assertEquals(State.Link.NONE, s.link());
        assertNull(s.member());
        assertEquals(List.of(), s.servers());
        assertEquals(List.of("UNLINKED"), w.notices);
        assertEquals("{\"later\":1,\"restore\":false}", Files.readString(w.file));
        int streams = w.net.streams.size();
        w.pass(600_000);
        assertEquals(streams, w.net.streams.size(), "더 붙지 않는다");
        assertEquals(1, w.notices.size());
    }

    /** 한 컴퓨터의 다른 게임이 그새 새로 연결했다 */
    @Test
    void usesTheTokenAnotherGameSaved() throws Exception {
        World w = World.online(dir);
        new TokenFile(w.file).token("tok2");
        w.net.stream().refuse(401, "login_required");
        w.run();
        assertEquals("tok2", w.net.stream().token);
        assertEquals(2, w.net.streams.size());
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        assertEquals(List.of(), w.notices);

        w.net.stream().refuse(401, "login_required");
        w.run();
        assertEquals(State.Link.NONE, w.jamsu.state().link());
        assertNull(new TokenFile(w.file).token());
    }

    @Test
    void refusedRequestUnlinksToo() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        FakeNet.Stream stream = w.net.stream();
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.start("a", false, false, replies::add);
        w.run();
        w.net.take("POST servers/a/start", "{}").refuse(401, "{error:login_required,message:'다시 로그인해 주세요'}");
        w.run();
        assertEquals("login_required", replies.get(0).code());
        assertEquals(State.Link.NONE, w.jamsu.state().link());
        assertEquals(List.of("UNLINKED"), w.notices);
        assertFalse(stream.open);
        assertNull(new TokenFile(w.file).token());
    }

    /** 앞의 토큰으로 보낸 요청이 늦게 거절당해도 새 토큰은 지우지 않는다 */
    @Test
    void lateRefusalOfTheOldToken() throws Exception {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.jamsu.stop("a", null);
        w.run();
        FakeNet.Sent old = w.net.take("POST servers/a/stop", "{}");
        new TokenFile(w.file).token("tok2");
        w.net.stream().refuse(401, "login_required");
        w.run();
        w.hello();
        old.refuse(401, "{error:login_required}");
        w.run();
        assertEquals(State.Link.ONLINE, w.jamsu.state().link());
        assertEquals("tok2", new TokenFile(w.file).token());
    }

    /** 호텔 와이파이 같은 데서 우리 서버인 척 내주는 401 로 토큰을 버리지 않는다 */
    @Test
    void strange401IsJustUnreachable() {
        World w = World.online(dir);
        w.net.stream().refuse(401, "proxy");
        w.run();
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        assertEquals("tok", new TokenFile(w.file).token());
        reconnectsAfter(w, 1_000);
    }

    // ------------------------------------------------------------ 거절

    @Test
    void termsRequired() {
        World w = new World(dir, "tok");
        w.net.stream().refuse(403, "terms_required");
        w.run();
        assertEquals(State.Link.TERMS, w.jamsu.state().link());
        reconnectsAfter(w, 60_000);
        assertEquals(State.Link.TERMS, w.jamsu.state().link(), "다시 물어보는 동안 화면이 바뀌지 않는다");
        w.net.stream().refuse(403, "terms_required");
        w.run();
        reconnectsAfter(w, 60_000);
        w.hello();
        assertEquals(State.Link.ONLINE, w.jamsu.state().link());
    }

    @Test
    void tooManyGames() {
        World w = new World(dir, "tok");
        w.net.stream().refuse(429, "too_many");
        w.run();
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        reconnectsAfter(w, 60_000);
    }

    @Test
    void busyServerUsesTheUsualDelays() {
        World w = new World(dir, "tok");
        w.net.stream().refuse(503, "busy");
        w.run();
        reconnectsAfter(w, 1_000);
    }

    /** 무엇이든 누르면 기다리지 않고 바로 다시 붙어 본다 */
    @Test
    void anyActionReconnectsAtOnce() {
        World w = new World(dir, "tok");
        w.net.stream().refuse(403, "terms_required");
        w.run();
        w.jamsu.add("바다마을", "sea.example.kr", null);
        w.run();
        assertEquals(2, w.net.streams.size());
        w.jamsu.add("바다마을", "sea.example.kr", null);
        w.run();
        assertEquals(2, w.net.streams.size(), "붙는 중이면 또 붙지 않는다");
        // 앞에 걸어 둔 1분 뒤의 예약이 새 연결을 건드리지 않는다
        w.hello();
        w.pass(120_000);
        assertEquals(2, w.net.streams.size());
    }

    // ------------------------------------------------------------ 코드로 연결 · 끊기

    @ParameterizedTest
    @ValueSource(strings = {"K7PM-4XQD", " k7pm 4xqd ", "k7pm4xqd"})
    void linkWithCode(String typed) throws Exception {
        World w = new World(dir, null);
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.link(typed, replies::add);
        w.run();
        FakeNet.Sent claim = w.net.waiting.remove(0);
        assertEquals("POST link/claim", claim.line);
        assertNull(claim.token);
        assertEquals(FakeNet.json("{code:'K7PM4XQD',client:game,version:'26.4.1',os:Windows}"), claim.body);
        claim.ok("{ok:true,token:'new-token',member:{name:'홍길동'}}");
        w.run();

        assertEquals(List.of(Reply.of(null)), replies);
        assertEquals(List.of("LINKED 홍길동"), w.notices);
        assertEquals("{\"token\":\"new-token\"}", Files.readString(w.file));
        assertEquals("new-token", w.net.stream().token);
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        assertEquals("홍길동", w.jamsu.state().member());
        w.hello();
        assertEquals(State.Link.ONLINE, w.jamsu.state().link());
    }

    @Test
    void wrongCode() {
        World w = new World(dir, null);
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.link("AAAA-AAAA", replies::add);
        w.run();
        w.net.waiting.remove(0).refuse(400, "{error:bad_code,message:'코드가 맞지 않거나 시간이 지났습니다'}");
        w.run();
        assertEquals(List.of(Reply.<Void>failed("bad_code", "코드가 맞지 않거나 시간이 지났습니다")), replies);
        assertEquals(State.Link.NONE, w.jamsu.state().link());
        assertEquals(List.of(), w.notices);
        assertFalse(Files.exists(w.file));
    }

    /** 파일에 적지 못해도 이번에 켠 동안은 쓸 수 있다 */
    @Test
    void linkWithoutAWritableFile() throws Exception {
        Files.createDirectory(dir.resolve("mod.json"));
        Files.createFile(dir.resolve("mod.json").resolve("in the way"));
        World w = new World(dir, null);
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.link("K7PM-4XQD", replies::add);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:'new-token',member:{name:'홍길동'}}");
        w.run();
        assertEquals(List.of(Reply.of(null)), replies);
        assertEquals("new-token", w.net.stream().token);
        assertEquals(1, w.logs.size(), w.logs.toString());
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of(w.file), files.toList(), "토큰이 든 임시 파일을 남기지 않는다");
        }
    }

    @Test
    void unlink() throws Exception {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        FakeNet.Stream stream = w.net.stream();
        w.jamsu.unlink();
        w.run();
        assertEquals(State.Link.NONE, w.jamsu.state().link());
        assertEquals(List.of(), w.jamsu.state().servers());
        assertEquals("{}", Files.readString(w.file));
        assertFalse(stream.open);
        FakeNet.Sent logout = w.net.take("POST logout", null);
        assertEquals("tok", logout.token);

        // 우리 서버에 닿지 못했어도 끊은 것은 그대로다
        logout.noAnswer();
        w.pass(600_000);
        assertEquals(State.Link.NONE, w.jamsu.state().link());
        assertEquals(1, w.net.streams.size());
        assertEquals(List.of(), w.notices);
    }

    /** 이 컴퓨터의 다른 게임이 그새 새로 연결했으면 토큰이 둘이다. 둘 다 로그아웃시킨다 */
    @Test
    void unlinkEveryGameOnThisComputer() throws Exception {
        World w = World.online(dir);
        new TokenFile(w.file).token("tok2");
        w.jamsu.unlink();
        w.run();
        assertEquals("tok", w.net.take("POST logout", null).token);
        assertEquals("tok2", w.net.take("POST logout", null).token);
        assertNull(new TokenFile(w.file).token());
    }

    @Test
    void nothingToUnlink() {
        World w = new World(dir, null);
        w.jamsu.unlink();
        w.run();
        w.net.nothing();
    }

    /** 약관 때문에 1분을 기다리는 중에 새로 연결했다: 앞의 것을 버리고 바로, 처음부터 다시 */
    @Test
    void linkWhileWaiting() {
        World w = new World(dir, "tok");
        w.net.stream().drop();
        w.pass(1_000);
        w.net.stream().drop();
        w.pass(2_000);
        w.net.stream().refuse(403, "terms_required");
        w.run();
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:tok2,member:{name:'홍길동'}}");
        w.run();
        assertEquals("tok2", w.net.stream().token);
        w.net.stream().drop();
        w.run();
        reconnectsAfter(w, 1_000);
    }

    @Test
    void linkWhileLinked() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        FakeNet.Stream before = w.net.stream();
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:tok2,member:{name:'김철수'}}");
        w.run();
        assertFalse(before.open);
        assertEquals("tok2", w.net.stream().token);
        assertEquals(List.of(), w.jamsu.state().servers());
    }

    /** 끊은 뒤 다른 회원으로 연결했을 때 앞의 목록이 보이지 않는다 */
    @Test
    void linkAgainStartsEmpty() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        w.jamsu.stop("a", null);
        w.run();
        w.net.take("POST servers/a/stop", "{}").refuse(500, "{error:internal,message:'오류'}");
        w.run();
        assertEquals("오류", w.row("a").problem());
        w.jamsu.unlink();
        w.run();
        w.net.take("POST logout", null).ok();
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.take("POST link/claim", "{code:'K7PM4XQD',client:game,version:'26.4.1',os:Windows}").ok("{ok:true,token:other,member:{name:'김철수'}}");
        w.run();
        assertEquals("김철수", w.jamsu.state().member());
        assertEquals(List.of(), w.jamsu.state().servers());
        w.hello(server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        assertNull(w.row("a").problem());
    }

    @Test
    void tokenAndCodeAreNeverLogged() throws Exception {
        World w = new World(dir, null);
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:'한글 토큰 secret-1',member:{name:'홍길동'}}");
        w.run();
        assertEquals(State.Link.NONE, w.jamsu.state().link(), "쓸 수 없는 토큰");
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        Files.createDirectory(w.file);
        Files.createFile(w.file.resolve("in the way"));
        w.net.waiting.remove(0).ok("{ok:true,token:'secret-2',member:{name:'홍길동'}}");
        w.run();
        w.net.stream().raw("hello", "{\"secret-3");
        w.net.stream().refuse(401, "login_required");
        w.run();
        String logs = w.logs.toString();
        assertFalse(logs.contains("secret"), logs);
        assertFalse(logs.toUpperCase().contains("K7PM"), logs);
        assertTrue(logs.length() > 10, logs);
    }
}
