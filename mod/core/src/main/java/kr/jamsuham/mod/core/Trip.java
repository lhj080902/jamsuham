package kr.jamsuham.mod.core;

import java.net.InetSocketAddress;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** {@link Joining} 하나. 기다리는 화면이 볼 단계만 여기서 답하고, 할 일은 {@link Play} 가 일꾼 스레드에서 정한다 */
final class Trip implements Joining {
    /** 뒤의 스레드가 멈춰 있어도 이만큼 지나면 들어간다 (다시 붙기 2초 + 주소 찾기 1초 + 끊기 8초보다 조금 길게) */
    private static final long LIMIT_MS = 12_000;

    private record Stage(Step step, String name) {}

    /** 들어가며 끊으라고 한 잠수 하나 */
    static final class Cut {
        final String name;
        boolean failed;
        /** 켜 달라고 한 것이 아직 목록에 보이지 않을 때 끊었다: 답이 와야 목록의 꺼짐을 믿는다 */
        boolean early;
        /** 꺼진 것을 본 때 (아직이면 0) */
        long offAt;

        Cut(String name, boolean early) {
            this.name = name;
            this.early = early;
        }
    }

    final String address;
    final String key;
    /** 들어갈 때의 게임 계정 */
    final String account;
    final long startedAt;
    private final Jamsu jamsu;
    private volatile Stage stage;
    /** {@link #step} 이 마지막으로 답한 것. 그 사이 바뀌어도 {@link #serverName} 은 같은 때의 것을 답한다 */
    private Stage seen;
    /** 끝났다. 게임 스레드만 만진다 */
    boolean over;

    // ------- 아래는 일꾼 스레드만 만진다
    /** 서버가 옮겨서 온 것이면 그 앞의 것. 들어가고 나면 null */
    Trip from;
    /** 화면에 보일 주소. 옮겨 왔으면 처음 들어간 곳 */
    String shown;
    /** 지금 들어가 있는 목록의 서버 */
    String sid;
    /** 옮겨 오기 전의 서버. 주소로 맞는 서버가 없으면 아직 거기 있는 것으로 본다 */
    String base;
    final Map<String, Cut> cuts = new LinkedHashMap<>();
    long cutAt;
    /** 이 게임 때문에 끊긴 잠수. 나올 때 되돌린다 */
    final Set<String> took = new LinkedHashSet<>();
    /** 끊고 들어왔다고 알렸다 */
    boolean noticed;
    /** 잠수에게 넘겨주기로 한 서버의 이름 (아니면 null) */
    String taken;
    /** 주소마다 찾은 실제 주소. 찾는 중이면 null 이 들어 있다 */
    final Map<String, Optional<InetSocketAddress>> found = new HashMap<>();
    /** 주소를 찾기를 이때까지만 기다린다 (아직 정하지 않았으면 0) */
    long lookUntil;
    /** 끝난 때 (아직이면 0) */
    long endedAt;
    /** 나온 까닭. 들어가지 못한 것이면 null */
    LeaveReason reason;

    /** @param step 게임 스레드에서 바로 정한 첫 단계 */
    Trip(Jamsu jamsu, String address, String key, String account, long now, Step step, String name) {
        this.jamsu = jamsu;
        this.address = address;
        this.key = key;
        this.account = account;
        startedAt = now;
        shown = address;
        stage = seen = new Stage(step, name);
    }

    @Override
    public Step step() {
        if (jamsu.now() >= startedAt + LIMIT_MS) show(Step.GO, null);
        seen = stage;
        return seen.step;
    }

    @Override
    public String serverName() {
        return seen.name;
    }

    /** 단계를 바꾼다. 들어가도 된다고 한 뒤로는 바뀌지 않는다 — 게임이 이미 들어가고 있다 */
    synchronized void show(Step step, String name) {
        if (stage.step != Step.GO) stage = new Stage(step, name);
    }

    boolean going() {
        return stage.step == Step.GO;
    }

    @Override
    public void skip() {
        show(Step.GO, null);
    }

    @Override
    public void cancel() {
        left(LeaveReason.LOST);
    }

    @Override
    public void failed() {
        left(LeaveReason.LOST);
    }

    @Override
    public void entered() {
        jamsu.work(() -> jamsu.play.entered(this));
    }

    @Override
    public void left(LeaveReason reason) {
        if (over) return;
        over = true;
        jamsu.work(() -> jamsu.play.ended(this, reason));
    }
}
