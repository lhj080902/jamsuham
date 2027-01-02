package kr.jamsuham.mod.core;

import static kr.jamsuham.mod.core.World.STEVE;
import static kr.jamsuham.mod.core.World.hold;
import static kr.jamsuham.mod.core.World.server;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 이어받은 서버에서 나왔거나 못 들어갔을 때 잠수를 되돌리는 것 (설계 4.4 · 4.5) */
class RestoreTest {
    private static final String IN = "{run:RUN,playing:a}";
    private static final String OUT = "{run:RUN,playing:null}";

    /** 저절로 되돌리는 것 (사람이 누른 시작은 빈 몸통) */
    private static final String RESTORE = "{restore:true}";

    @TempDir
    Path dir;

    private static String sea(boolean on) {
        return server("a", "바다마을", "sea.example.kr", STEVE, on ? "ONLINE" : "STOPPED", on);
    }

    /** 잠수를 끊었고 이제 들어가면 된다 */
    private Joining stopped(World w) {
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").ok();
        w.status("a", "STOPPED", false);
        w.pass(500);
        assertEquals(Joining.Step.GO, j.step());
        return j;
    }

    /** 이어받아 들어가 있다 */
    private Joining inside(World w) {
        Joining j = stopped(w);
        j.entered();
        w.run();
        w.net.take("POST presence", IN).ok("{ok:true,took:true,leave:false}");
        w.run();
        w.notices.clear();
        return j;
    }

    private void leave(World w, Joining j, LeaveReason reason) {
        j.left(reason);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.run();
    }

    private static void startsAfter(World w, long ms) {
        w.pass(ms - 1);
        w.net.nothing();
        w.pass(1);
    }

    // ------------------------------------------------------------ 까닭

    @ParameterizedTest
    @EnumSource(names = {"BY_HAND", "CLOSED", "LOST"})
    void restoresTenSecondsAfterLeaving(LeaveReason reason) {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), reason);
        startsAfter(w, 10_000);
        FakeNet.Sent start = w.net.take("POST servers/a/start", RESTORE);
        assertTrue(w.row("a").busy());
        w.presence(); // 답을 기다리는 사이에 다른 소식이 왔다고 또 보내지 않는다
        w.net.nothing();
        start.ok();
        w.run();
        assertEquals(List.of("RESTORED 바다마을"), w.notices);
        w.status("a", "CONNECTING", true);
        w.pass(600_000);
        w.net.nothing();
        assertEquals(1, w.notices.size());
    }

    @ParameterizedTest
    @EnumSource(names = {"DUPLICATE", "KICKED", "TAKEN"})
    void otherReasonsDoNotRestore(LeaveReason reason) {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), reason);
        w.pass(600_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    /** 잠수 중이 아니던 서버는 나와도 켜지 않는다 */
    @Test
    void notRestoredWhenItWasOff() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        leave(w, j, LeaveReason.BY_HAND);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 끊지 못하고 들어갔는데 서버가 플레이 중을 듣고 끊어 주었다 */
    @Test
    void restoresWhatTheServerStopped() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        w.net.take("POST presence", IN).ok("{ok:true,took:true,leave:false}");
        leave(w, j, LeaveReason.BY_HAND);
        startsAfter(w, 10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 들어가자마자 나와서, 끊어 주었다는 답이 나온 뒤에 왔다 */
    @Test
    void answerAfterLeaving() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        FakeNet.Sent in = w.net.take("POST presence", IN);
        j.left(LeaveReason.BY_HAND);
        w.pass(1_000);
        in.ok("{ok:true,took:true,leave:false}");
        w.run();
        w.net.take("POST presence", OUT).ok();
        startsAfter(w, 9_000);
        w.net.take("POST servers/a/start", RESTORE);
        assertEquals(List.of(), w.notices);
    }

    @Test
    void answerAfterBeingKicked() {
        World w = World.online(dir, sea(false));
        Joining j = w.enter("sea.example.kr");
        FakeNet.Sent in = w.net.take("POST presence", IN);
        j.left(LeaveReason.KICKED);
        w.run();
        in.ok("{ok:true,took:true,leave:false}");
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(60_000);
        w.net.nothing();
    }

    // ------------------------------------------------------------ 스위치

    @Test
    void switchedOff() {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(60_000);
        w.net.nothing();
    }

    @Test
    void switchedOffWhileWaiting() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(5_000);
        w.jamsu.setRestore(false);
        w.pass(60_000);
        w.net.nothing();
    }

    // ------------------------------------------------------------ 못 들어갔다

    /** 못 들어간 것은 스위치와 상관없이 되돌린다 */
    @ParameterizedTest
    @ValueSource(strings = {"failed", "cancel", "left"})
    void didNotGetIn(String how) {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        Joining j = stopped(w);
        switch (how) {
            case "failed" -> j.failed();
            case "cancel" -> j.cancel();
            default -> j.left(LeaveReason.KICKED); // 들어갔다는 말 없이
        }
        startsAfter(w, 10_000);
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(List.of("RESTORED 바다마을"), w.notices);
    }

    /** 끊는 중에 취소했다. 아직 끊기지 않았어도 끊으라고는 했다 */
    @Test
    void cancelledWhileStopping() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        j.cancel();
        w.pass(1_000);
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").ok();
        w.status("a", "STOPPED", false);
        startsAfter(w, 9_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 끊지 못했으면 켜져 있는 그대로 둔다 */
    @Test
    void stillOn() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").noAnswer();
        w.run();
        j.failed();
        w.pass(600_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    // ------------------------------------------------------------ 소식이 말없이 죽었을 때 (1.0.2)

    /** 끊으라는 요청이 답을 못 받은 채 들어갔고, 꺼졌다는 소식도 오지 않았다: 아직 켜진 줄 알고 그만두지 않고, 새로 붙어 목록을 보고 정한다 */
    @Test
    void looksAgainBeforeGivingUp() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").noAnswer();
        w.run();
        j.entered();
        w.run();
        w.net.take("POST presence", IN).ok("{ok:true,took:true,leave:false}");
        leave(w, j, LeaveReason.BY_HAND);
        w.pass(9_999);
        assertEquals(1, w.net.streams.size());
        w.pass(1);
        w.net.nothing();
        assertEquals(2, w.net.streams.size(), "새로 붙어 본다");
        w.hello(sea(false));
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals("RESTORED 바다마을", w.notices.get(w.notices.size() - 1));
        w.pass(600_000);
        assertEquals(2, w.net.streams.size());
    }

    /** 끊으라는 요청은 됐다는데 꺼졌다는 소식이 오지 않는다 */
    @Test
    void looksAgainWhenTheStopIsNotSeen() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").ok();
        w.pass(8_000);
        assertEquals(Joining.Step.GO, j.step());
        j.entered();
        w.run();
        w.net.take("POST presence", IN).ok("{ok:true,took:true,leave:false}");
        leave(w, j, LeaveReason.BY_HAND);
        w.pass(10_000);
        w.hello(sea(false));
        w.net.take("POST servers/a/start", RESTORE);
        assertEquals(2, w.net.streams.size());
    }

    /** 이 게임이 들어가 있다는 옛 소식만 남아 있다 */
    @Test
    void looksAgainWhenSomeoneSeemsToBeThere() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.presence(hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE));
        w.pass(10_000);
        w.net.nothing();
        w.hello(sea(false));
        w.net.take("POST servers/a/start", RESTORE);
        assertEquals(2, w.net.streams.size());
    }

    /** 새로 붙어 봐도 켜져 있으면 그대로 둔다. 다시 보는 것은 한 번뿐이다 */
    @Test
    void looksAgainOnlyOnce() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.status("a", "CONNECTING", true);
        w.pass(10_000);
        w.hello(sea(true));
        w.pass(600_000);
        w.net.nothing();
        assertEquals(2, w.net.streams.size());
        assertEquals(List.of(), w.notices);
    }

    // ------------------------------------------------------------ 그 10초 사이

    @Test
    void joiningAnotherServerDoesNotMatter() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(3_000);
        w.enter("mc.stranger.com");
        startsAfter(w, 7_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 같은 서버에 다시 들어갔다가 이번에는 쫓겨났다 */
    @Test
    void backInTheSameServer() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(9_000);
        Joining again = w.enter("sea.example.kr");
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        w.pass(30_000);
        w.net.nothing();
        leave(w, again, LeaveReason.KICKED);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 같은 서버를 다른 이름으로 다시 들어갔고, 그 주소를 찾는 중에 10초가 됐다 */
    @Test
    void backByAnotherNameStillLookingUp() {
        World w = World.online(dir, sea(true));
        w.dns.put("sea.example.kr", "1.2.3.4:25565");
        w.dns.put("play.example.kr", "1.2.3.4:25565");
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(9_800);
        w.worker.hold = true;
        w.join("play.example.kr");
        w.pass(500);
        w.net.nothing();
        w.worker.held.forEach(Runnable::run);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 주소를 끝내 찾지 못하면 다른 서버로 본다 */
    @Test
    void stuckLookupDoesNotHoldTheRestore() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(9_800);
        w.worker.hold = true;
        w.join("play.example.kr");
        startsAfter(w, 1_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /**
     * 다시 켜 달라고 보내자마자 같은 서버에 다시 들어간다: 목록에는 아직 꺼져 있어도 곧 켜져서 게임을 튕겨 낸다 → 먼저 끊는다.
     * 켜졌든 아니든 나중에 나올 때 되돌린다
     */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void backWhileTheStartIsOnItsWay(boolean started) {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        FakeNet.Sent start = w.net.take("POST servers/a/start", RESTORE);
        Joining again = w.join("sea.example.kr");
        assertEquals(Joining.Step.STOPPING, again.step());
        w.run();
        FakeNet.Sent stop = w.net.take("POST servers/a/stop", "{take:true,run:RUN}");
        if (started) {
            w.status("a", "CONNECTING", true);
            start.ok();
        } else {
            start.refuse(409, "{error:limit,message:'동시에 잠수할 수 있는 서버는 2개입니다'}");
        }
        w.pass(1_000);
        assertEquals(Joining.Step.STOPPING, again.step(), "끊었다는 답이 오기 전에는 들어가지 않는다");
        if (started) w.status("a", "STOPPED", false);
        stop.ok();
        w.run();
        w.pass(500);
        assertEquals(Joining.Step.GO, again.step());
        again.entered();
        w.run();
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        w.run();
        assertEquals(List.of("TOOK 바다마을"), w.notices);
        leave(w, again, LeaveReason.BY_HAND);
        startsAfter(w, 10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 켰다는 답은 왔는데 목록에는 아직 보이지 않을 때 들어가도 같다. 2초 넘게 보이지 않으면 꺼진 것이다 */
    @ParameterizedTest
    @ValueSource(longs = {1_999, 2_000})
    void backBeforeTheListShowsIt(long after) {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.pass(after);
        assertEquals(after < 2_000 ? Joining.Step.STOPPING : Joining.Step.GO, w.join("sea.example.kr").step());
        w.run();
        if (after < 2_000) w.net.take("POST servers/a/stop", "{take:true,run:RUN}");
        w.net.nothing();
    }

    /** 나왔다는 말을 우리 서버가 듣지 못한 채 목록의 다른 서버에 들어갔다 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void movedWhileTheSiteWasAway(boolean outage) {
        String wood = server("b", "숲마을", "wood.example.com", STEVE, "STOPPED", false);
        World w = World.online(dir, sea(true), wood);
        Joining j = inside(w);
        w.presence(hold("game", "이 컴퓨터", "a", "sea.example.kr", STEVE));
        if (outage) w.net.stream().drop();
        j.left(LeaveReason.BY_HAND);
        w.run();
        if (outage) w.net.nothing();
        else w.net.take("POST presence", OUT).noAnswer();
        Joining next = w.join("wood.example.com");
        w.pass(2_000);
        assertEquals(Joining.Step.GO, next.step());
        next.entered();
        w.run();
        w.pass(outage ? 15_000 : 3_000);
        // 우리 서버는 아직 이 게임이 앞의 서버에 있는 줄 안다
        if (outage) w.helloWith(",presence:[" + hold("game", "이 컴퓨터", "a", "sea.example.kr", STEVE) + "]", sea(false), wood);
        assertFalse(w.row("a").playingHere());
        assertNull(w.row("a").elsewhere(), "앞의 서버에 남은 표시는 이 게임의 것이다");
        w.net.take("POST presence", "{run:RUN,playing:b}").ok("{ok:true,took:false,leave:false}");
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 스위치를 꺼 두었으면, 나온 서버에 금방 다시 들어가려다 못 들어가도 켜지 않는다 */
    @Test
    void failedReturnWithTheSwitchOff() {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(3_000);
        Joining again = w.join("sea.example.kr");
        w.run();
        again.failed();
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    /** 플레이하는 동안 다른 화면에서 그 잠수를 껐다: 우리 서버가 거절하고, 알림은 띄우지 않는다 */
    @Test
    void turnedOffMeanwhile() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).refuse(409, "{error:turned_off,message:'그 사이 잠수를 꺼서 다시 켜지 않았습니다'}");
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
        assertEquals("그 사이 잠수를 꺼서 다시 켜지 않았습니다", w.row("a").problem());
    }

    /** 게임은 틱마다 나온 것을 알아채서, 자동 재접속이면 "나왔다" 가 다음 "들어간다" 보다 늦게 온다 */
    @Test
    void leftReportedAfterTheNextJoin() {
        World w = World.online(dir, sea(true));
        Joining first = inside(w);
        Joining second = w.join("sea.example.kr");
        w.run();
        assertTrue(w.row("a").playingHere(), "아직 나왔다는 말이 없다");
        first.left(LeaveReason.CLOSED);
        w.run();
        w.net.take("POST presence", OUT).ok();
        w.pass(5_000);
        second.entered();
        w.run();
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        w.pass(30_000);
        w.net.nothing();
        leave(w, second, LeaveReason.BY_HAND);
        startsAfter(w, 10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 앞의 서버에서 나왔다는 말 없이 다음 서버에 들어갔다: 직접 나온 것으로 본다 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void enteredTheNextWithoutLeaving(boolean restore) {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(restore);
        Joining first = inside(w);
        Joining second = w.join("mc.stranger.com");
        w.run();
        second.entered();
        w.run();
        w.net.take("POST presence", OUT).ok();
        assertEquals("mc.stranger.com", w.jamsu.state().current());
        first.left(LeaveReason.KICKED);
        startsAfter(w, 10_000);
        if (restore) w.net.take("POST servers/a/start", RESTORE);
        w.net.nothing();
    }

    /** 사람이 직접 켜거나 끊었으면 그것이 뜻이다 */
    @Test
    void pressedByHandMeanwhile() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(3_000);
        w.jamsu.start("a", false, false, null);
        w.run();
        w.net.take("POST servers/a/start", "{}").refuse(402, "{error:no_license,message:'이용 기간이 없습니다'}");
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    @Test
    void stoppedByHandMeanwhile() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(3_000);
        w.jamsu.stop("a", null);
        w.run();
        w.net.take("POST servers/a/stop", "{}").ok();
        w.pass(60_000);
        w.net.nothing();
    }

    // ------------------------------------------------------------ 켤 수 없을 때

    @Test
    void alreadyOn() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.status("a", "CONNECTING", true);
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    /** 앱이나 다른 컴퓨터의 게임이 들어가 있으면 켜지 않는다 — 켜면 그쪽이 튕긴다 */
    @ParameterizedTest
    @ValueSource(strings = {"app", "game", "other"})
    void someoneElseIsThere(String holder) {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.presence(hold(holder, "다른 곳", holder.equals("game") ? "a" : null, "sea.example.kr", STEVE));
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    @Test
    void entryIsGone() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.event("entryRemoved", "{id:a}");
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    @Test
    void refused() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).refuse(402, "{error:no_license,message:'이용 기간이 끝났습니다'}");
        w.run();
        assertEquals(List.of("RESTORE_FAILED 바다마을 / no_license"), w.notices);
        assertEquals("no_license", w.row("a").problem());
        w.pass(600_000);
        w.net.nothing();
    }

    /** 화면이 모르는 까닭은 서버가 적은 글 그대로 */
    @Test
    void refusedInTheServersWords() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).refuse(409, "{error:limit,message:'동시에 잠수할 수 있는 서버는 2개입니다'}");
        w.run();
        assertEquals(List.of("RESTORE_FAILED 바다마을 / 동시에 잠수할 수 있는 서버는 2개입니다"), w.notices);
    }

    /** 나왔다는 말이 닿기 전에 켜면 우리 서버는 아직 게임 중인 줄 알고 거절한다 */
    @Test
    void waitsUntilTheServerKnowsWeLeft() {
        World w = World.online(dir, sea(true));
        Joining j = inside(w);
        j.left(LeaveReason.BY_HAND);
        w.run();
        FakeNet.Sent out = w.net.take("POST presence", OUT);
        w.pass(12_000);
        w.net.nothing();
        out.ok();
        w.run();
        w.net.take("POST servers/a/start", RESTORE);
    }

    // ------------------------------------------------------------ 우리 서버에 닿지 못할 때

    /** 10초 뒤부터 5분까지 */
    @ParameterizedTest
    @ValueSource(longs = {120_000, 310_000})
    void waitsForTheConnection(long ms) {
        World w = World.online(dir, sea(true));
        Joining j = inside(w);
        w.net.stream().drop();
        w.run();
        j.left(LeaveReason.LOST);
        w.pass(ms);
        w.net.nothing();
        w.hello(sea(false));
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(List.of("RESTORED 바다마을"), w.notices);
    }

    /** 나왔다고 알린 뒤에 끊겼다: 그 사이 바뀐 것을 모르니 다시 붙어 목록을 받고 나서 켠다 */
    @Test
    void waitsForAFreshList() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.net.stream().drop();
        w.pass(60_000);
        w.net.nothing();
        w.hello(sea(false));
        w.net.take("POST servers/a/start", RESTORE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void givesUpAfterFiveMinutes(boolean told) {
        World w = World.online(dir, sea(true));
        Joining j = inside(w);
        if (told) leave(w, j, LeaveReason.LOST);
        w.net.stream().drop();
        w.run();
        if (!told) j.left(LeaveReason.LOST);
        w.pass(310_001);
        w.hello(sea(false));
        if (!told) w.net.take("POST presence", OUT).ok();
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    @Test
    void triesAgainWithoutAnAnswer() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).noAnswer();
        startsAfter(w, 5_000);
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(List.of("RESTORED 바다마을"), w.notices);
    }

    /** 답은 못 받았지만 실제로는 켜졌다 */
    @Test
    void startedWithoutAnAnswer() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).noAnswer();
        w.status("a", "CONNECTING", true);
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of("RESTORED 바다마을"), w.notices);
    }

    /** 연결을 끊었으면 되돌릴 수도 없다 */
    @Test
    void unlinkedMeanwhile() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.jamsu.unlink();
        w.run();
        w.net.take("POST logout", null).ok();
        w.pass(60_000);
        w.net.nothing();
        assertEquals(List.of(), w.notices);
    }

    /** 켜 달라고 했더니 이 기기의 연결이 풀려 있다: 되돌리지 못했다고 따로 말하지 않는다 */
    @Test
    void unlinkedOnTheWeb() {
        World w = World.online(dir, sea(true));
        leave(w, inside(w), LeaveReason.BY_HAND);
        w.pass(10_000);
        w.net.take("POST servers/a/start", RESTORE).refuse(401, "{error:login_required,message:'다시 로그인해 주세요'}");
        w.run();
        assertEquals(List.of("UNLINKED"), w.notices);
    }

    /** 들어가 있는 동안 연결을 끊었다가 다시 했다. 우리 서버는 앞의 연결에서 끊은 것을 잊었다 */
    @Test
    void linkedAgainMeanwhile() {
        World w = World.online(dir, sea(true));
        Joining j = inside(w);
        w.jamsu.unlink();
        w.run();
        w.net.take("POST logout", null).ok();
        w.jamsu.link("K7PM-4XQD", null);
        w.run();
        w.net.waiting.remove(0).ok("{ok:true,token:tok2,member:{name:'홍길동'}}");
        w.run();
        w.hello(sea(false));
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        leave(w, j, LeaveReason.BY_HAND);
        startsAfter(w, 10_000);
        w.net.take("POST servers/a/start", RESTORE);
    }

    // ------------------------------------------------------------ 게임을 끌 때

    /** 끝났는지 (여러 번 불러도 한 번으로 센다) */
    private static Set<String> closing(World w) {
        Set<String> done = new HashSet<>();
        w.jamsu.closing(() -> done.add("끝"));
        w.run();
        return done;
    }

    @Test
    void closeWhileInside() {
        World w = World.online(dir, sea(true));
        inside(w);
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).ok();
        assertEquals(1, w.net.streams.size());
        w.net.nothing();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).ok();
        assertEquals(Set.of(), done);
        w.run();
        assertEquals(Set.of("끝"), done);
    }

    @Test
    void closeWhileInsideWithTheSwitchOff() {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        inside(w);
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.nothing();
        assertEquals(Set.of("끝"), done);
    }

    /** 나온 지 10초가 되기 전에 게임을 껐다 */
    @Test
    void closeBeforeTheTenSeconds() {
        World w = World.online(dir, sea(true));
        Joining j = inside(w);
        j.left(LeaveReason.BY_HAND);
        w.run();
        FakeNet.Sent out = w.net.take("POST presence", OUT);
        Set<String> done = closing(w);
        w.net.nothing();
        out.ok();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(Set.of("끝"), done);
    }

    /** 게임을 끄면 게임 쪽은 나왔다고 하고 바로 {@link Jamsu#close} 를 부른다 — 그 사이에 뒤의 스레드는 아무것도 하지 못했다 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void closeRightAfterLeaving(boolean entered) {
        World w = World.online(dir, sea(true));
        Joining j = entered ? inside(w) : stopped(w);
        if (entered) j.left(LeaveReason.BY_HAND);
        else j.cancel();
        Set<String> done = closing(w);
        if (entered) w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.net.nothing();
        w.run();
        assertEquals(Set.of("끝"), done);
        w.pass(60_000);
        w.net.nothing();
    }

    /** 끊고 들어가는 중에 게임을 껐다 */
    @Test
    void closeWhileJoining() {
        World w = World.online(dir, sea(true));
        w.jamsu.setRestore(false);
        stopped(w);
        Set<String> done = closing(w);
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(Set.of("끝"), done);
    }

    @Test
    void closeJustPlaying() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.nothing();
        assertEquals(Set.of("끝"), done);
    }

    @Test
    void closeWithNothingToSay() {
        World w = World.online(dir, sea(true));
        w.enter("mc.stranger.com");
        assertEquals(Set.of("끝"), closing(w));
        assertEquals(Joining.Step.GO, w.join("sea.example.kr").step(), "꺼지는 중에는 기다리지 않는다");
        w.run();
        w.net.nothing();
    }

    @Test
    void closeNotLinked() {
        World w = new World(dir, null);
        assertEquals(Set.of("끝"), closing(w));
    }

    /** 나왔다는 말에 답이 없으면 1.5초까지만 기다린다 */
    @Test
    void closeJustPlayingWithoutAnAnswer() {
        World w = World.online(dir, sea(false));
        w.enter("sea.example.kr");
        w.net.take("POST presence", IN).ok("{ok:true,took:false,leave:false}");
        Set<String> done = closing(w);
        w.pass(1_499);
        assertEquals(Set.of(), done);
        w.pass(1);
        assertEquals(Set.of("끝"), done);
    }

    @Test
    void closeInsideWithoutAnAnswer() {
        World w = World.online(dir, sea(true));
        inside(w);
        w.presence(hold("game", "게임 · 26.4.1 (Windows)", "a", "sea.example.kr", STEVE)); // 이 게임의 표시가 아직 남아 있다
        Set<String> done = closing(w);
        w.pass(1_500);
        w.net.take("POST presence", OUT);
        w.net.take("POST servers/a/start", RESTORE);
        w.pass(1_499);
        assertEquals(Set.of(), done);
        w.pass(1);
        assertEquals(Set.of("끝"), done);
    }

    /** 우리 서버가 꺼져 있다: 바로 거절되면 바로 끝낸다 */
    @Test
    void closeUnreachable() {
        World w = World.online(dir, sea(true));
        inside(w);
        w.net.stream().drop();
        w.run();
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).noAnswer();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).noAnswer();
        w.run();
        assertEquals(Set.of("끝"), done);
        assertEquals(1, w.net.streams.size(), "꺼지는 중에는 다시 붙지 않는다");
    }

    /** 방금 알림이 닿지 못했어도 끌 때는 기다리지 않고 한 번 더 해 본다 */
    @Test
    void closeRightAfterALostNotice() {
        World w = World.online(dir, sea(true));
        inside(w);
        w.pass(60_000);
        w.net.take("POST presence", IN).noAnswer();
        w.run();
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).ok();
        w.net.nothing();
        w.run();
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(Set.of("끝"), done);
    }

    /** 잠수가 꺼지기를 기다리는 화면에서 게임을 껐다: 꺼진 것을 보고 다시 켠다 */
    @Test
    void closeOnTheWaitScreen() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        FakeNet.Sent stop = w.net.take("POST servers/a/stop", "{take:true,run:RUN}");
        j.cancel();
        Set<String> done = closing(w);
        assertEquals(Set.of(), done);
        stop.ok();
        w.status("a", "STOPPED", false);
        w.net.take("POST servers/a/start", RESTORE).ok();
        w.run();
        assertEquals(Set.of("끝"), done);
    }

    /** 기다리다 취소했는데 잠수가 늦게 꺼졌다 */
    @Test
    void cancelledBeforeASlowStop() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}").ok();
        j.cancel();
        w.pass(10_000);
        w.hello(sea(true)); // 새로 붙어 봐도 아직 켜져 있다
        w.pass(1_000);
        w.net.nothing();
        w.status("a", "STOPPED", false);
        w.net.take("POST servers/a/start", RESTORE);
    }

    /** 끝내 꺼지지 않으면 3초만 기다린다 */
    @Test
    void closeOnTheWaitScreenWithoutNews() {
        World w = World.online(dir, sea(true));
        Joining j = w.join("sea.example.kr");
        w.run();
        w.net.take("POST servers/a/stop", "{take:true,run:RUN}");
        j.cancel();
        Set<String> done = closing(w);
        w.pass(2_999);
        assertEquals(Set.of(), done);
        w.pass(1);
        assertEquals(Set.of("끝"), done);
        w.net.nothing();
    }

    /** 게임을 켠 채로 웹에서 넘겨받았는데 나오기 전에 껐다 */
    @Test
    void closeWhenTaken() {
        World w = World.online(dir, sea(true));
        inside(w);
        w.event("takeover", "{sid:a}");
        Set<String> done = closing(w);
        w.net.take("POST presence", OUT).ok();
        w.run();
        w.net.nothing();
        assertEquals(Set.of("끝"), done);
        assertNull(w.row("a").problem());
        assertFalse(w.row("a").playingHere());
    }
}
