package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 모드의 머리. 마인크래프트를 모른다: 게임이 켜질 때 하나 만들고 꺼질 때 {@link #close()} 한다.
 * 모든 메서드는 게임 스레드에서 부르고 ({@link #state()} 는 아무 데서나) 바로 돌아온다. 통신은 뒤의 스레드에서 하고 답은 {@link GameHooks#run} 으로 온다.
 * 안에서 난 오류는 기록만 하고 밖으로 던지지 않는다.
 */
public final class Jamsu implements AutoCloseable {
    /**
     * @param server      웹 서버 (늘 {@code https://jamsucraft.com}, 시험할 때만 다름)
     * @param file        토큰과 스위치를 두는 파일
     * @param gameVersion 마인크래프트 버전 (예: 26.4.1)
     * @param modVersion  모드 버전
     * @param os          Windows · macOS · Linux
     */
    public record Config(URI server, Path file, String gameVersion, String modVersion, String os) {
        /** 보통 때의 값. {@code -Djamsucraft.server=} (http 는 127.0.0.1 만) 와 {@code -Djamsucraft.file=} 로 바꿀 수 있다 (시험용) */
        public static Config standard(String gameVersion, String modVersion) {
            String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
            // "darwin" 에도 win 이 들어 있어서 앞부분만 본다
            String os = name.startsWith("windows") ? "Windows" : name.startsWith("mac") || name.startsWith("darwin") ? "macOS" : "Linux";
            String file = System.getProperty("jamsucraft.file");
            Path path = file != null ? Path.of(file) : TokenFile.place(os, System.getenv(), System.getProperty("user.home"));
            return new Config(server(System.getProperty("jamsucraft.server")), path, gameVersion, modVersion, os);
        }

        /** 토큰이 암호화되지 않은 채로 밖에 나가지 않게 http 는 이 컴퓨터만 받는다 */
        private static URI server(String given) {
            try {
                URI u = new URI(given == null ? "" : given);
                boolean here = "127.0.0.1".equals(u.getHost()) || "localhost".equals(u.getHost());
                if (u.getHost() != null && ("https".equals(u.getScheme()) || "http".equals(u.getScheme()) && here)) {
                    return new URI(u.getScheme(), null, u.getHost(), u.getPort(), null, null, null);
                }
            } catch (URISyntaxException e) {
                // 아래의 보통 주소
            }
            return URI.create("https://jamsucraft.com");
        }
    }

    /** 게임 스레드가 읽는 한 순간의 모습. [account] = 이것을 만들 때의 게임 계정, [known] = 목록과 계정을 한 번이라도 받았다, [on] = {@link #on} 인 서버 */
    private record View(State state, UUID account, boolean known, List<Model.Entry> on) {}

    /** 누른 시작·끊기 하나. 답이 오고 목록에도 보일 때까지 단추를 잠근다 */
    private static final class Action {
        final boolean on;
        boolean answered;
        /** 답이 온 뒤 목록에 보이기를 이때까지만 기다린다 */
        long until;
        String problem;

        Action(boolean on) {
            this.on = on;
        }
    }

    /** 소식이 끊기면 이만큼씩 기다렸다가 다시 붙는다 (그 뒤로는 마지막 것) */
    private static final long[] RETRY_MS = {1_000, 2_000, 5_000, 10_000};
    /** 약관에 동의하지 않았거나 켜 둔 게임이 너무 많을 때 */
    private static final long REFUSED_MS = 60_000;

    static final long REQUEST_MS = 10_000;
    /** 이어받을 때는 우리 서버가 다른 게임이 나오기를 8초까지 기다렸다가 답한다 */
    private static final long TAKE_MS = 20_000;
    private static final long SEEN_MS = 2_000;

    /** 게임 쪽 언어 파일에 글이 있는 까닭 ({@code jamsucraft.error.<이름>}). 나머지는 서버가 적은 글을 그대로 보인다 */
    private static final Set<String> TOLD_BY_SCREEN = Set.of(
            Reply.NO_ANSWER, "bad_code", "rate_limited", "login_required", "terms_required", "no_license", "staff_target");

    private static final SecureRandom RANDOM = new SecureRandom();
    static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final Config config;
    private final Supplier<UUID> account;
    private final GameHooks hooks;
    private final Worker worker;
    private final Net net;
    private final TokenFile file;
    private final Operator desk = new Desk(this);
    /** 게임을 켤 때마다 새로 만드는 번호. 한 컴퓨터에서 게임 둘을 켜도 섞이지 않게 한다 */
    final String run = random(LETTERS, 16);

    private volatile View view;
    /** {@link GameHooks#changed()} 를 넘겨 놓았고 아직 불리지 않았다 */
    private final AtomicBoolean telling = new AtomicBoolean();
    private volatile boolean closed;

    // ------- 아래는 일꾼 스레드만 만진다
    final Play play;
    Model model = new Model();
    private final Map<String, Action> actions = new HashMap<>();
    /** 게임 스레드에 넘길 것. 새 모습을 만든 뒤에 넘겨야 답을 받은 화면이 바뀐 목록을 본다 */
    private final List<Runnable> outbox = new ArrayList<>();
    private String token;
    boolean restore;
    State.Link link;
    /** 지금 소식 연결의 번호. 버린 연결에서 늦게 온 것을 가려낸다 */
    private int stream;
    /** 붙어 있거나 붙는 중인 소식을 닫는 것. 아니면 null */
    private Runnable hangUp;
    private int failures;
    private long retryAt;

    /** @param account 지금 게임에 로그인한 계정 (게임 안에서 계정을 바꾸는 모드가 있어서 쓸 때마다 묻는다. 아무 스레드에서나 부른다) */
    public Jamsu(Config config, Supplier<UUID> account, GameHooks hooks) {
        this(config, account, hooks, new Threads());
    }

    Jamsu(Config config, Supplier<UUID> account, GameHooks hooks, Worker worker) {
        this(config, account, hooks, worker, new Api(config, worker));
    }

    Jamsu(Config config, Supplier<UUID> account, GameHooks hooks, Worker worker, Net net) {
        this.config = config;
        this.account = account;
        this.hooks = hooks;
        this.worker = worker;
        this.net = net;
        file = new TokenFile(config.file());
        token = file.token();
        restore = file.restore();
        link = token == null ? State.Link.NONE : State.Link.CONNECTING;
        play = new Play(this, worker, hooks);
        UUID me = account.get();
        view = new View(build(Model.uuid(me)), me, false, List.of());
        work(() -> { });
    }

    public State state() {
        View v = view;
        if (!Objects.equals(v.account, account.get())) work(() -> {}); // 게임 안에서 계정을 바꿨다 — 새로 만든다
        return v.state;
    }

    /** 브라우저로 열 주소 (예: https://jamsucraft.com) */
    public String webUrl() {
        return config.server().toString();
    }

    /** 서버 주소를 견줄 때 쓰는 모양. 같은 주소를 다르게 적은 것(대소문자·기본 포트·끝의 점)이면 같은 글이 된다 */
    public static String addressKey(String address) {
        return Address.key(address);
    }

    // ------------------------------------------------------------ 연결

    /** 웹에 나온 코드로 연결한다. 빈칸·-·소문자는 알아서 고친다 */
    public void link(String code, Consumer<Reply<Void>> done) {
        JsonObject body = new JsonObject();
        body.addProperty("code", code.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT));
        body.addProperty("client", "game");
        body.addProperty("version", config.gameVersion());
        body.addProperty("os", config.os());
        work(() -> net.send("POST", "link/claim", null, body, REQUEST_MS, a -> work(() -> {
            Reply<JsonObject> r = reply(a);
            String given = r.ok() ? Json.str(r.value(), "token") : null;
            if (r.ok() && !TokenFile.isToken(given)) r = Reply.failed(Reply.NO_ANSWER, null);
            if (r.ok()) {
                forget();
                token = given;
                save(given);
                link = State.Link.CONNECTING;
                model.member = Json.str(Json.obj(r.value(), "member"), "name");
                notice(Notice.LINKED, model.member);
            }
            answer(done, r, v -> null);
        })));
    }

    /** 이 컴퓨터의 연결을 끊는다. 우리 서버에 닿지 못해도 토큰은 지운다 */
    public void unlink() {
        work(() -> {
            // 이 컴퓨터의 다른 게임이 새로 연결했으면 파일의 것이 다르다. 둘 다 로그아웃시킨다
            Set<String> tokens = new LinkedHashSet<>(Arrays.asList(token, file.token()));
            tokens.remove(null);
            forget();
            save(null);
            for (String t : tokens) net.send("POST", "logout", t, null, REQUEST_MS, a -> { });
        });
    }

    private void save(String token) {
        try {
            file.token(token);
        } catch (IOException e) {
            hooks.log("연결 정보를 파일에 적지 못했습니다. 게임을 끄면 지금 상태가 남지 않습니다", e);
        }
    }

    /** 연결 전으로 돌아간다 */
    private void forget() {
        drop();
        token = null;
        link = State.Link.NONE;
        model = new Model();
        play.forget();
        actions.clear();
        failures = 0;
        retryAt = 0;
    }

    /** 우리 서버가 [used] 를 모른다고 한다 (웹에서 이 기기를 로그아웃시켰다) */
    private void refused(String used) {
        if (!used.equals(token)) return;
        String saved = file.token();
        forget();
        if (saved != null && !saved.equals(used)) {
            // 이 컴퓨터의 다른 게임이 그새 새로 연결했다
            token = saved;
            link = State.Link.CONNECTING;
        } else {
            save(null);
            notice(Notice.UNLINKED);
        }
    }

    /** 소식을 버린다 */
    private void drop() {
        stream++;
        if (hangUp != null) hangUp.run();
        hangUp = null;
    }

    /** 지금 소식을 버리고 새로 붙어 목록부터 다시 받는다 */
    void reconnect() {
        drop();
        link = State.Link.CONNECTING;
        connect();
    }

    private void connect() {
        int mine = ++stream;
        String used = token;
        hangUp = net.events("events?only=control&run=" + run, used, new Net.Listener() {
            @Override
            public void event(String name, String data) {
                work(() -> {
                    if (mine == stream) news(name, data);
                });
            }

            @Override
            public void closed(Net.Answer why) {
                work(() -> {
                    if (mine == stream) dropped(why, used);
                });
            }
        });
    }

    private void dropped(Net.Answer why, String used) {
        hangUp = null;
        String code = Json.str(why.body(), "error");
        if (goneToken(why)) {
            refused(used);
            return;
        }
        boolean terms = why.status() == 403 && "terms_required".equals(code);
        link = terms ? State.Link.TERMS : State.Link.CONNECTING;
        retryLater(terms || why.status() == 429 ? REFUSED_MS : RETRY_MS[Math.min(failures++, RETRY_MS.length - 1)]);
    }

    private void retryLater(long ms) {
        retryAt = worker.now() + ms;
        wake(ms);
    }

    /** 다른 곳(와이파이 로그인 쪽 등)이 내준 401 로는 토큰을 버리지 않는다 */
    private static boolean goneToken(Net.Answer a) {
        return a.status() == 401 && "login_required".equals(Json.str(a.body(), "error"));
    }

    private void news(String name, String data) {
        JsonObject o = Json.parse(data);
        if (o == null) {
            hooks.log("알아볼 수 없는 소식: " + name, null);
            return;
        }
        switch (name) {
            case "hello" -> {
                model.hello(o, worker.clock());
                play.hello();
                link = State.Link.ONLINE;
                failures = 0;
            }
            case "status" -> {
                model.status(o);
                Action a = actions.get(Json.str(o, "sid"));
                if (a != null) a.problem = null;
            }
            case "entry" -> {
                model.put(Json.obj(o, "server"));
                play.listChanged();
            }
            case "entryRemoved" -> {
                model.remove(Json.str(o, "id"));
                play.listChanged();
            }
            case "presence" -> model.presence(o);
            case "takeover" -> play.takeover(Json.str(o, "sid"));
            case "role" -> role(o);
            case "license" -> model.license(o);
            case "deposit" -> deposit(o);
            case "bye" -> {
                drop();
                dropped(new Net.Answer(0, null), token);
            }
            default -> { } // 이 모드보다 새 서버가 보내는 것
        }
    }

    private void role(JsonObject o) {
        boolean before = model.ops;
        model.role(o);
        // 이 소식에는 기다리는 입금 수가 없다
        if (model.ops && !before) {
            request("GET", "admin/summary", null, REQUEST_MS, r -> {
                if (r.ok()) model.pendingDeposits = (int) Json.num(r.value(), "pendingDeposits");
            });
        }
    }

    private void deposit(JsonObject o) {
        model.pendingDeposits = (int) Json.num(o, "pending");
        JsonObject d = Json.obj(o, "deposit");
        if ("pending".equals(Json.str(d, "status"))) {
            notice(Notice.DEPOSIT, Desk.depositor(d), Long.toString(Json.num(d, "amount")));
        }
    }

    // ------------------------------------------------------------ 잠수

    /**
     * 잠수를 켠다. 거절되면 까닭을 {@link State.Server#problem} 에도 적는다.
     *
     * @param take  그 서버에서 게임을 하고 있으면 끊고 켠다 (이 게임이면 {@link GameHooks#leave} 가 불린다)
     * @param force 다른 클라이언트가 들어가 있을 수 있어도 켠다
     */
    public void start(String serverId, boolean take, boolean force, Consumer<Reply<Void>> done) {
        JsonObject body = new JsonObject();
        if (take) body.addProperty("take", true);
        if (force) body.addProperty("force", true);
        work(() -> {
            play.pressed(serverId, take);
            act(serverId, true, body, take ? TAKE_MS : REQUEST_MS, r -> answer(done, r, v -> null));
        });
    }

    public void stop(String serverId, Consumer<Reply<Void>> done) {
        work(() -> {
            play.pressed(serverId, false);
            act(serverId, false, new JsonObject(), REQUEST_MS, r -> answer(done, r, v -> null));
        });
    }

    /** 시작·끊기를 보낸다 */
    void act(String serverId, boolean on, JsonObject body, long timeoutMs, Consumer<Reply<JsonObject>> done) {
        Action a = new Action(on);
        actions.put(serverId, a);
        request("POST", "servers/" + serverId + (on ? "/start" : "/stop"), body, timeoutMs, r -> {
            a.answered = true;
            a.problem = why(r);
            if (r.ok()) {
                a.until = worker.now() + SEEN_MS;
                wake(SEEN_MS);
            }
            done.accept(r);
        });
    }

    /** 켜져 있다. 켜 달라고 한 것이 아직 목록에 보이지 않을 때도 그렇다 — 곧 켜져서 게임을 튕겨 낸다 */
    boolean on(Model.Entry e) {
        Action a = actions.get(e.id());
        return e.on() || a != null && a.on && (!a.answered || worker.now() < a.until);
    }

    /** 거절된 까닭: 화면이 아는 것이면 그 이름, 아니면 서버가 적은 글. 됐으면 null */
    static String why(Reply<?> r) {
        return r.message() == null || TOLD_BY_SCREEN.contains(r.code()) ? r.code() : r.message();
    }

    /** 지금 게임 계정으로 잠수할 서버를 목록에 넣는다 */
    public void add(String name, String address, Consumer<Reply<Void>> done) {
        JsonObject body = new JsonObject();
        body.addProperty("name", cut(name, 60));
        body.addProperty("address", cut(address, 255));
        body.addProperty("account", String.valueOf(account.get())); // 우리 서버가 적어 둔 것과 글자까지 같아야 한다
        String id = "g" + random("abcdefghijklmnopqrstuvwxyz0123456789", 12);
        ask("PUT", "servers/" + id, body, done, v -> null);
    }

    private static String cut(String s, int max) {
        String t = s.strip();
        return t.length() <= max ? t : t.substring(0, max);
    }

    /** "이어받은 서버에서 나오면 잠수를 다시 켜기" 스위치 (이 컴퓨터에만) */
    public void setRestore(boolean on) {
        work(() -> {
            restore = on;
            file.restore(on);
        });
    }

    // ------------------------------------------------------------ 들어가고 나오기

    /**
     * 서버에 들어가려고 한다. 아직 들어가지 못한 앞의 {@link Joining} 은 못 들어간 것으로 친다.
     *
     * @param typed   서버 목록에 적는 모양 그대로
     * @param from    서버가 다른 주소로 옮기는 것이면 지금까지의 것, 아니면 null
     */
    public Joining join(String typed, Joining from) {
        View v = view;
        String address = Address.place(typed);
        String key = Address.key(address);
        String me = Model.uuid(account.get());
        Joining.Step step = Joining.Step.GO;
        String name = null;
        State.Link link = v.state.link();
        boolean possible = !closed && me != null && (link == State.Link.ONLINE || link == State.Link.CONNECTING) && !(v.known && !linked(v.state, me));
        if (possible && link == State.Link.CONNECTING) step = Joining.Step.CHECKING;
        if (possible && link == State.Link.ONLINE) {
            for (Model.Entry e : v.on) {
                if (!me.equals(e.account())) continue;
                if (e.key().equals(key)) {
                    step = Joining.Step.STOPPING;
                    name = e.title();
                    break;
                }
                if (Address.maybeSame(key, e.key())) step = Joining.Step.CHECKING;
            }
        }
        Trip trip = new Trip(this, address, key, me, now(), step, name);
        if (from instanceof Trip) ((Trip) from).over = true; // 옮겨 가는 동안 앞의 것이 끊긴 것은 나온 것이 아니다
        work(() -> {
            retryAt = 0;
            play.join(trip, from);
        });
        return trip;
    }

    private static boolean linked(State s, String account) {
        for (State.Account a : s.accounts()) if (account.equals(Model.uuid(a.uuid()))) return true;
        return false;
    }

    long now() {
        return worker.now();
    }

    // ------------------------------------------------------------ 운영

    public Operator operator() {
        return desk;
    }

    /** 게임이 꺼진다: 이어받은 서버에 있었으면 잠수를 다시 켜고(스위치대로) 3초 안에 끝낸다 */
    @Override
    public void close() {
        if (closed) return;
        CountDownLatch done = new CountDownLatch(1);
        closing(done::countDown);
        try {
            done.await(Play.CLOSE_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        net.close();
        worker.close();
    }

    void closing(Runnable done) {
        closed = true;
        work(() -> play.close(done));
    }

    // ------------------------------------------------------------ 요청

    /** 우리 서버에 묻고 답을 게임 스레드로 건넨다. 게임 스레드에서 부른다 */
    <T> void ask(String method, String path, JsonObject body, Consumer<Reply<T>> done, Function<JsonObject, T> value) {
        work(() -> request(method, path, body, REQUEST_MS, r -> answer(done, r, value)));
    }

    /** 우리 서버에 묻는다. 답은 일꾼 스레드에서 받는다 */
    void request(String method, String path, JsonObject body, long timeoutMs, Consumer<Reply<JsonObject>> done) {
        if (token == null) {
            done.accept(Reply.failed("login_required", null));
            return;
        }
        String used = token;
        retryAt = 0; // 무엇이든 누르면 기다리지 않고 다시 붙어 본다
        net.send(method, path, used, body, timeoutMs, a -> work(() -> {
            if (goneToken(a)) refused(used);
            done.accept(reply(a));
        }));
    }

    /** 우리 서버의 답이 아닌 것(앞단의 오류 쪽 등)은 닿지 못한 것으로 친다 */
    private static Reply<JsonObject> reply(Net.Answer a) {
        String error = Json.str(a.body(), "error");
        if (a.status() / 100 == 2 && a.body() != null) return Reply.of(a.body());
        if (error == null) return Reply.failed(Reply.NO_ANSWER, null);
        return new Reply<>(null, error, Json.str(a.body(), "message"), Json.str(a.body(), "label"), Json.flag(a.body(), "canForce"), Json.flag(a.body(), "canTake"));
    }

    // ------------------------------------------------------------ 차례

    /** 일꾼 스레드에서 할 일. 하고 나면 바뀐 모습을 알린다 */
    void work(Task task) {
        worker.run(() -> step(task));
    }

    /** [ms] 뒤에 다시 본다 */
    void wake(long ms) {
        worker.after(ms, () -> step(() -> { }));
    }

    interface Task {
        void run() throws Exception;
    }

    private void step(Task task) {
        guard(task);
        guard(this::settle);
        guard(this::publish);
        List<Runnable> out = List.copyOf(outbox);
        outbox.clear();
        for (Runnable r : out) guard(() -> hooks.run(r));
    }

    /** 일 하나가 끝날 때마다: 지금 할 일이 있는지 본다 */
    private void settle() {
        if (token != null && hangUp == null && worker.now() >= retryAt && !closed) connect();
        play.settle();
    }

    private void guard(Task task) {
        try {
            task.run();
        } catch (Throwable t) {
            hooks.log("오류", t);
        }
    }

    /** 게임 스레드에서 할 일 */
    void tell(Task task) {
        outbox.add(() -> guard(task));
    }

    void notice(Notice notice, String... values) {
        tell(() -> hooks.notice(notice, values));
    }

    private <T> void answer(Consumer<Reply<T>> done, Reply<JsonObject> r, Function<JsonObject, T> value) {
        if (done == null) return;
        Reply<T> reply = r.ok() ? Reply.of(value.apply(r.value())) : new Reply<>(null, r.code(), r.message(), r.label(), r.canForce(), r.canTake());
        tell(() -> done.accept(reply));
    }

    private void publish() {
        UUID me = account.get();
        State s = build(Model.uuid(me));
        boolean same = s.equals(view.state);
        view = new View(same ? view.state : s, me, model.known, model.entries().stream().filter(this::on).toList());
        if (!same && telling.compareAndSet(false, true)) {
            tell(() -> {
                telling.set(false);
                hooks.changed();
            });
        }
    }

    private State build(String me) {
        List<State.Server> rows = new ArrayList<>();
        for (Model.Entry e : model.entries()) {
            Action a = actions.get(e.id());
            boolean busy = a != null && (!a.answered || worker.now() < a.until && e.on() != a.on);
            Model.Hold other = model.hold(e, play.ours(e.id()), "app", "game");
            rows.add(new State.Server(e.id(), e.name(), e.address(), model.name(e.account()), me != null && me.equals(e.account()), e.phase(), e.on(), e.message(),
                    e.onlineSince(), e.nextAttemptAt(), play.here(e.id()), other == null ? null : other.label(), other != null && other.holder().equals("game"),
                    busy, a == null ? null : a.problem));
        }
        return new State(link, model.member, model.staff, model.ops, model.accounts, model.linked(me), model.license, List.copyOf(rows),
                model.ops ? model.pendingDeposits : 0, play.current(), restore);
    }

    static String random(String letters, int length) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < length; i++) b.append(letters.charAt(RANDOM.nextInt(letters.length())));
        return b.toString();
    }
}
