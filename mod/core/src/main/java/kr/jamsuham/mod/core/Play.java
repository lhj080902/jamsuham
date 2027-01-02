package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.net.InetSocketAddress;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 게임이 서버에 들어가고 나올 때 할 일 (설계 4.1 ~ 4.5). 모두 일꾼 스레드에서 부른다.
 * 일어난 일은 적어 두기만 하고, 그때마다 {@link #settle} 이 지금 모습을 보고 아직 하지 않은 일을 한다 — 소식·답·시간이 어떤 차례로 와도 되게.
 */
final class Play {
    /** 끊겨 있으면 다시 붙기를 기다리는 시간 */
    private static final long LINK_MS = 2_000;
    private static final long LOOK_MS = 1_000;
    private static final long STOP_MS = 8_000;
    /** 잠수가 꺼진 것을 본 뒤, 그 마인크래프트 서버도 나간 것을 알 때까지 */
    private static final long OFF_MS = 500;
    /** 플레이 중을 다시 알리는 사이 (우리 서버는 2분 30초 소식이 없으면 끝난 것으로 본다) */
    private static final long BEAT_MS = 60_000;
    /** 답을 받지 못했을 때 다시 보내는 사이 */
    private static final long AGAIN_MS = 5_000;
    /** 나온 뒤 잠수를 다시 켜기까지. 바로 켜면 "이미 접속 중" 으로 거절하는 서버에서 끝없이 되풀이된다 */
    private static final long BACK_MS = 10_000;
    private static final long GIVE_UP_MS = 300_000;
    /** 이 게임에서 이어받기를 누른 것으로 보는 시간 */
    private static final long HERE_MS = 20_000;
    /** 게임을 끌 때 나왔다는 답을 기다리는 시간과 모두 합친 시간 */
    private static final long CLOSE_TELL_MS = 1_500;
    static final long CLOSE_MS = 3_000;

    private enum Same { YES, NO, LOOKING }

    /** 다시 켤 잠수 하나 */
    private static final class Back {
        /** 스위치를 꺼 두었어도 켠다 (끊어 놓고 들어가지 못했다) */
        final boolean always;
        long at;
        final long until;
        /** 끊으라고 한 것이 꺼지기를 아직 기다린다 (들어가기 전에 그만두었다). 꺼진 것을 봤으면 null */
        Trip.Cut cut;
        boolean sending;
        /** 보냈는데 답을 받지 못했다 — 켜졌을 수도 있다 */
        boolean unsure;
        /** 켜지 않기로 하기 전에 새로 붙어 확인했다 */
        boolean checked;

        Back(boolean always, long at, Trip.Cut cut) {
            this.always = always;
            this.at = at;
            this.cut = cut;
            until = at + GIVE_UP_MS;
        }
    }

    private final Jamsu jamsu;
    private final Worker worker;
    private final GameHooks hooks;

    /** 들어가는 중인 것 */
    private Trip going;
    /** 들어가 있는 것 */
    private Trip inside;
    private final Map<String, Back> backs = new LinkedHashMap<>();
    /** 우리 서버가 모른다고 한 서버. 목록이 바뀔 때까지 묻지 않는다 */
    private final Set<String> gone = new HashSet<>();

    /** 우리 서버가 이 게임이 들어가 있다고 알고 있을 수 있는 서버. 답을 받지 못하면 둘 이상일 수 있다 */
    private Set<String> held = Set.of();
    /** 마지막으로 알리고 답까지 받은 것 */
    private String told;
    /** 바뀐 것이 없어도 한 번 더 알린다 */
    private boolean again;
    /** 답을 기다리는 알림 */
    private Object telling;
    private long beatAt;
    private long tellAfter;

    /** 이 게임에서 마지막으로 이어받기를 누른 서버와 그때 */
    private String takeSid;
    private long takeAt;

    /** 게임이 꺼지는 중이면 다 했을 때 부를 것 (여러 번 부를 수 있다) */
    private Runnable closing;
    private long closeAt;

    Play(Jamsu jamsu, Worker worker, GameHooks hooks) {
        this.jamsu = jamsu;
        this.worker = worker;
        this.hooks = hooks;
    }

    // ------------------------------------------------------------ 보이는 것

    String current() {
        return inside == null ? null : inside.shown;
    }

    /** 지금 이 게임이 들어가 있는 목록의 서버 */
    boolean here(String sid) {
        return inside != null && sid.equals(inside.sid);
    }

    /** 이 서버에 적힌 "게임" 표시가 이 게임의 것인지. 나온 뒤에도 우리 서버가 알 때까지는 그렇다 */
    boolean ours(String sid) {
        return here(sid) || held.contains(sid);
    }

    // ------------------------------------------------------------ 게임에서 일어난 일

    void join(Trip trip, Joining before) {
        Trip from = before != null && (before == going || before == inside) ? (Trip) before : null;
        if (going != null && going != from) finish(going, null);
        trip.from = from;
        going = trip;
        jamsu.wake(LINK_MS);
    }

    void entered(Trip trip) {
        if (trip != going) return;
        Trip last = inside;
        for (Trip t = trip.from; t != null; t = t.from) if (t == last) last = null;
        carry(trip);
        going = null;
        inside = trip;
        // 나왔다는 말 없이 다른 서버에 들어갔다
        if (last != null) finish(last, LeaveReason.BY_HAND);
        if (trip.taken != null) leave(trip);
    }

    /** 옮겨 온 곳이 목록의 다른 서버가 아니면, 앞의 서버에 그대로 있는 것으로 본다 */
    private void carry(Trip trip) {
        Trip from = trip.from;
        trip.from = null;
        if (from == null) return;
        carry(from);
        String before = match(from);
        String now = match(trip);
        if (now != null && !now.equals(before)) return;
        trip.base = before;
        trip.shown = from.shown;
        trip.took.addAll(from.took);
        trip.noticed = from.noticed;
        trip.taken = from.taken;
    }

    void ended(Trip trip, LeaveReason reason) {
        if (trip == going) finish(trip, null);
        if (trip != inside) return;
        if (trip.taken != null) jamsu.notice(Notice.LEFT_FOR_AFK, trip.taken);
        finish(trip, reason);
    }

    /** @param reason null 이면 들어가지 못한 것 */
    private void finish(Trip trip, LeaveReason reason) {
        // 들어가 있던 곳에서 옮겨 가지 못했으면 거기서 나온 것이다
        if (trip == inside && reason == null) reason = LeaveReason.LOST;
        if (trip == going) going = null;
        if (trip == inside) inside = null;
        trip.endedAt = worker.now();
        trip.reason = reason;
        for (String sid : trip.took) backLater(trip, sid);
        if (trip.from != null) finish(trip.from, reason);
    }

    // ------------------------------------------------------------ 우리 서버에서 온 것

    /** 새로 붙었다. 우리 서버가 다시 켜진 것이면 이 게임이 어디 있는지 잊었다 */
    void hello() {
        told = null;
        tellAfter = 0;
        gone.clear();
    }

    void listChanged() {
        gone.clear();
    }

    /** [sid] 는 이제 잠수가 이어 간다 */
    void takeover(String sid) {
        if (sid == null) return;
        if (here(sid)) {
            if (inside.taken != null) return; // 벌써 나가라고 했다
            inside.taken = jamsu.model.entry(sid).title();
            leave(inside);
            return;
        }
        for (Trip t = going; t != null; t = t.from) t.took.remove(sid);
        again = true;
    }

    private void leave(Trip trip) {
        String name = trip.taken;
        boolean startedHere = trip.sid != null && trip.sid.equals(takeSid) && worker.now() - takeAt <= HERE_MS;
        jamsu.tell(() -> {
            if (!trip.over) hooks.leave(name, startedHere);
        });
    }

    /** 사람이 직접 시작·끊기를 눌렀다. 저절로 되돌리지 않는다 */
    void pressed(String sid, boolean take) {
        backs.remove(sid);
        if (!take) return;
        takeSid = sid;
        takeAt = worker.now();
    }

    /** 연결이 풀렸다. 새로 연결하면 {@link #hello} 부터 다시 한다 */
    void forget() {
        backs.clear();
        telling = null;
    }

    void close(Runnable done) {
        closing = done;
        closeAt = worker.now();
        tellAfter = 0;
        if (going != null) finish(going, null);
        if (inside != null) finish(inside, LeaveReason.BY_HAND);
        jamsu.wake(CLOSE_TELL_MS);
        jamsu.wake(CLOSE_MS);
    }

    // ------------------------------------------------------------ 지금 할 일

    void settle() {
        keepOff();
        if (going != null) advance(going);
        if (inside != null) {
            inside.sid = match(inside);
            if (inside.sid != null && inside.took.contains(inside.sid) && !inside.noticed) {
                inside.noticed = true;
                jamsu.notice(Notice.TOOK, jamsu.model.entry(inside.sid).title());
            }
        }
        tellPlaying();
        if (closing == null) turnBackOn();
        else finishClosing();
    }

    private void finishClosing() {
        long now = worker.now();
        boolean left = telling == null && (held.isEmpty() || now < tellAfter) || now >= closeAt + CLOSE_TELL_MS;
        if (left) turnBackOn();
        if (left && backs.isEmpty() || now >= closeAt + CLOSE_MS) closing.run();
    }

    /** 들어가기 전에 끊을 잠수를 끊고, 다 됐으면 들어가게 한다 */
    private void advance(Trip trip) {
        long now = worker.now();
        boolean online = jamsu.link == State.Link.ONLINE;
        if (online && trip.lookUntil == 0) {
            trip.lookUntil = now + LOOK_MS;
            jamsu.wake(LOOK_MS);
        }
        if (trip.going()) return;
        if (!online && trip.cuts.isEmpty()) {
            if (jamsu.link != State.Link.CONNECTING || now >= trip.startedAt + LINK_MS) trip.show(Joining.Step.GO, null);
            return;
        }

        boolean looking = false;
        for (Model.Entry e : jamsu.model.entries()) {
            if (!jamsu.on(e) || trip.cuts.containsKey(e.id())) continue;
            Same same = same(trip, e);
            if (same == Same.YES) cut(trip, e);
            else if (same == Same.LOOKING && now < trip.lookUntil) looking = true;
        }

        String stopping = null;
        for (Map.Entry<String, Trip.Cut> x : trip.cuts.entrySet()) {
            Trip.Cut cut = x.getValue();
            Model.Entry e = jamsu.model.entry(x.getKey());
            if (cut.offAt == 0 && !cut.early && (e == null || !e.on())) {
                cut.offAt = now;
                jamsu.wake(OFF_MS);
            }
            boolean done = cut.failed || cut.offAt != 0 && now >= cut.offAt + OFF_MS;
            if (!done && stopping == null) stopping = cut.name;
        }
        if (stopping != null && now < trip.cutAt + STOP_MS) trip.show(Joining.Step.STOPPING, stopping);
        else if (looking) trip.show(Joining.Step.CHECKING, null);
        else trip.show(Joining.Step.GO, null);
    }

    private void cut(Trip trip, Model.Entry e) {
        if (trip.cuts.isEmpty()) {
            trip.cutAt = worker.now();
            jamsu.wake(STOP_MS);
        }
        Trip.Cut cut = new Trip.Cut(e.title(), !e.on());
        trip.cuts.put(e.id(), cut);
        trip.took.add(e.id());
        JsonObject body = new JsonObject();
        body.addProperty("take", true);
        body.addProperty("run", jamsu.run);
        jamsu.act(e.id(), false, body, Jamsu.REQUEST_MS, r -> {
            cut.failed = !r.ok();
            cut.early = false;
        });
    }

    // ------------------------------------------------------------ 같은 서버인지

    /** 들어가 있는 곳이 목록의 어느 서버인지. 여럿이면 지금 켜진 것(먼저 물러나게 해야 한다), 우리가 끊은 것, 주소가 똑같은 것 차례 */
    private String match(Trip trip) {
        String best = null;
        int most = -1;
        for (Model.Entry e : jamsu.model.entries()) {
            if (gone.contains(e.id()) || same(trip, e) != Same.YES) continue;
            int rank = (e.on() ? 4 : 0) + (trip.took.contains(e.id()) ? 2 : 0) + (e.key().equals(trip.key) ? 1 : 0);
            if (rank <= most) continue;
            best = e.id();
            most = rank;
        }
        if (best != null) return best;
        return trip.base == null || gone.contains(trip.base) || jamsu.model.entry(trip.base) == null ? null : trip.base;
    }

    private Same same(Trip trip, Model.Entry e) {
        if (trip.account == null || !trip.account.equals(e.account())) return Same.NO;
        if (trip.key.equals(e.key())) return Same.YES;
        if (!Address.maybeSame(trip.key, e.key())) return Same.NO;
        Optional<InetSocketAddress> a = look(trip, trip.key, trip.address);
        Optional<InetSocketAddress> b = look(trip, e.key(), e.address());
        if (a == null || b == null) return Same.LOOKING;
        return Address.sameEndpoint(a.orElse(null), b.orElse(null)) ? Same.YES : Same.NO;
    }

    /** 실제 주소. 찾는 중이면 null */
    private Optional<InetSocketAddress> look(Trip trip, String key, String address) {
        if (!trip.found.containsKey(key)) {
            trip.found.put(key, null);
            worker.aside(() -> {
                InetSocketAddress at = null;
                try {
                    at = hooks.resolve(address);
                } catch (Throwable t) {
                    hooks.log("주소를 찾다가 오류가 났습니다", t);
                }
                Optional<InetSocketAddress> result = Optional.ofNullable(at);
                jamsu.work(() -> trip.found.put(key, result));
            });
        }
        return trip.found.get(key);
    }

    // ------------------------------------------------------------ 플레이 중 알림

    /** 어디에 있는지 우리 서버에 알린다. 앞의 말이 늦게 처리돼 뒤의 말을 덮지 않게 한 번에 하나씩 보낸다 */
    private void tellPlaying() {
        long now = worker.now();
        if (telling != null || now < tellAfter || jamsu.link != State.Link.ONLINE && closing == null) return;
        // 넘겨주기로 했으면 나갈 때까지 아무 말도 하지 않는다
        if (inside != null && inside.taken != null) return;
        Trip trip = inside;
        String sid = trip == null ? null : trip.sid;
        if (!again && (sid == null ? held.isEmpty() : sid.equals(told) && now < beatAt)) return;

        Set<String> before = held;
        Object mine = new Object();
        telling = mine;
        again = false;
        if (sid != null) {
            held = new HashSet<>(before);
            held.add(sid);
        }
        JsonObject body = new JsonObject();
        body.addProperty("run", jamsu.run);
        body.addProperty("playing", sid);
        jamsu.request("POST", "presence", body, Jamsu.REQUEST_MS, r -> {
            if (telling != mine) return; // 그 사이 연결이 풀렸다
            telling = null;
            if (r.ok()) {
                held = sid == null ? Set.of() : Set.of(sid);
                told = sid;
                beatAt = worker.now() + BEAT_MS;
                jamsu.wake(BEAT_MS);
                for (String left : before) if (!left.equals(sid)) jamsu.model.release(left);
                if (sid == null) return;
                if (Json.flag(r.value(), "took")) {
                    if (trip.endedAt == 0) trip.took.add(sid);
                    else backLater(trip, sid);
                }
                if (Json.flag(r.value(), "leave")) takeover(sid);
            } else if (sid != null && "not_found".equals(r.code())) {
                gone.add(sid);
                held = before;
            } else {
                tellAfter = worker.now() + AGAIN_MS;
                jamsu.wake(AGAIN_MS);
            }
        });
    }

    // ------------------------------------------------------------ 되돌리기

    private void backLater(Trip trip, String sid) {
        if (trip.taken != null || trip.reason != null && !trip.reason.restores) return;
        long at = trip.endedAt + BACK_MS;
        backs.put(sid, new Back(trip.reason == null, at, trip.cuts.get(sid)));
        jamsu.wake(at - worker.now());
    }

    /** 같은 서버에 다시 들어가면 켜지 않고, 나중에 나올 때 되돌린다 */
    private void keepOff() {
        for (String sid : List.copyOf(backs.keySet())) {
            Model.Entry e = jamsu.model.entry(sid);
            for (Trip t : new Trip[] {going, inside}) {
                if (e == null || t == null || same(t, e) != Same.YES) continue;
                // 스위치를 꺼 두었으면 켜지 않을 것이었다. 이번에 못 들어가도 켜지 않는다
                if (backs.remove(sid).always || jamsu.restore) t.took.add(sid);
                break;
            }
        }
    }

    private void turnBackOn() {
        long now = worker.now();
        for (String sid : List.copyOf(backs.keySet())) {
            Back back = backs.get(sid);
            Model.Entry e = jamsu.model.entry(sid);
            if (back.cut != null && (back.cut.failed || e == null || !e.on())) back.cut = null;
            if (back.sending || closing == null && now < back.at) continue;
            if (now > back.until) {
                backs.remove(sid);
                continue;
            }
            boolean taken = e != null && (e.on() || jamsu.model.hold(e, ours(sid), "app", "game", "other") != null);
            if (closing == null && jamsu.link == State.Link.ONLINE && !back.checked && !back.unsure && (back.cut != null || taken)) {
                // 이때까지 꺼진 것을 못 봤거나 켜져 있는 것으로 보인다. 소식이 말없이 죽어 옛 모습일 수도 있다
                back.checked = true;
                jamsu.reconnect();
            }
            if (back.cut != null) continue;
            // 목록이 지금 것이고, 우리 서버가 이 게임이 나온 것을 알고, 그 서버에 다시 들어가는 중이 아니어야 한다
            if (closing == null && (jamsu.link != State.Link.ONLINE || held.contains(sid) || e != null && looking(e))) continue;
            if (e == null || taken || !back.always && !jamsu.restore) {
                backs.remove(sid);
                if (e != null && e.on() && back.unsure) jamsu.notice(Notice.RESTORED, e.title());
                continue;
            }
            back.sending = true;
            JsonObject body = new JsonObject();
            body.addProperty("restore", true); // 그 사이 사람이 이 잠수를 껐으면 우리 서버가 켜지 않는다 (turned_off)
            jamsu.act(sid, true, body, Jamsu.REQUEST_MS, r -> {
                if (backs.get(sid) != back) return; // 그 사이 직접 눌렀거나, 다시 들어갔거나, 연결이 풀렸다
                back.sending = false;
                if (Reply.NO_ANSWER.equals(r.code()) && closing == null) {
                    back.unsure = true;
                    back.at = worker.now() + AGAIN_MS;
                    jamsu.wake(AGAIN_MS);
                    return;
                }
                backs.remove(sid);
                if (r.ok()) jamsu.notice(Notice.RESTORED, e.title());
                else if (!"turned_off".equals(r.code())) jamsu.notice(Notice.RESTORE_FAILED, e.title(), Jamsu.why(r));
            });
        }
    }

    /** 지금 들어가는 곳이 이 서버인지 아직 알아보는 중 */
    private boolean looking(Model.Entry e) {
        for (Trip t : new Trip[] {going, inside}) if (t != null && worker.now() < t.lookUntil && same(t, e) == Same.LOOKING) return true;
        return false;
    }
}
