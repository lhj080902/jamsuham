package kr.jamsuham.mod.core;

import static kr.jamsuham.mod.core.Joining.Step.CHECKING;
import static kr.jamsuham.mod.core.Joining.Step.GO;
import static kr.jamsuham.mod.core.Joining.Step.STOPPING;
import static kr.jamsuham.mod.core.World.ALEX;
import static kr.jamsuham.mod.core.World.STEVE;
import static kr.jamsuham.mod.core.World.hold;
import static kr.jamsuham.mod.core.World.server;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 서버에 들어가기부터 플레이 중 알림까지 (설계 4.1 ~ 4.3) */
class JoinTest {
    private static final String STOP = "{take:true,run:RUN}";
    private static final String OUT = "{run:RUN,playing:null}";

    /** 저절로 되돌리는 것 (사람이 누른 시작은 빈 몸통) */
    private static final String RESTORE = "{restore:true}";

    @TempDir
    Path dir;

    private static String in(String sid) {
        return "{run:RUN,playing:" + sid + "}";
    }

    /** 잠수 중인 바다마을 */
    private static String sea(boolean on) {
        return server("a", "바다마을", "sea.example.kr", STEVE, on ? "ONLINE" : "STOPPED", on);
    }

    // ------------------------------------------------------------ 바로 들어간다

    private static void goesAtOnce(World w, String address) {
        Joining j = w.join(address);
        assertEquals(GO, j.step());
        assertNull(j.serverName());
        w.run();
        w.net.nothing();
        assertEquals(List.of(), w.lookups, "찾아볼 까닭이 없다");
    }

    @Test
    void notLinked() {
        goesAtOnce(new World(dir, null), "sea.example.kr");
    }

    @Test
    void termsNotAgreed() {
        World w = new World(dir, "tok");
        w.net.stream().refuse(403, "terms_required");
        w.run();
        goesAtOnce(w, "sea.example.kr");
    }

    @Test
    void gameAccountIsNotLinked() {
        World w = World.online(dir, sea(true));
        w.account = UUID.fromString("33333333-3333-4333-8333-333333333333");
        goesAtOnce(w, "sea.example.kr");
    }

    @Test
    void noAfkInThatServer() {
        World w = World.online(dir, sea(false), server("b", "숲마을", "forest.other.kr", STEVE, "ONLINE", true));
        goesAtOnce(w, "sea.example.kr");
        goesAtOnce(w, "mc.stranger.com");
    }

    @Test
    void afkOfAnotherAccount() {
        goesAtOnce(World.online(dir, server("a", "바다마을", "sea.example.kr", ALEX, "ONLINE", true)), "sea.example.kr");
    }

    /** 끊긴 채여도 마지막으로 안 계정에 없으면 기다릴 까닭이 없다 */
    @Test
    void offlineButKnownNotLinked() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        w.account = UUID.fromString("33333333-3333-4333-8333-333333333333");
        goesAtOnce(w, "sea.example.kr");
    }

    // ------------------------------------------------------------ 끊고 들어간다

    @Test
    void stopsAndGoesHalfASecondAfterItIsOff() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("Sea.Example.kr:25565");
        assertEquals(STOPPING, j.step(), "부르자마자 안다");
        assertEquals("바다마을", j.serverName());
        w.net.nothing();
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.pass(3_000);
        assertEquals(STOPPING, j.step(), "꺼진 것을 볼 때까지 기다린다");

        w.status("a", "ONLINE", false);
        w.pass(499);
        assertEquals(STOPPING, j.step());
        w.pass(1);
        assertEquals("바다마을", j.serverName(), "step() 이 마지막으로 답한 때의 이름");
        assertEquals(GO, j.step());
        assertNull(j.serverName());
        w.net.nothing();
    }

    @Test
    void namelessServerShowsItsAddress() {
        World w = World.online(dir, server("a", "", "sea.example.kr", STEVE, "ONLINE", true));
        Joining j = w.join("sea.example.kr");
        assertEquals("sea.example.kr", j.serverName());
        w.run();
        assertEquals("sea.example.kr", j.serverName());
    }

    /** 다시 접속을 기다리는 중이거나 자리를 기다리는 잠수도 끊는다 — 들어간 뒤에 끼어들지 않게 */
    @Test
    void waitingAfkIsStoppedToo() {
        World w = World.online(dir, server("a", "바다마을", "sea.example.kr", STEVE, "WAITING_RECONNECT", true));
        assertEquals(STOPPING, w.join("sea.example.kr").step());
    }

    /** 꺼진 소식이 답보다 먼저 와도 된다 */
    @Test
    void offNewsBeforeTheAnswer() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.status("a", "STOPPED", false);
        w.pass(500);
        assertEquals(GO, j.step());
        w.net.take("POST servers/a/stop", STOP).noAnswer();
        w.run();
        assertEquals(GO, j.step());
    }

    @Test
    void goesAfterEightSecondsAnyway() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.pass(7_999);
        assertEquals(STOPPING, j.step());
        w.pass(1);
        assertEquals(GO, j.step());
    }

    @Test
    void goesWhenTheStopIsRefusedOrLost() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).refuse(500, "{error:internal,message:'오류'}");
        w.run();
        assertEquals(GO, j.step());

        j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).noAnswer();
        w.run();
        assertEquals(GO, j.step());
    }

    /** 끊는 사이 목록에서 지워진 것도 꺼진 것이다 */
    @Test
    void goesWhenTheEntryIsRemoved() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.event("entryRemoved", "{id:a}");
        w.pass(500);
        assertEquals(GO, j.step());
    }

    /** 같은 서버를 다른 이름으로 하나 더 적어 두었다 */
    @Test
    void stopsEveryMatchingAfk() {
        World w = World.online(dir, sea(true), server("b", "바다마을 숫자", "1.2.3.4", STEVE, "WAITING_RECONNECT", true));
        w.dns.put("sea.example.kr", "1.2.3.4:25565");
        w.dns.put("1.2.3.4", "1.2.3.4:25565");
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.net.take("POST servers/b/stop", STOP).ok();
        assertEquals(STOPPING, j.step());
        assertEquals("바다마을", j.serverName());
        w.status("a", "STOPPED", false);
        w.pass(3_000);
        assertEquals(STOPPING, j.step(), "둘 다 꺼져야 한다");
        assertEquals("바다마을 숫자", j.serverName());
        w.status("b", "STOPPED", false);
        w.pass(500);
        assertEquals(GO, j.step());
    }

    /** 같은 서버에 계정 둘로 잠수 중: 지금 들어가는 계정의 것만 끊는다 */
    @Test
    void onlyMyAccountIsStopped() {
        World w = World.online(dir, server("b", "바다마을 알렉스", "sea.example.kr", ALEX, "ONLINE", true), sea(true));
        Joining j = w.join("sea.example.kr");
        assertEquals("바다마을", j.serverName());
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.net.nothing();
        w.status("a", "STOPPED", false);
        w.pass(500);
        j.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.net.nothing();
    }

    /** 같은 서버와 계정이 목록에 둘이고 하나는 폰에서 잠수 중이다: 켜져 있는 쪽을 물러나게 하고, 나오면 그쪽을 다시 켠다 */
    @Test
    void theOneThatIsOnComesFirst() {
        World w = World.online(dir, sea(false), server("p", "바다마을 (폰)", "sea.example.kr", STEVE, "ONLINE", true));
        w.presence(hold("app", "폰", "p", "sea.example.kr", STEVE));
        Joining j = w.join("sea.example.kr");
        assertEquals("바다마을 (폰)", j.serverName());
        w.run();
        w.net.take("POST servers/p/stop", STOP).ok();
        w.presence();
        w.status("p", "STOPPED", false);
        w.pass(500);
        assertEquals(GO, j.step());
        j.entered();
        w.run();
        w.net.take("POST presence", in("p")).ok("{ok:true,took:true,leave:false}");
        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/p/start", RESTORE);
        w.net.nothing();
    }

    /** 끊지 않고 들어갔으면 켜져 있는 쪽에 들어간 것으로 알린다 — 그래야 우리 서버가 그것을 끊는다 */
    @Test
    void enteredWhileOneIsOn() {
        World w = World.online(dir, sea(false), server("p", "바다마을 (폰)", "sea.example.kr", STEVE, "ONLINE", true));
        Joining j = w.join("sea.example.kr");
        j.skip();
        w.run();
        j.entered();
        w.run();
        w.net.take("POST presence", in("p")).ok("{ok:true,took:true,leave:false}");
    }

    /** 끊을 것이 없으면 적은 주소가 똑같은 쪽이고, 그것도 여럿이면 맨 앞의 것이다 */
    @Test
    void exactAddressComesFirst() {
        World w = World.online(dir, server("n", "숫자로 적은 것", "1.2.3.4", STEVE, "IDLE", false), sea(false), server("b", "바다마을 2", "sea.example.kr", STEVE, "IDLE", false));
        w.dns.put("sea.example.kr", "1.2.3.4:25565");
        w.dns.put("1.2.3.4", "1.2.3.4:25565");
        w.enter("sea.example.kr");
        assertEquals("a", w.jamsu.state().playing().id());
    }

    // ------------------------------------------------------------ 끊겨 있을 때

    /** 우리 서버가 꺼져 있어도 2초 안에 그냥 들어간다 */
    @Test
    void offlineGoesAfterTwoSeconds() {
        World w = new World(dir, "tok");
        w.net.stream().drop();
        w.run();
        w.net.streams.clear();
        Joining j = w.join("sea.example.kr");
        assertEquals(CHECKING, j.step());
        assertNull(j.serverName());
        w.run();
        assertEquals(1, w.net.streams.size(), "기다리던 것을 두고 바로 다시 붙어 본다");
        w.pass(1_999);
        assertEquals(CHECKING, j.step());
        w.pass(1);
        assertEquals(GO, j.step());
    }

    @Test
    void comesBackInTimeAndStops() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        assertEquals(CHECKING, j.step());
        w.pass(1_500);
        w.hello(sea(true));
        assertEquals(STOPPING, j.step());
        assertEquals("바다마을", j.serverName());
        w.net.take("POST servers/a/stop", STOP).ok();
        w.pass(5_000);
        assertEquals(STOPPING, j.step(), "2초 한도는 다시 붙을 때까지의 것이다");
        w.status("a", "STOPPED", false);
        w.pass(500);
        assertEquals(GO, j.step());
    }

    @Test
    void comesBackInTimeWithNothingToStop() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        w.pass(700);
        w.hello(sea(false));
        assertEquals(GO, j.step(), "끊을 것이 없으면 더 기다리지 않는다");
        w.net.nothing();
    }

    /** 다시 붙어 보니 약관에 먼저 동의해야 한다: 2초를 채우지 않는다 */
    @Test
    void refusedWhileChecking() {
        World w = new World(dir, "tok");
        Joining j = w.join("sea.example.kr");
        w.run();
        assertEquals(CHECKING, j.step());
        w.net.stream().refuse(403, "terms_required");
        w.run();
        assertEquals(GO, j.step());
    }

    /** 끊으라고 한 뒤에 소식이 끊겼다. 다시 붙을 때까지의 2초와 상관없이 8초까지는 꺼진 것을 기다린다 */
    @Test
    void newsStopsWhileStopping() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.pass(3_000);
        w.net.stream().drop();
        w.pass(1_000);
        assertEquals(STOPPING, j.step());
        w.hello(sea(false));
        w.pass(500);
        assertEquals(GO, j.step());
    }

    /** 뒤의 스레드가 멈춰 있어도 기다리는 화면은 끝난다 */
    @Test
    void stuckWorkerDoesNotHoldTheGame() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.worker.skipTo(w.worker.now() + 11_999);
        assertEquals(STOPPING, j.step());
        w.worker.skipTo(w.worker.now() + 1);
        assertEquals(GO, j.step());
        assertNull(j.serverName());
    }

    // ------------------------------------------------------------ 주소 찾기

    private World numeric() {
        World w = World.online(dir, server("a", "바다마을", "1.2.3.4:25570", STEVE, "ONLINE", true));
        w.dns.put("1.2.3.4:25570", "1.2.3.4:25570");
        return w;
    }

    @Test
    void sameServerByAnotherName() {
        World w = numeric();
        w.dns.put("sea.example.kr", "1.2.3.4:25570");
        Joining j = w.join("sea.example.kr");
        assertEquals(CHECKING, j.step());
        w.run();
        assertEquals(STOPPING, j.step());
        assertEquals("바다마을", j.serverName());
        w.net.take("POST servers/a/stop", STOP);
    }

    @Test
    void otherPortOfTheSameMachine() {
        World w = numeric();
        w.dns.put("sea.example.kr", "1.2.3.4:25565");
        Joining j = w.join("sea.example.kr");
        w.run();
        assertEquals(GO, j.step());
        w.net.nothing();
    }

    @Test
    void addressNotFound() {
        World w = numeric();
        Joining j = w.join("sea.example.kr");
        w.run();
        assertEquals(GO, j.step());
        w.net.nothing();
    }

    @Test
    void lookupTakesTooLong() {
        World w = numeric();
        w.dns.put("sea.example.kr", "1.2.3.4:25570");
        w.worker.hold = true;
        Joining j = w.join("sea.example.kr");
        w.pass(999);
        assertEquals(CHECKING, j.step());
        w.presence(); // 그 사이 다른 소식이 와도
        assertEquals(2, w.worker.held.size(), "주소마다 한 번만 찾는다");
        w.pass(1);
        assertEquals(GO, j.step());

        // 뒤늦게 알아도 끊지는 않고, 들어간 뒤 플레이 중을 알릴 때 쓴다
        w.worker.held.forEach(Runnable::run);
        w.run();
        w.net.nothing();
        j.entered();
        w.run();
        w.net.take("POST presence", in("a"));
    }

    /** 주소를 찾는 1초는 다시 붙은 뒤부터 센다 */
    @Test
    void lookupStartsAfterComingBack() {
        World w = numeric();
        w.dns.put("sea.example.kr", "1.2.3.4:25570");
        w.net.stream().drop();
        w.run();
        w.worker.hold = true;
        Joining j = w.join("sea.example.kr");
        w.pass(1_500);
        w.hello(server("a", "바다마을", "1.2.3.4:25570", STEVE, "ONLINE", true));
        w.pass(999);
        assertEquals(CHECKING, j.step());
        w.worker.held.forEach(Runnable::run);
        w.run();
        assertEquals(STOPPING, j.step());
    }

    /** 게임의 주소 찾기가 오류를 던져도 못 찾은 것으로 보고 들어간다 */
    @Test
    void lookupFails() {
        World w = numeric();
        w.dns.put("sea.example.kr", "포트가 없는 값");
        Joining j = w.join("sea.example.kr");
        w.run();
        assertEquals(GO, j.step());
        assertEquals(1, w.logs.size(), w.logs.toString());
    }

    /** 같은 방어 서비스 뒤의 남의 서버 (IP 가 같다) */
    @Test
    void strangersServerBehindTheSameIp() {
        World w = World.online(dir, sea(true));
        w.dns.put("sea.example.kr", "1.2.3.4:25565");
        w.dns.put("mc.stranger.com", "1.2.3.4:25565");
        goesAtOnce(w, "mc.stranger.com");
        w.enter("mc.stranger.com");
        w.net.nothing();
    }

    // ------------------------------------------------------------ 건너뛰기

    @Test
    void skipGoesAtOnce() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        j.skip();
        assertEquals(GO, j.step());
        assertNull(j.serverName());
        w.run();
        assertEquals(GO, j.step());
    }

    /** [기다리지 않고 들어가기] 를 누르는 바로 그때 뒤의 스레드가 단계를 바꾸려고 했다 */
    @Test
    void goIsFinal() {
        World w = World.online(dir, sea(true));
        Trip trip = (Trip) w.join("sea.example.kr");
        trip.skip();
        trip.show(STOPPING, "바다마을");
        assertEquals(GO, trip.step());
    }

    /** 끊긴 채로 건너뛰었는데 그 뒤에 붙었다: 들어가는 사이에 끊으러 가지 않는다 (들어간 뒤 플레이 중을 알리면 서버가 끊는다) */
    @Test
    void skippedJoinDoesNotStopLater() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        w.run();
        j.skip();
        w.run();
        w.hello(sea(true));
        assertEquals(GO, j.step());
        w.net.nothing();
        j.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.run();
        assertEquals(List.of("TOOK 바다마을"), w.notices);
    }

    @Test
    void cancelledJoinDoesNotStopLater() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        w.run();
        j.cancel();
        w.run();
        w.hello(sea(true));
        w.pass(60_000);
        w.net.nothing();
    }

    // ------------------------------------------------------------ 플레이 중

    @Test
    void tellsThatItIsPlaying() {
        World w = World.online(dir, sea(false));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.nothing();
        assertNull(w.jamsu.state().current());

        j.entered();
        w.run();
        assertEquals("sea.example.kr", w.jamsu.state().current());
        assertEquals("a", w.jamsu.state().playing().id());
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:false}");
        assertEquals(List.of(), w.notices, "잠수를 끊은 것이 아니다");

        w.pass(59_999);
        w.net.nothing();
        w.pass(1);
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:false}");
        w.pass(60_000);
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:false}");

        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok("{ok:true,took:false,leave:false}");
        assertNull(w.jamsu.state().current());
        assertNull(w.jamsu.state().playing());
        w.pass(300_000);
        w.net.nothing();
    }

    /** 다시 붙을 때마다 다시 알린다 — 우리 서버가 다시 켜졌으면 모두 잊었다 */
    @Test
    void tellsAgainAfterEveryHello() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        w.net.stream().drop();
        w.pass(1_000);
        w.net.nothing();
        w.hello(sea(false));
        w.net.take("POST presence", in("a")).ok();
        w.run();
        w.net.nothing();
    }

    /** 우리 서버가 다시 켜지는 중이라 방금 알림이 닿지 못했다: 붙으면 바로 알린다 */
    @Test
    void helloDoesNotWaitForTheNextTry() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).noAnswer();
        w.net.stream().drop();
        w.pass(1_000);
        w.net.nothing();
        w.hello(sea(false));
        w.net.take("POST presence", in("a"));
    }

    @Test
    void triesAgainWhenNotDelivered() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).noAnswer();
        w.pass(5_000);
        w.net.take("POST presence", in("a")).ok();
        w.pass(59_999);
        w.net.nothing();
    }

    /** 들어왔다는 말에 답을 못 받았어도 우리 서버는 들었을 수 있다 */
    @Test
    void leftAfterALostNotice() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).noAnswer();
        w.pass(1_000);
        j.left(LeaveReason.BY_HAND);
        w.pass(4_000);
        w.net.take("POST presence", OUT).ok();
    }

    /** 연결을 끊고 새로 한 뒤에, 앞의 연결로 보낸 것의 답이 왔다 */
    @Test
    void lateAnswerOfTheOldLink() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        FakeNet.Sent old = w.net.take("POST presence", in("a"));
        w.jamsu.unlink();
        w.run();
        w.net.take("POST logout", null).ok();
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:tok2,member:{name:'김철수'}}");
        w.run();
        w.hello(sea(false));
        old.ok("{ok:true,took:true,leave:true}");
        w.run();
        assertEquals(List.of(), w.leaves);
        w.net.take("POST presence", in("a"));
        w.net.nothing();
    }

    /** 목록에 없는 서버의 주소는 어디에도 보내지 않는다 */
    @Test
    void serverNotInTheListIsNotTold() {
        World w = World.online(dir, sea(true));
        Joining j = w.enter("mc.stranger.com");
        assertEquals("mc.stranger.com", w.jamsu.state().current());
        w.pass(180_000);
        w.hello(sea(true));
        j.left(LeaveReason.BY_HAND);
        w.pass(180_000);
        w.net.nothing();
    }

    /** 내 계정으로 잠수하는 서버가 아니면 이 게임과 상관없다 */
    @Test
    void otherAccountsEntryIsNotPlaying() {
        World w = World.online(dir, server("b", "숲마을", "sea.example.kr", ALEX, "ONLINE", true));
        w.enter("sea.example.kr");
        w.net.nothing();
        assertFalse(w.row("b").playingHere());
    }

    /** 플레이하다가 지금 서버를 목록에 넣었다 */
    @Test
    void addedWhilePlaying() {
        World w = World.online(dir);
        w.enter("sea.example.kr");
        w.net.nothing();
        w.event("entry", "{server:" + sea(false) + "}");
        assertTrue(w.row("a").playingHere());
        w.net.take("POST presence", in("a")).ok();
    }

    @Test
    void deletedWhilePlaying() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        j.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.event("entryRemoved", "{id:a}");
        assertNull(w.jamsu.state().playing());
        assertEquals("sea.example.kr", w.jamsu.state().current());
        w.net.take("POST presence", OUT).ok();
        j.left(LeaveReason.BY_HAND);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 지워진 소식보다 404 가 먼저 왔다: 목록이 바뀔 때까지 되풀이해 묻지 않는다 */
    @ParameterizedTest
    @ValueSource(strings = {"entry", "hello"})
    void unknownServerIsForgotten(String news) {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).refuse(404, "{error:not_found,message:'서버를 찾을 수 없습니다'}");
        w.pass(180_000);
        w.net.nothing();
        assertNull(w.jamsu.state().playing());
        if (news.equals("hello")) w.hello(sea(false));
        else w.event("entry", "{server:" + sea(false) + "}");
        w.net.take("POST presence", in("a")).ok();
        assertTrue(w.row("a").playingHere());
    }

    /** 내가 들어가 있는 것을 "다른 컴퓨터의 게임" 으로 보이지 않는다 */
    @Test
    void myOwnGameIsNotElsewhere() {
        World w = World.online(dir, sea(false));
        String mine = hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE);
        Joining j = w.enter("sea.example.kr");
        w.presence(mine);
        assertTrue(w.row("a").playingHere());
        assertNull(w.row("a").elsewhere());

        // 나왔다는 말이 닿기 전에도, 닿고 나서 표시가 지워진 소식이 오기 전에도
        w.net.take("POST presence", in("a")).ok();
        j.left(LeaveReason.BY_HAND);
        w.run();
        assertFalse(w.row("a").playingHere());
        assertNull(w.row("a").elsewhere());
        w.net.take("POST presence", OUT).ok();
        w.run();
        assertNull(w.row("a").elsewhere());

        w.presence(mine);
        assertEquals("게임 · 26.4.1 (Windows)", w.row("a").elsewhere(), "그 뒤에 온 것은 다른 컴퓨터의 것이다");
    }

    /** 우리 서버에 닿지 못해 아직 알리지 못했어도, 들어가 있는 서버의 "게임" 표시는 이 게임의 것으로 본다 */
    @Test
    void gameMarkOnMyServerBeforeTelling() {
        World w = World.online(dir, sea(false));
        w.presence(hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE));
        assertEquals("게임 · 26.4.1 (Windows)", w.row("a").elsewhere());
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        j.entered();
        w.run();
        assertTrue(w.row("a").playingHere());
        assertNull(w.row("a").elsewhere());
    }

    /** 같은 서버에 폰도 들어가 있다: 이 게임의 표시만 뺀다 */
    @Test
    void phoneInMyServerIsElsewhere() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.presence(hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE), hold("app", "앱 · 폰", "a", "sea.example.kr", STEVE));
        assertEquals("앱 · 폰", w.row("a").elsewhere());
        w.net.take("POST presence", in("a")).ok();
        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.run();
        assertEquals("앱 · 폰", w.row("a").elsewhere());
    }

    /** 들어가자마자 나왔다: 늦게 처리된 "들어왔다" 가 "나왔다" 를 덮지 않게 하나씩 보낸다 */
    @Test
    void oneNoticeAtATime() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        FakeNet.Sent first = w.net.take("POST presence", in("a"));
        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.nothing();
        first.ok();
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.nothing();
    }

    // ------------------------------------------------------------ 이어받아 들어감

    @Test
    void noticeOnceWhenTaken() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        assertEquals(List.of(), w.notices, "들어간 뒤에 알린다");
        j.entered();
        w.run();
        assertEquals(List.of("TOOK 바다마을"), w.notices);
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.pass(60_000);
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.run();
        assertEquals(1, w.notices.size());
    }

    /** 우리 서버가 꺼진 사이에 들어갔다가, 붙은 뒤에 서버가 잠수를 끊었다고 답했다 */
    @Test
    void tookByTheAnswer() {
        World w = World.online(dir, sea(true));
        w.net.stream().drop();
        w.run();
        Joining j = w.join("sea.example.kr");
        w.pass(2_000);
        assertEquals(GO, j.step());
        j.entered();
        w.run();
        w.net.nothing();
        w.hello(sea(true));
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.run();
        assertEquals(List.of("TOOK 바다마을"), w.notices);
    }

    /** 끊고 들어가려다 못 들어가고 10초 안에 다시: 잠수가 끼어들지 않고, 나중에 나오면 되돌린다 */
    @Test
    void retryKeepsTook() {
        World w = World.online(dir, sea(true));
        Joining first = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        first.failed();
        w.pass(9_000);
        w.net.nothing();

        Joining second = w.join("sea.example.kr");
        assertEquals(GO, second.step());
        w.pass(30_000);
        w.net.nothing();
        second.entered();
        w.run();
        assertEquals(List.of("TOOK 바다마을"), w.notices);
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:false}");
        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 앞의 것이 못 들어갔다는 말 없이 다시 눌렀다 */
    @Test
    void newJoinMeansTheLastOneFailed() {
        World w = World.online(dir, sea(true));
        Joining first = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        w.enter("mc.stranger.com");
        first.entered();
        first.left(LeaveReason.KICKED);
        w.pass(9_999);
        w.net.nothing();
        w.pass(1);
        w.net.take("POST servers/a/start", RESTORE);
        assertEquals("mc.stranger.com", w.jamsu.state().current(), "끝난 것을 불러도 아무 일도 없다");
    }

    // ------------------------------------------------------------ 잠수에게 넘겨준다

    @Test
    void takeoverLeavesTheGame() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        j.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok();
        w.notices.clear();

        w.event("takeover", "{sid:a,by:{holder:app,label:'폰'}}"); // 이 모드보다 새 서버는 더 많이 적어 보낸다
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
        w.pass(1_000);
        w.net.nothing();
        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.run();
        assertEquals(List.of("LEFT_FOR_AFK 바다마을"), w.notices);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 넘겨 달라는 말이 답과 소식으로 두 번 왔다 */
    @Test
    void takeoverTwice() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:true}");
        w.event("takeover", "{sid:a}");
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
    }

    /** 이 게임의 화면에서 눌렀으면 나간 뒤 잠수크래프트 화면을 띄운다 */
    @Test
    void takeoverStartedHere() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        w.jamsu.start("a", true, false, null);
        w.pass(19_999);
        w.event("takeover", "{sid:a}");
        assertEquals(List.of("바다마을 여기서"), w.leaves);
    }

    /** 이어받기가 아닌 그냥 시작은 이 게임을 나가겠다는 뜻이 아니다 */
    @Test
    void takeoverAfterAPlainStart() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        w.jamsu.start("a", false, false, null);
        w.run();
        w.event("takeover", "{sid:a}");
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
    }

    @Test
    void takeoverLongAfterStartedHere() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        w.jamsu.start("a", true, false, null);
        w.pass(20_001);
        w.event("takeover", "{sid:a}");
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
    }

    @Test
    void leaveInTheAnswerIsATakeover() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok("{ok:true,took:false,leave:true}");
        w.pass(120_000);
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
        w.net.nothing();
        j.left(LeaveReason.DUPLICATE);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.run();
        assertEquals(List.of("LEFT_FOR_AFK 바다마을"), w.notices);
    }

    /** 나온 것과 이어받기가 엇갈렸다: 나왔다고 다시 알리고, 그새 들어간 다른 서버에서 내보내지 않는다 */
    @Test
    void takeoverAfterLeaving() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        j.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.event("takeover", "{sid:a}");
        w.net.take("POST presence", OUT).ok();
        w.enter("mc.stranger.com");
        w.event("takeover", "{sid:a}");
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.nothing();
        assertEquals(List.of(), w.leaves);
    }

    @Test
    void takeoverOfAServerIAmNotIn() {
        World w = World.online(dir, sea(false), server("b", "숲마을", "forest.other.kr", STEVE, "IDLE", false));
        w.enter("forest.other.kr");
        w.net.take("POST presence", in("b")).ok();
        w.event("takeover", "{sid:a}");
        w.net.take("POST presence", in("b")).ok();
        w.run();
        w.net.nothing();
        assertEquals(List.of(), w.leaves);
    }

    /** 내보내려는 순간 사람이 먼저 나갔다 */
    @Test
    void doesNotLeaveTwice() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", in("a")).ok();
        w.net.stream().event("takeover", "{sid:a}");
        while (w.worker.step()) { }
        j.left(LeaveReason.BY_HAND);
        w.run();
        assertEquals(List.of(), w.leaves);
        w.net.take("POST presence", OUT);
    }

    /** 들어가는 중에 누가 잠수를 켰다: 켜 두기로 한 것이니 못 들어가도 되돌리지 않는다 */
    @Test
    void takeoverWhileJoining() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        w.event("takeover", "{sid:a}");
        w.net.take("POST presence", OUT).ok();
        j.failed();
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.leaves);
    }

    // ------------------------------------------------------------ 옮겨 가기

    private Joining inSea(World w) {
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        j.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.run();
        return j;
    }

    /** 서버가 다른 주소로 옮겼다: 그 서버에 그대로 있는 것으로 본다 */
    @Test
    void transferKeepsPlaying() {
        World w = World.online(dir, sea(true));
        Joining first = inSea(w);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        assertEquals(GO, second.step());
        first.left(LeaveReason.LOST);
        w.run();
        w.net.nothing();
        assertTrue(w.row("a").playingHere());
        second.entered();
        w.run();
        w.net.nothing();
        assertTrue(w.row("a").playingHere());
        assertEquals("sea.example.kr", w.jamsu.state().current());
        assertEquals(List.of("TOOK 바다마을"), w.notices, "한 번만");

        w.pass(60_000);
        w.net.take("POST presence", in("a")).ok();
        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 로비를 거쳐 두 번 옮겨졌다. 가운데 것에는 들어갔다는 말이 없다 */
    @Test
    void transferredTwice() {
        World w = World.online(dir, sea(true));
        Joining first = inSea(w);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.run();
        Joining third = w.jamsu.join("node3.other.net:25570", second);
        w.run();
        third.entered();
        w.run();
        assertTrue(w.row("a").playingHere());
        third.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 이미 나온 것에서 옮겨 왔다고 하면 새로 들어가는 것이다 */
    @Test
    void transferFromAnEndedOne() {
        World w = World.online(dir, sea(true));
        Joining first = inSea(w);
        first.left(LeaveReason.KICKED);
        w.run();
        w.net.take("POST presence", OUT).ok();
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.run();
        second.entered();
        w.run();
        assertEquals("node2.other.net:25570", w.jamsu.state().current());
        assertNull(w.jamsu.state().playing());
        second.left(LeaveReason.BY_HAND);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 옮겨 간 뒤에 처음 서버가 목록에서 지워졌다 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void transferredThenDeleted(boolean told) {
        World w = World.online(dir, sea(true));
        Joining second = w.jamsu.join("node2.other.net:25570", inSea(w));
        w.run();
        second.entered();
        w.run();
        if (told) {
            w.event("entryRemoved", "{id:a}");
        } else {
            w.pass(60_000);
            w.net.take("POST presence", in("a")).refuse(404, "{error:not_found,message:'서버를 찾을 수 없습니다'}");
            w.run();
        }
        assertNull(w.jamsu.state().playing());
        w.net.take("POST presence", OUT).ok();
        w.pass(180_000);
        w.net.nothing();
    }

    /** 다시 켜면서 제 주소로 다시 오라고 하는 서버가 있다. 같은 서버이니 이어받은 것도 그대로다 */
    @Test
    void transferToTheSameServer() {
        World w = World.online(dir, sea(true));
        Joining first = inSea(w);
        Joining second = w.jamsu.join("sea.example.kr", first);
        assertEquals(GO, second.step());
        second.entered();
        w.run();
        w.net.nothing();
        assertEquals(List.of("TOOK 바다마을"), w.notices, "한 번만");
        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 옮겨 간 곳이 목록의 다른 서버다 */
    @Test
    void transferToAnotherServerInTheList() {
        World w = World.online(dir, sea(true), server("b", "숲마을", "forest.other.kr", STEVE, "ONLINE", true));
        Joining first = inSea(w);
        Joining second = w.jamsu.join("forest.other.kr", first);
        assertEquals(STOPPING, second.step());
        assertEquals("숲마을", second.serverName());
        w.run();
        w.net.take("POST servers/b/stop", STOP).ok();
        w.status("b", "STOPPED", false);
        w.pass(500);
        assertEquals(GO, second.step());
        w.net.nothing();
        second.entered();
        w.run();
        w.net.take("POST presence", in("b")).ok("{ok:true,took:true,leave:false}");
        assertFalse(w.row("a").playingHere());
        assertTrue(w.row("b").playingHere());
        assertEquals("forest.other.kr", w.jamsu.state().current());

        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/b/start", RESTORE);
        w.net.nothing();
    }

    /** 옮겨 가지 못했으면 들어가 있던 서버에서 나온 것이다: 스위치를 따른다 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failedTransfer(boolean restore) {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(restore);
        Joining first = inSea(w);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.run();
        second.failed();
        w.run();
        assertNull(w.jamsu.state().current());
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        if (restore) w.net.take("POST servers/a/start", RESTORE);
        w.net.nothing();
    }

    /** 한 번도 들어가지 못했으면 스위치를 꺼 두었어도 되돌린다 */
    @Test
    void failedTransferBeforeEntering() {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        Joining first = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.run();
        second.cancel();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 들어가기 전에(접속 화면에서) 옮겨졌다 */
    @Test
    void transferBeforeEntering() {
        World w = World.online(dir, sea(true));
        Joining first = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.pass(15_000);
        w.net.nothing();
        second.entered();
        w.run();
        w.net.take("POST presence", in("a")).ok("{ok:true,took:true,leave:false}");
        w.pass(30_000);
        w.net.nothing();
        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 26.4 부터 서버 목록의 주소에 "이름@" 과 "?값" 을 붙일 수 있다. 들어가는 곳은 같다 */
    @ParameterizedTest
    @ValueSource(strings = {"sea.example.kr?ref=abc", "steve@sea.example.kr", "steve@sea.example.kr:25565?ref=a@b"})
    void addressWithExtras(String typed) {
        World w = World.online(dir, sea(true));
        Joining j = w.join(typed);
        assertEquals(STOPPING, j.step());
        w.run();
        w.net.take("POST servers/a/stop", STOP).ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        j.entered();
        w.run();
        assertFalse(w.jamsu.state().current().contains("@") || w.jamsu.state().current().contains("?"), "넣기 창에 채울 주소");
    }

    /** 화면에서 켜 달라고 누르자마자 들어가도 먼저 끊는다 */
    @Test
    void rightAfterPressingStart() {
        World w = World.online(dir, sea(false));
        w.jamsu.start("a", false, false, null);
        w.run();
        FakeNet.Sent start = w.net.take("POST servers/a/start", "{}");
        Joining j = w.join("sea.example.kr");
        assertEquals(STOPPING, j.step());
        w.run();
        FakeNet.Sent stop = w.net.take("POST servers/a/stop", STOP);
        w.status("a", "PREPARING", true);
        start.ok();
        w.status("a", "STOPPED", false);
        stop.ok();
        w.pass(500);
        assertEquals(GO, j.step());
    }

    /** 옮기는 사이에 넘겨 달라고 했다: 옮겨 간 뒤에 나간다 */
    @Test
    void takeoverDuringTransfer() {
        World w = World.online(dir, sea(true));
        Joining first = inSea(w);
        Joining second = w.jamsu.join("node2.other.net:25570", first);
        w.run();
        w.event("takeover", "{sid:a}");
        assertEquals(List.of(), w.leaves);
        second.entered();
        w.run();
        assertEquals(List.of("바다마을 밖에서"), w.leaves);
        second.left(LeaveReason.BY_HAND);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(60_000);
        w.net.nothing();
    }
}
