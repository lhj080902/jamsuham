package kr.jamsuham.mod.core;

import static kr.jamsuham.mod.core.World.ALEX;
import static kr.jamsuham.mod.core.World.STEVE;
import static kr.jamsuham.mod.core.World.hold;
import static kr.jamsuham.mod.core.World.server;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 소식이 올 때마다 화면이 그릴 값이 어떻게 바뀌는지 */
class StateTest {
    @TempDir
    Path dir;

    private static List<String> ids(State s) {
        return s.servers().stream().map(State.Server::id).toList();
    }

    // ------------------------------------------------------------ 연결

    @Test
    void notLinked() {
        World w = new World(dir, null);
        State s = w.jamsu.state();
        assertEquals(State.Link.NONE, s.link());
        assertNull(s.member());
        assertEquals(List.of(), s.servers());
        assertEquals(List.of(), s.accounts());
        assertEquals(State.License.NONE, s.license());
        assertFalse(s.gameAccount());
        assertNull(s.current());
        assertTrue(s.restore());
        assertEquals(List.of(), w.net.streams, "토큰이 없으면 우리 서버에 붙지 않는다");
        assertEquals("https://jamsucraft.example", w.jamsu.webUrl());
    }

    @Test
    void connectingUntilHello() {
        World w = new World(dir, "tok");
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        assertEquals("tok", w.net.stream().token);
        assertTrue(w.net.stream().path.matches("events\\?only=control&run=[A-Za-z0-9]{16}"), w.net.stream().path);

        w.hello();
        assertEquals(State.Link.ONLINE, w.jamsu.state().link());
        assertEquals(1, w.net.streams.size());
    }

    /** 켤 때마다 다른 번호 — 한 PC 에서 게임 둘을 켜도 섞이지 않게 */
    @Test
    void runDiffersPerGame() {
        assertFalse(new World(dir, "tok").net.run().equals(new World(dir, "tok").net.run()));
    }

    @Test
    void helloFillsEverything() {
        World w = new World(dir, "tok");
        w.helloWith(",admin:true,ops:true,pendingDeposits:2",
                server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true),
                server("b", "", "forest.example.kr", ALEX, "IDLE", false),
                server("c", "계정 없음", "none.example.kr", null, "STOPPED", false));
        State s = w.jamsu.state();
        assertEquals("홍길동", s.member());
        assertTrue(s.staff());
        assertTrue(s.ops());
        assertEquals(2, s.pendingDeposits());
        assertEquals(List.of(new State.Account(STEVE.toString(), "Steve"), new State.Account(ALEX.toString(), "Alex")), s.accounts());
        assertTrue(s.gameAccount());
        assertEquals(new State.License(true, 1_900_000_000_000L, false, null, 2, false), s.license());
        assertEquals(List.of("a", "b", "c"), ids(s));
        assertEquals(1, s.running());

        assertEquals(new State.Server("a", "바다마을", "sea.example.kr", "Steve", true, State.Phase.ONLINE, true, "글 ONLINE",
                0, 0, false, null, false, false, null), s.server("a"));
        State.Server b = s.server("b");
        assertEquals("Alex", b.accountName());
        assertFalse(b.mine());
        assertEquals("forest.example.kr", b.title());
        assertNull(s.server("c").accountName());
        assertFalse(s.server("c").mine());
    }

    /** 끝이 없거나 정지된 이용권 */
    @Test
    void licenseWithoutEnd() {
        World w = World.online(dir);
        w.event("license", "{active:true,source:license,until:null,forever:true,sessions:3,reason:null,limit:3}");
        assertEquals(new State.License(true, 0, true, null, 3, false), w.jamsu.state().license());
        w.event("license", "{active:false,source:suspended,until:null,forever:false,sessions:0,reason:'규칙 위반',limit:0}");
        assertEquals(new State.License(false, 0, false, "규칙 위반", 0, true), w.jamsu.state().license());
        w.event("license", "{active:false,source:none,until:1700000000000,forever:false,sessions:2,reason:null,limit:0}");
        assertEquals(new State.License(false, 1_700_000_000_000L, false, null, 0, false), w.jamsu.state().license());
    }

    /** 끊겨도 마지막으로 받은 목록은 그대로 보인다 */
    @Test
    void keepsLastListWhileReconnecting() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        w.net.stream().drop();
        w.run();
        assertEquals(State.Link.CONNECTING, w.jamsu.state().link());
        assertEquals("홍길동", w.jamsu.state().member());
        assertEquals(List.of("a"), ids(w.jamsu.state()));

        // 끊긴 사이에 a 가 지워지고 b 가 생겼다
        w.hello(server("b", "숲마을", "forest.example.kr", ALEX, "IDLE", false));
        assertEquals(List.of("b"), ids(w.jamsu.state()));
    }

    /** 계정 번호를 적는 모양이 달라도(대시·대문자) 같은 계정이다 */
    @Test
    void uuidShapeDoesNotMatter() {
        World w = new World(dir, "tok");
        w.account = UUID.fromString("abcdefab-cdef-4abc-8def-abcdefabcdef");
        w.net.stream().event("hello", "{accounts:[{uuid:'ABCDEFAB-CDEF-4ABC-8DEF-ABCDEFABCDEF',name:Bob}],servers:["
                + "{id:a,name:A,address:'a.example.kr',account:'ABCDEFABCDEF4ABC8DEFABCDEFABCDEF',on:false,status:{state:IDLE,message:''}}]}");
        w.run();
        assertTrue(w.jamsu.state().gameAccount());
        assertTrue(w.row("a").mine());
        assertEquals("Bob", w.row("a").accountName());
    }

    // ------------------------------------------------------------ 목록

    @ParameterizedTest
    @CsvSource({
        "IDLE, false, OFF", "STOPPED, false, OFF", "PREPARING, true, CONNECTING", "CONNECTING, true, CONNECTING", "ONLINE, true, ONLINE",
        "WAITING_RECONNECT, true, WAITING",
        // 자리를 기다리거나 서버가 다시 켜져 이어 가려는 것: 상태는 멈춤인데 켜 두었다
        "IDLE, true, WAITING", "STOPPED, true, WAITING",
        // 끊는 중
        "ONLINE, false, ONLINE",
        "SOMETHING_NEW, false, OFF",
    })
    void phases(String state, boolean on, State.Phase phase) {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.status("a", state, on);
        assertEquals(phase, w.row("a").phase());
        assertEquals(on, w.row("a").on());
        assertEquals("글 " + state, w.row("a").message());
    }

    /** 우리 서버의 시계가 이 컴퓨터보다 1시간 빠르다: 지난 시간·남은 시간은 고치고, 이용 기간의 날짜는 그대로 둔다 */
    @Test
    void clockDifference() {
        World w = new World(dir, "tok");
        long now = w.worker.clock();
        long hour = 3_600_000;
        w.net.stream().event("hello", "{serverTime:" + (now + hour) + ",member:{name:'홍길동'},accounts:" + World.accounts()
                + ",license:{active:true,until:1900000000000,forever:false,limit:2},presence:[],servers:["
                + "{id:a,name:A,address:'a.example.kr',on:true,status:{state:ONLINE,message:'',onlineSinceMs:" + (now + hour - 60_000) + "}},"
                + "{id:b,name:B,address:'b.example.kr',on:true,status:{state:WAITING_RECONNECT,message:'',nextAttemptAtMs:" + (now + hour + 5_000) + "}}]}");
        w.run();
        assertEquals(now - 60_000, w.row("a").onlineSince());
        assertEquals(0, w.row("a").nextAttemptAt());
        assertEquals(now + 5_000, w.row("b").nextAttemptAt());
        assertEquals(1_900_000_000_000L, w.jamsu.state().license().until());

        w.event("status", "{sid:a,on:true,status:{state:ONLINE,message:'',onlineSinceMs:" + (now + hour + 2_000) + "}}");
        assertEquals(now + 2_000, w.row("a").onlineSince());
    }

    @Test
    void entryAddsReplacesRemoves() {
        World w = World.online(dir,
                server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false), server("b", "숲마을", "forest.example.kr", ALEX, "IDLE", false));
        w.event("entry", "{server:" + server("a", "바다마을 2", "sea2.example.kr", ALEX, "IDLE", false) + "}");
        w.event("entry", "{server:" + server("c", "새 서버", "new.example.kr", STEVE, "IDLE", false) + "}");
        assertEquals(List.of("a", "b", "c"), ids(w.jamsu.state()), "고친 것은 제자리에, 새것은 끝에");
        assertEquals("바다마을 2", w.row("a").name());
        assertEquals("sea2.example.kr", w.row("a").address());
        assertFalse(w.row("a").mine());

        w.event("entryRemoved", "{id:b}");
        assertEquals(List.of("a", "c"), ids(w.jamsu.state()));
    }

    /** 앱이나 다른 컴퓨터의 게임이 들어가 있으면 그 이름 */
    @Test
    void presenceShowsElsewhere() {
        World w = World.online(dir,
                server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false), server("b", "숲마을", "Forest.example.kr:25565", ALEX, "IDLE", false));
        w.presence(hold("app", "앱 · SM-S911N", null, "FOREST.example.kr", ALEX), hold("game", "게임 · 26.4.1 (Windows)", "a", "before.example.kr", STEVE));
        assertEquals("게임 · 26.4.1 (Windows)", w.row("a").elsewhere(), "서버 id 가 같으면 들어간 뒤에 주소를 고쳤어도 그 서버다");
        assertTrue(w.row("a").elsewhereGame());
        assertEquals("앱 · SM-S911N", w.row("b").elsewhere(), "서버 id 가 없으면 주소와 계정으로 찾는다");
        assertFalse(w.row("b").elsewhereGame());

        w.presence();
        assertNull(w.row("a").elsewhere());
        assertNull(w.row("b").elsewhere());
    }

    /** 폰이 하고 있는 잠수도 서버는 켜진 잠수로 알려 준다 → 화면에는 "폰에서 잠수 중" 으로 */
    @Test
    void phoneAfkIsToldApart() {
        World w = World.online(dir,
                server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true), server("b", "숲마을", "forest.example.kr", ALEX, "IDLE", false));
        assertFalse(w.row("a").onPhone(), "클라우드 잠수");
        assertEquals(1, w.jamsu.state().inCloud());
        w.presence(hold("app", "앱 · SM-S911N", "a", "sea.example.kr", STEVE), hold("app", "앱 · SM-S911N", "b", "forest.example.kr", ALEX));
        assertTrue(w.row("a").onPhone());
        assertEquals(1, w.jamsu.state().running(), "단추의 켜 둔 수에는 셈");
        assertEquals(0, w.jamsu.state().inCloud(), "이용권의 동시 수에는 안 셈");
        assertFalse(w.row("b").onPhone(), "켜졌다는 소식이 아직이면 '접속 중' 까지만");
        w.presence(hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE));
        assertFalse(w.row("a").onPhone(), "다른 컴퓨터의 게임");
    }

    /** 게임을 켰을 때 이미 들어가 있는 것 */
    @Test
    void helloShowsElsewhere() {
        World w = new World(dir, "tok");
        w.net.stream().event("hello", "{accounts:" + World.accounts() + ",servers:[" + server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false)
                + "],presence:[" + hold("app", "앱 · SM-S911N", null, "sea.example.kr", STEVE) + "]}");
        w.run();
        assertEquals("앱 · SM-S911N", w.row("a").elsewhere());
    }

    @Test
    void otherHoldsAreNotElsewhere() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        w.presence(hold("cloud", "클라우드", "a", "sea.example.kr", STEVE), hold("other", "다른 클라이언트", null, "sea.example.kr", STEVE),
                hold("app", "다른 계정으로", null, "sea.example.kr", ALEX), hold("app", "다른 서버에", null, "forest.example.kr", STEVE));
        assertNull(w.row("a").elsewhere());
    }

    /** 게임 안에서 계정을 바꾸는 모드가 있다. 소식이 없어도 알아챈다 */
    @Test
    void accountSwitchedInGame() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        assertTrue(w.row("a").mine());

        w.account = ALEX;
        w.jamsu.state();
        w.run();
        assertFalse(w.row("a").mine());
        assertTrue(w.jamsu.state().gameAccount());
        assertEquals(1, w.changes);

        w.account = UUID.fromString("33333333-3333-4333-8333-333333333333");
        w.jamsu.state();
        w.run();
        assertFalse(w.jamsu.state().gameAccount());
    }

    // ------------------------------------------------------------ 운영

    @Test
    void roleChange() {
        World w = World.online(dir);
        assertFalse(w.jamsu.state().staff());

        // 숫자는 소식에 없어서 따로 묻는다
        w.event("role", "{admin:true,owner:false,ops:true,accounts:[{uuid:'" + ALEX + "',name:Alex2,needsLogin:false}]}");
        w.net.take("GET admin/summary", null).ok("{ok:true,members:10,pendingDeposits:3}");
        w.run();
        State s = w.jamsu.state();
        assertTrue(s.staff());
        assertTrue(s.ops());
        assertEquals(3, s.pendingDeposits());
        assertEquals(List.of(new State.Account(ALEX.toString(), "Alex2")), s.accounts());
        assertFalse(s.gameAccount());

        // 계정만 바뀐 소식: 숫자는 이미 알고 있다
        w.event("role", "{admin:true,owner:false,ops:true,accounts:" + World.accounts() + "}");
        w.net.nothing();
        assertEquals(3, w.jamsu.state().pendingDeposits());
        assertTrue(w.jamsu.state().gameAccount());

        w.event("role", "{admin:true,owner:false,ops:false,accounts:" + World.accounts() + "}");
        assertFalse(w.jamsu.state().ops());
        assertEquals(0, w.jamsu.state().pendingDeposits());
        w.net.nothing();
    }

    @Test
    void newDepositIsNoticed() {
        World w = new World(dir, "tok");
        w.helloWith(",owner:true,ops:true,pendingDeposits:0");
        // 입금자 이름은 회원이 적는다. § 는 뒤의 글을 숨기거나 꾸밀 수 있어 뺀다
        w.event("deposit", "{pending:1,deposit:{id:D1,status:pending,depositor:'§김철수',amount:5000}}");
        assertEquals(1, w.jamsu.state().pendingDeposits());
        assertEquals(List.of("DEPOSIT 김철수 / 5000"), w.notices);

        w.event("deposit", "{pending:0,deposit:{id:D1,status:confirmed,depositor:'김철수',amount:5000}}");
        assertEquals(0, w.jamsu.state().pendingDeposits());
        assertEquals(1, w.notices.size(), "처리된 것은 알리지 않는다");
    }

    // ------------------------------------------------------------ 시작 · 끊기 · 넣기

    @Test
    void startIsBusyUntilItIsOn() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.start("a", false, false, replies::add);
        assertEquals(List.of(), w.net.waiting, "게임 스레드에서 통신하지 않는다");
        w.run();
        assertTrue(w.row("a").busy());

        w.net.take("POST servers/a/start", "{}").ok();
        w.run();
        assertEquals(List.of(Reply.of(null)), replies);
        assertTrue(w.row("a").busy(), "답은 왔지만 아직 켜지지 않았다");

        w.status("a", "CONNECTING", true);
        assertFalse(w.row("a").busy());
    }

    /** 상태 소식이 끝내 오지 않아도 단추가 잠긴 채로 남지 않는다 */
    @Test
    void busyEndsTwoSecondsAfterTheAnswer() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "ONLINE", true));
        w.jamsu.stop("a", null);
        w.pass(5_000);
        assertTrue(w.row("a").busy(), "답이 올 때까지는 잠근다");
        w.net.take("POST servers/a/stop", "{}").ok();
        w.pass(1_999);
        assertTrue(w.row("a").busy());
        w.pass(1);
        assertFalse(w.row("a").busy());
    }

    @Test
    void startOptions() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.jamsu.start("a", true, false, null);
        w.run();
        assertEquals(20_000, w.net.take("POST servers/a/start", "{take:true}").timeoutMs, "서버가 다른 게임이 나오기를 8초까지 기다린다");
        w.jamsu.start("a", false, true, null);
        w.run();
        FakeNet.Sent start = w.net.take("POST servers/a/start", "{force:true}");
        assertEquals(10_000, start.timeoutMs);
        start.ok();
        w.run();
        assertEquals(List.of(), w.logs, "답을 받을 곳이 없어도 된다");
    }

    @Test
    void refusalStaysOnTheRowUntilNextNews() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.start("a", false, false, r -> {
            replies.add(r);
            assertEquals("다른 곳에서 접속 중일 수 있습니다", w.row("a").problem(), "답을 받을 때는 목록도 이미 바뀌어 있다");
        });
        w.run();
        w.net.take("POST servers/a/start", "{}")
                .refuse(409, "{error:in_use,message:'다른 곳에서 접속 중일 수 있습니다',holder:other,label:'다른 클라이언트',canForce:true,canTake:false}");
        w.run();
        assertEquals(List.of(new Reply<Void>(null, "in_use", "다른 곳에서 접속 중일 수 있습니다", "다른 클라이언트", true, false)), replies);
        assertFalse(w.row("a").busy());

        w.status("a", "IDLE", false);
        assertNull(w.row("a").problem());
    }

    @Test
    void nextActionClearsTheProblem() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.jamsu.start("a", false, false, null);
        w.run();
        w.net.take("POST servers/a/start", "{}").refuse(402, "{error:no_license,message:'이용 기간이 없습니다'}");
        w.run();
        assertEquals("no_license", w.row("a").problem());
        w.jamsu.start("a", false, false, null);
        w.run();
        assertNull(w.row("a").problem());
        assertTrue(w.row("a").busy());
    }

    @Test
    void unreachable() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.start("a", false, false, replies::add);
        w.run();
        w.net.take("POST servers/a/start", "{}").noAnswer();
        w.run();
        assertEquals(List.of(Reply.<Void>failed(Reply.NO_ANSWER, null)), replies);
        assertFalse(w.row("a").busy());
        assertEquals(Reply.NO_ANSWER, w.row("a").problem());
    }

    /** 화면이 자기 글(한·영)을 가진 까닭이면 그 이름을, 나머지는 서버가 적은 글을 준다 */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "no_answer, -, no_answer",
        "bad_code, 서버 글, bad_code",
        "rate_limited, 서버 글, rate_limited",
        "login_required, 서버 글, login_required",
        "terms_required, 서버 글, terms_required",
        "no_license, 서버 글, no_license",
        "staff_target, 서버 글, staff_target",
        "limit, 서버 글, 서버 글",
        "in_use, 서버 글, 서버 글",
        "strange, -, strange",
    })
    void reasonShownOnScreen(String code, String message, String shown) {
        assertEquals(shown, Jamsu.why(Reply.failed(code, message)));
    }

    @Test
    void notLinkedAnswersAtOnce() {
        World w = new World(dir, null);
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.start("a", false, false, replies::add);
        w.jamsu.stop("a", replies::add);
        w.jamsu.add("이름", "a.example.kr", replies::add);
        w.run();
        assertEquals(3, replies.size());
        for (Reply<Void> r : replies) assertEquals("login_required", r.code());
        w.net.nothing();
    }

    /** 계정은 우리 서버가 적는 모양 그대로 보낸다. 글자가 다르면 모르는 계정이라고 한다 */
    @Test
    void addServer() {
        World w = World.online(dir);
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.add("  바다마을  ", " sea.example.kr ", replies::add);
        w.run();
        FakeNet.Sent put = w.net.waiting.get(0);
        assertTrue(put.line.matches("PUT servers/g[a-z0-9]{12}"), put.line);
        w.net.take(put.line, "{name:'바다마을',address:'sea.example.kr',account:'" + STEVE + "'}").ok();
        w.run();
        assertEquals(List.of(Reply.of(null)), replies);

        w.jamsu.add("이".repeat(80), "a".repeat(300), null);
        w.run();
        put = w.net.waiting.get(0);
        assertEquals(60, put.body.get("name").getAsString().length());
        assertEquals(255, put.body.get("address").getAsString().length());
    }

    @Test
    void restoreSwitchIsSaved() throws Exception {
        World w = World.online(dir);
        w.jamsu.setRestore(false);
        w.run();
        assertFalse(w.jamsu.state().restore());
        assertEquals("{\"token\":\"tok\",\"restore\":false}", Files.readString(w.file));
        assertFalse(new World(dir, null).jamsu.state().restore(), "다음에 켤 때도 그대로");
    }

    // ------------------------------------------------------------ 알리기

    /** 한꺼번에 온 소식으로 화면을 여러 번 다시 그리지 않는다 */
    @Test
    void changedOncePerBurst() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.net.stream().event("status", "{sid:a,on:true,status:" + World.status("PREPARING") + "}");
        w.net.stream().event("status", "{sid:a,on:true,status:" + World.status("CONNECTING") + "}");
        w.net.stream().event("status", "{sid:a,on:true,status:" + World.status("ONLINE") + "}");
        while (w.worker.step()) { }
        w.run();
        assertEquals(1, w.changes);
        assertEquals(State.Phase.ONLINE, w.row("a").phase());
    }

    @Test
    void sameNewsIsNotAChange() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        State before = w.jamsu.state();
        w.status("a", "IDLE", false);
        assertEquals(0, w.changes);
        assertSame(before, w.jamsu.state());
    }

    /** 서버가 이상한 것을 보내도 멈추지 않고 다음 소식을 받는다 */
    @Test
    void brokenNewsIsIgnored() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "IDLE", false));
        w.net.stream().raw("status", "{\"sid\":\"a\",");
        w.net.stream().raw("status", "[]");
        w.net.stream().raw("status", "{\"sid\":\"zzz\",\"on\":true,\"status\":{\"state\":\"ONLINE\"}}");
        w.net.stream().raw("status", "{\"sid\":\"a\"}");
        w.net.stream().raw("entryRemoved", "{}");
        w.net.stream().raw("entry", "{}");
        w.net.stream().raw("entry", "{\"server\":{\"name\":\"id 없음\"}}");
        w.net.stream().raw("presence", "{\"presence\":[1,null,{}]}");
        w.net.stream().raw("takeover", "{}");
        w.net.stream().raw("role", "{\"accounts\":7}");
        w.net.stream().raw("somethingNew", "{}");
        w.run();
        assertEquals(List.of("a"), ids(w.jamsu.state()));
        w.status("a", "ONLINE", true);
        assertEquals(State.Phase.ONLINE, w.row("a").phase());
    }
}
