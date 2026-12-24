package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 시험용 세상 하나: 진짜 {@link Jamsu} 에 손으로 돌리는 시계, 가짜 우리 서버, 가짜 게임을 붙였다 */
final class World implements GameHooks {
    static final UUID STEVE = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final UUID ALEX = UUID.fromString("22222222-2222-4222-8222-222222222222");

    final ManualWorker worker = new ManualWorker();
    final FakeNet net = new FakeNet();
    final Path file;
    final Jamsu jamsu;

    /** 게임 스레드가 할 일 */
    private final ArrayDeque<Runnable> game = new ArrayDeque<>();
    /** "TOOK 바다마을" 처럼 */
    final List<String> notices = new ArrayList<>();
    /** "바다마을 여기서" · "바다마을 밖에서" */
    final List<String> leaves = new ArrayList<>();
    final List<String> logs = new ArrayList<>();
    /** 주소 → 실제 IP:포트. 없는 것은 못 찾는다 */
    final Map<String, String> dns = new HashMap<>();
    /** 찾아본 주소 */
    final List<String> lookups = new ArrayList<>();
    int changes;
    UUID account = STEVE;

    /** @param token null 이면 연결 전 */
    World(Path dir, String token) {
        file = dir.resolve("mod.json");
        try {
            if (token != null) Files.writeString(file, "{\"token\":\"" + token + "\"}");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        jamsu = new Jamsu(new Jamsu.Config(URI.create("https://jamsucraft.example"), file, "26.4.1", "1.0.0", "Windows"), () -> account, this, worker, net);
        run();
    }

    /** 연결돼 있고 [servers] 가 목록에 있는 세상. 계정은 Steve 와 Alex 둘 */
    static World online(Path dir, String... servers) {
        World w = new World(dir, "tok");
        w.hello(servers);
        w.changes = 0;
        return w;
    }

    // ------------------------------------------------------------ 우리 서버가 보내는 것

    static String server(String id, String name, String address, UUID account, String state, boolean on) {
        return "{id:'" + id + "',name:'" + name + "',address:'" + address + "'" + (account == null ? "" : ",account:'" + account + "'")
                + ",on:" + on + ",status:" + status(state) + "}";
    }

    static String status(String state) {
        return "{state:" + state + ",message:'글 " + state + "',reconnectCount:0,totalOnlineMs:0}";
    }

    static String accounts() {
        return "[{uuid:'" + STEVE + "',name:Steve,needsLogin:false},{uuid:'" + ALEX + "',name:Alex,needsLogin:false}]";
    }

    /** 보통 회원의 hello */
    void hello(String... servers) {
        helloWith("", servers);
    }

    /** [more] = 바꾸거나 더할 것 (예: ",ops:true") */
    void helloWith(String more, String... servers) {
        net.stream().event("hello", "{api:1,version:'3.10.0',serverTime:" + worker.clock() + ",member:{id:m1,name:'홍길동'},admin:false,owner:false,ops:false,accounts:"
                + accounts() + ",license:{active:true,source:license,until:1900000000000,forever:false,sessions:2,reason:null,limit:2},servers:["
                + String.join(",", servers) + "],presence:[]" + more + "}");
        run();
    }

    void status(String sid, String state, boolean on) {
        net.stream().event("status", "{sid:'" + sid + "',status:" + status(state) + ",on:" + on + "}");
        run();
    }

    void event(String name, String json) {
        net.stream().event(name, json);
        run();
    }

    static String hold(String holder, String label, String sid, String address, UUID account) {
        return "{key:'" + address + "|" + account + "',address:'" + address + "',holder:" + holder + ",label:'" + label + "',since:1"
                + (sid == null ? "" : ",sid:'" + sid + "'") + ",account:'" + account + "'}";
    }

    void presence(String... holds) {
        event("presence", "{presence:[" + String.join(",", holds) + "]}");
    }

    // ------------------------------------------------------------ 시간과 차례

    /** 쌓인 일을 모두 한다 (시계는 그대로) */
    void run() {
        for (int i = 0; worker.step() || playGame(); i++) assertTrue(i < 10_000, "일이 끝나지 않는다");
    }

    private boolean playGame() {
        Runnable task = game.poll();
        if (task != null) task.run();
        return task != null;
    }

    /** 시계를 [ms] 돌린다. 그 사이의 예약된 일을 차례대로 한다 */
    void pass(long ms) {
        long until = worker.now() + ms;
        run();
        while (worker.skipTo(until)) run();
        run();
    }

    // ------------------------------------------------------------ 게임이 하는 것

    /** 서버에 들어가려고 한다. 돌려준 것의 {@link Joining#step()} 은 뒤의 스레드가 일하기 전의 답이다 */
    Joining join(String address) {
        return jamsu.join(address, null);
    }

    /** 아무것도 끊을 것이 없는 서버에 들어간다 */
    Joining enter(String address) {
        Joining j = jamsu.join(address, null);
        run();
        assertEquals(Joining.Step.GO, j.step());
        j.entered();
        run();
        return j;
    }

    State.Server row(String id) {
        return jamsu.state().server(id);
    }

    // ------------------------------------------------------------ GameHooks

    @Override
    public void run(Runnable task) {
        game.add(task);
    }

    @Override
    public void changed() {
        changes++;
    }

    @Override
    public void leave(String serverName, boolean startedHere) {
        leaves.add(serverName + (startedHere ? " 여기서" : " 밖에서"));
    }

    @Override
    public void notice(Notice notice, String... values) {
        notices.add((notice + " " + String.join(" / ", values)).trim());
    }

    @Override
    public InetSocketAddress resolve(String address) {
        lookups.add(address);
        String found = dns.get(address);
        if (found == null) return null;
        int colon = found.lastIndexOf(':');
        return new InetSocketAddress(found.substring(0, colon), Integer.parseInt(found.substring(colon + 1)));
    }

    @Override
    public void log(String message, Throwable error) {
        logs.add(message + (error == null ? "" : " " + error));
    }
}
