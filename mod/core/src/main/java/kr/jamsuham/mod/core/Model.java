package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 소식으로 받은 것 전부. 일꾼 스레드만 만진다. 끊겨도 마지막으로 받은 것이 남는다 */
final class Model {
    /** 목록의 서버 하나. 바뀌면 새로 만들므로 게임 스레드가 읽어도 된다. [account] 는 {@link #uuid} 모양, 고르지 않았으면 null */
    record Entry(String id, String name, String address, String key, String account, boolean on, State.Phase phase, String message,
                 long onlineSince, long nextAttemptAt) {
        String title() {
            return name.isBlank() ? address : name;
        }
    }

    /** 어떤 매체가 어떤 서버에 들어가 있다는 표시. [holder] = cloud·app·game·other */
    record Hold(String key, String holder, String label, String sid, String account) {
        boolean on(Entry e) {
            return e.id().equals(sid) || key.equals(e.key()) && account != null && account.equals(e.account());
        }
    }

    String member;
    boolean staff;
    boolean ops;
    List<State.Account> accounts = List.of();
    State.License license = State.License.NONE;
    int pendingDeposits;
    /** hello 를 한 번이라도 받았다 */
    boolean known;
    private List<Hold> holds = List.of();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    /** 이 컴퓨터의 시계 - 우리 서버의 시계 */
    private long ahead;

    /** 계정 비교용 모양: 대시 없는 소문자 */
    static String uuid(String s) {
        return s == null || s.isBlank() ? null : s.strip().toLowerCase(Locale.ROOT).replace("-", "");
    }

    static String uuid(UUID u) {
        return u == null ? null : uuid(u.toString());
    }

    // ------------------------------------------------------------ 받기

    void hello(JsonObject o, long clock) {
        ahead = clock - Json.num(o, "serverTime");
        member = Json.str(Json.obj(o, "member"), "name");
        role(o);
        license(Json.obj(o, "license"));
        pendingDeposits = (int) Json.num(o, "pendingDeposits");
        entries.clear();
        for (JsonObject s : Json.list(o, "servers")) put(s);
        presence(o);
        known = true;
    }

    void role(JsonObject o) {
        staff = Json.flag(o, "admin"); // 주인도 이것이 참이다
        ops = Json.flag(o, "ops");
        List<State.Account> list = new ArrayList<>();
        for (JsonObject a : Json.list(o, "accounts")) list.add(new State.Account(Json.text(a, "uuid"), Json.text(a, "name")));
        accounts = List.copyOf(list);
    }

    void license(JsonObject o) {
        license = new State.License(Json.flag(o, "active"), Json.num(o, "until"), Json.flag(o, "forever"), Json.str(o, "reason"), (int) Json.num(o, "limit"),
                "suspended".equals(Json.str(o, "source")));
    }

    void put(JsonObject o) {
        String id = Json.str(o, "id");
        if (id == null) return;
        String address = Json.text(o, "address");
        entries.put(id, status(new Entry(id, Json.text(o, "name"), address, Address.key(address), uuid(Json.str(o, "account")), false,
                State.Phase.OFF, "", 0, 0), Json.obj(o, "status"), Json.flag(o, "on")));
    }

    void remove(String id) {
        entries.remove(id);
    }

    void status(JsonObject o) {
        Entry e = entry(Json.str(o, "sid"));
        if (e != null) entries.put(e.id(), status(e, Json.obj(o, "status"), Json.flag(o, "on")));
    }

    private Entry status(Entry e, JsonObject o, boolean on) {
        return new Entry(e.id(), e.name(), e.address(), e.key(), e.account(), on, phase(Json.text(o, "state"), on), Json.text(o, "message"),
                local(Json.num(o, "onlineSinceMs")), local(Json.num(o, "nextAttemptAtMs")));
    }

    static State.Phase phase(String state, boolean on) {
        return switch (state) {
            case "PREPARING", "CONNECTING" -> State.Phase.CONNECTING;
            case "ONLINE" -> State.Phase.ONLINE;
            case "WAITING_RECONNECT" -> State.Phase.WAITING;
            // 켜 두었는데 멈춰 있다 = 자리를 기다리거나, 서버가 다시 켜져 이어 가려는 것
            default -> on ? State.Phase.WAITING : State.Phase.OFF;
        };
    }

    void presence(JsonObject o) {
        List<Hold> list = new ArrayList<>();
        for (JsonObject h : Json.list(o, "presence")) {
            list.add(new Hold(Address.key(Json.text(h, "address")), Json.text(h, "holder"), Json.text(h, "label"),
                    Json.str(h, "sid"), uuid(Json.str(h, "account"))));
        }
        holds = list;
    }

    /** 우리 서버가 준 시각을 이 컴퓨터의 시계로. 0 은 없다는 뜻이라 그대로 */
    long local(long server) {
        return server == 0 ? 0 : server + ahead;
    }

    // ------------------------------------------------------------ 보기

    Entry entry(String id) {
        return id == null ? null : entries.get(id);
    }

    List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    boolean linked(String account) {
        return name(account) != null;
    }

    /** 연결된 계정의 이름. 없으면 null */
    String name(String account) {
        for (State.Account a : accounts) if (account != null && account.equals(uuid(a.uuid()))) return a.name();
        return null;
    }

    /**
     * 이 서버에 들어가 있는 다른 곳. 없으면 null
     *
     * @param ours    "게임" 표시는 이 게임의 것이다
     * @param holders 볼 것 ({@link Hold#holder})
     */
    Hold hold(Entry e, boolean ours, String... holders) {
        for (Hold h : holds) {
            if (List.of(holders).contains(h.holder()) && h.on(e) && !(ours && h.holder().equals("game"))) return h;
        }
        return null;
    }

    /** 이 게임이 [sid] 에서 나온 것을 우리 서버가 알았다. 표시가 지워진 소식이 오기 전에 먼저 지운다 */
    void release(String sid) {
        List<Hold> left = new ArrayList<>(holds);
        left.removeIf(h -> h.holder().equals("game") && h.sid() != null && h.sid().equals(sid));
        holds = left;
    }
}
