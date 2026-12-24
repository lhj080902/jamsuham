package kr.jamsuham.mod.selftest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import kr.jamsuham.mod.JamsucraftClient;
import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.Joining;
import kr.jamsuham.mod.core.LeaveReason;
import kr.jamsuham.mod.core.Notice;
import kr.jamsuham.mod.core.State;
import kr.jamsuham.mod.gui.MainScreen;
import kr.jamsuham.mod.gui.Texts;
import kr.jamsuham.mod.gui.WaitScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/**
 * 게임 안 시험 (CI 에서만, mod/selftest/run.sh). 진짜 jamsu-cloud 와 바닐라 서버를 두고 한 사람이 하는 차례 그대로 한다:
 * 웹에서 잠수 켜기 → 게임을 코드로 연결 → 화면 보기 → 잠수 중인 서버에 들어가기 → 웹에서 이어가기 → 다시 들어갔다가 직접 나오기.
 */
public final class SelfTest implements ClientModInitializer {
    /** 켜기부터 끄기까지. run.sh 가 결과를 받을 시간을 남긴다 */
    private static final int LIMIT_MS = 450_000;
    private static final String SERVER_ID = "st1";
    private static final String SERVER_NAME = "시험 서버";

    private interface Step {
        void run() throws Exception;
    }

    /** @param needed 안 되면 뒤의 항목을 하지 않는다 */
    private record Item(String name, boolean needed, Step step) {}

    private final Path out = Path.of(System.getProperty("jamsucraft.selftest.out"));
    private final String address = System.getProperty("jamsucraft.selftest.join");
    private final Web web = new Web(System.getProperty("jamsucraft.server"));
    private final Driver driver = new Driver(out);
    private final List<Item> items = new ArrayList<>();
    private Report report;
    /** 게임을 끄라고 했다 (그 전에 꺼지면 죽은 것이다) */
    private volatile boolean quitting;
    /** 게임에서 직접 나온 때 */
    private long leftAt;

    @Override
    public void onInitializeClient() {
        plan();
        try {
            Files.deleteIfExists(out.resolve("secrets.txt"));
            report = new Report(out.resolve("result.txt"), items.stream().map(Item::name).toList());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(this::ended));
        background("jamsucraft-selftest-limit", () -> {
            Thread.sleep(LIMIT_MS);
            giveUp("정한 시간(" + LIMIT_MS / 1000 + "초)이 다 됨");
        });
        background("jamsucraft-selftest", this::runItems);
    }

    /** 게임이 꺼지는 순간. 끄라고 해서 탈 없이 꺼졌으면 남은 것은 맨 끝 항목 하나이고, 된 것이다 */
    private void ended() {
        boolean crashed = Files.exists(FabricLoader.getInstance().getGameDir().resolve("crash-reports"));
        report.rest(crashed ? "게임이 죽음 (crash-reports)" : quitting ? null : "게임이 먼저 꺼짐");
    }

    /** 남은 것을 모두 안 된 것으로 적고 게임을 그 자리에서 끝낸다 */
    private void giveUp(String why) {
        report.rest(why);
        Runtime.getRuntime().halt(1);
    }

    private static void background(String name, Step step) {
        Thread thread = new Thread(() -> {
            try {
                step.run();
            } catch (Exception e) {
                Report.LOG.error("시험이 멈춤", e);
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
    }

    private void runItems() {
        String stopped = null;
        for (Item item : items) {
            // 맨 끝의 게임 끄기는 앞이 어떻게 됐든 한다
            boolean last = item == items.get(items.size() - 1);
            String problem = stopped != null && !last ? stopped : attempt(item);
            if (problem != null && item.needed && stopped == null) stopped = "앞의 '" + item.name + "' 이(가) 안 되어 하지 않음";
            report.result(problem);
        }
        // 꺼졌으면 여기까지 오지 않는다
        Runtime.getRuntime().halt(1);
    }

    /** @return 안 된 까닭, 됐으면 null */
    private String attempt(Item item) {
        try {
            item.step.run();
            return null;
        } catch (Throwable e) {
            Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
            Report.LOG.warn("안 됨: {}", item.name, cause);
            String problem = cause instanceof AssertionError ? cause.getMessage() : cause.toString();
            String picture = "fail-" + (items.indexOf(item) + 1);
            try {
                driver.picture(picture);
                return problem + " (" + picture + ".png)";
            } catch (Throwable ignored) {
                // 사진은 있으면 좋은 것이다
                return problem;
            }
        }
    }

    // ------------------------------------------------------------ 차례

    private void plan() {
        needed("웹 준비: 로그인, 약관 동의, 서버 추가, 잠수 시작", this::prepareWeb);
        needed("클라우드 잠수가 서버에 들어감", () -> driver.until("잠수 접속", 60, web::cloudOnline));
        needed("게임과 모드가 켜짐", this::started);
        check("서버 목록의 [잠수크래프트] 단추가 연결 화면을 엶", this::openFromServerList);
        needed("글 칸에 코드를 적고 [연결] 을 누르면 연결됨", this::link);
        check("연결하자마자 서버와 잠수 상태가 보임", () -> driver.until("목록의 잠수 상태", 15, this::seesAfk));
        check("연결한 것을 파일에 적어 둠", () -> secret(savedToken()));
        check("웹에서 운영을 허용하면 게임에 바로 전해짐", this::allowOps);
        check("화면 사진 (영어)", () -> pictures("en_us"));
        check("화면 사진 (한국어)", () -> pictures("ko_kr"));
        check("폰이 하고 있는 잠수는 '폰에서 잠수 중' 으로 보임", this::phone);
        check("접속을 붙잡고 기다리는 화면을 띄움 (걸이)", this::connect);
        check("잠수가 끊긴 뒤에 접속을 시작함", this::connectsAfterAfk);
        needed("서버에 들어감", () -> driver.until("월드", 60, this::inWorld));
        check("웹에 게임으로 플레이 중이라고 나옴", this::webSeesGame);
        check("월드에서 단축키로 화면이 열림", this::openByKey);
        needed("웹에서 이어가기를 누르면 게임이 스스로 나옴", this::takeFromWeb);
        check("나온 까닭을 알림으로 알려 줌", this::toldWhy);
        needed("그 자리에 잠수가 다시 들어감", this::afkIsBack);
        needed("다시 들어갈 때도 잠수가 끊긴 뒤에 들어감", this::joinAgain);
        check("ESC 화면에도 [잠수크래프트] 단추가 있음", this::pause);
        needed("게임 메뉴의 [연결 끊기] 로 나옴", this::leaveByHand);
        check("직접 나온 지 10초쯤 뒤 잠수가 다시 켜짐", this::restored);
        check("게임이 스스로 꺼짐", this::quit);
    }

    private void needed(String name, Step step) {
        items.add(new Item(name, true, step));
    }

    private void check(String name, Step step) {
        items.add(new Item(name, false, step));
    }

    // ------------------------------------------------------------ 웹 준비와 연결

    private void prepareWeb() throws Exception {
        secret(web.login(System.getProperty("jamsucraft.selftest.name")));
        int terms = web.get("info").get("termsVersion").getAsInt();
        web.post("terms", "{\"version\":" + terms + ",\"age\":\"adult\"}");
        web.put("servers/" + SERVER_ID, "{\"name\":\"" + SERVER_NAME + "\",\"address\":\"" + address + "\"}");
        web.post("servers/" + SERVER_ID + "/start", "{}");
    }

    private void started() throws Exception {
        driver.until("게임의 첫 화면", 180, driver::started);
        if (JamsucraftClient.jamsu() == null) throw new AssertionError("모드가 시작하다가 오류가 남 (game.log 의 [잠수크래프트])");
        // 가상 화면에는 창을 앞에 세워 줄 것이 없다
        Minecraft.getInstance().options.pauseOnLostFocus = false;
    }

    private void openFromServerList() throws Exception {
        driver.game(() -> {
            Game.setScreen(new JoinMultiplayerScreen(new TitleScreen()));
            return null;
        });
        driver.picture("server-list");
        driver.press("jamsucraft.open.off");
        driver.untilScreen("LinkScreen");
    }

    private void link() throws Exception {
        if (!driver.showing("LinkScreen")) {
            driver.game(() -> {
                MainScreen.open(new TitleScreen());
                return null;
            });
        }
        driver.picture("link");
        String code = web.post("link/code", "{}").get("code").getAsString();
        secret(code);
        secret(code.replace("-", ""));
        driver.type(code.toLowerCase(Locale.ROOT));
        String typed = driver.game(() -> Game.widgets(Game.screen()).stream()
                .filter(EditBox.class::isInstance).map(box -> ((EditBox) box).getValue()).findFirst().orElse("(글 칸이 없음)"));
        // 코드는 비밀이라 무엇이 적혔는지는 남기지 않는다
        if (!typed.equals(code)) throw new AssertionError("글 칸에 적은 코드가 대문자로 보이지 않음 (" + typed.length() + "자)");
        driver.press("jamsucraft.link.yes");
        driver.untilScreen("ServersScreen");
        driver.until("웹과 이어짐", 15, () -> state().link() == State.Link.ONLINE);
    }

    private static State state() {
        return JamsucraftClient.jamsu().state();
    }

    private static State.Server server() {
        return state().server(SERVER_ID);
    }

    /** 게임의 목록에도 이 계정의 잠수가 들어가 있다고 나온다 */
    private boolean seesAfk() {
        return server() != null && server().mine() && server().on() && server().phase() == State.Phase.ONLINE;
    }

    /** run.sh 가 이 값들이 기록에 새지 않았는지 찾아본다 */
    private void secret(String value) throws IOException {
        Files.writeString(out.resolve("secrets.txt"), value + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static String savedToken() throws IOException {
        String saved = Files.readString(Path.of(System.getProperty("jamsucraft.file")));
        return JsonParser.parseString(saved).getAsJsonObject().get("token").getAsString();
    }

    // ------------------------------------------------------------ 화면

    private void allowOps() throws Exception {
        for (JsonElement device : web.get("me").getAsJsonArray("devices")) {
            JsonObject fields = device.getAsJsonObject();
            if (fields.get("kind").getAsString().equals("game")) {
                web.post("devices/" + fields.get("id").getAsString() + "/ops", "{\"on\":true}");
                driver.until("운영 허용", 10, () -> state().ops());
                return;
            }
        }
        throw new AssertionError("기기 목록에 게임이 없음");
    }

    private void pictures(String language) throws Exception {
        driver.language(language);
        String prefix = language.substring(0, 2) + "-";
        driver.game(() -> {
            MainScreen.open(new TitleScreen());
            return null;
        });
        driver.untilScreen("ServersScreen");
        driver.picture(prefix + "servers");
        driver.press("jamsucraft.tab.account");
        driver.untilScreen("AccountScreen");
        driver.picture(prefix + "account");
        driver.press("jamsucraft.tab.ops");
        driver.untilScreen("OpsScreen");
        driver.picture(prefix + "ops-deposits");
        driver.press("jamsucraft.ops.members");
        driver.picture(prefix + "ops-members");
        driver.press("jamsucraft.ops.using");
        driver.picture(prefix + "ops-using");
        // 진짜로 들어갈 때는 금방 지나가서 찍을 수 없다
        driver.game(() -> {
            Game.setScreen(new WaitScreen(new TitleScreen(), new Stopping()));
            return null;
        });
        driver.picture(prefix + "wait");
    }

    /** 폰 앱이 클라우드에게서 잠수를 이어받았다가, 뒤의 차례를 위해 다시 클라우드로 */
    private void phone() throws Exception {
        String token = web.phone(SERVER_ID);
        secret(token);
        driver.until("목록의 폰 잠수", 15, () -> server() != null && server().onPhone());
        driver.game(() -> {
            MainScreen.open(new TitleScreen());
            return null;
        });
        driver.untilScreen("ServersScreen");
        driver.picture("ko-phone");
        web.post("servers/" + SERVER_ID + "/start", "{\"take\":true}");
        driver.until("다시 클라우드 잠수", 60, () -> web.cloudOnline() && seesAfk() && !server().onPhone());
    }

    /** 잠수가 끝내 끊기지 않는 접속 (사진용) */
    private static final class Stopping implements Joining {
        @Override
        public Step step() {
            return Step.STOPPING;
        }

        @Override
        public String serverName() {
            return SERVER_NAME;
        }

        @Override
        public void skip() {}

        @Override
        public void cancel() {}

        @Override
        public void entered() {}

        @Override
        public void failed() {}

        @Override
        public void left(LeaveReason reason) {}
    }

    // ------------------------------------------------------------ 들어가고 나오기

    /** 걸이가 걸려 있으면 부르자마자 기다리는 화면이 떠 있고, 아니면 바닐라의 접속하는 화면이다 */
    private void connect() throws Exception {
        String after = driver.game(() -> {
            driver.forgetShown();
            JoinMultiplayerScreen list = new JoinMultiplayerScreen(new TitleScreen());
            Game.setScreen(list);
            Vanilla.connect(list, SERVER_NAME, address);
            return Game.screen() instanceof WaitScreen ? null : Driver.nameOf(Game.screen());
        });
        if (after != null) throw new AssertionError("접속을 붙잡지 않음 (startConnecting 바로 뒤의 화면: " + after + ")");
    }

    private void connectsAfterAfk() throws Exception {
        driver.until("바닐라의 접속", 20, () -> driver.shown(ConnectScreen.class));
        afkIsGone();
    }

    /** 잠수가 스스로 비켜 줬다. 게임이 들어가면서 밀어냈으면 다른 클라이언트(other)가 들어갔다는 표시가 남는다 */
    private void afkIsGone() throws Exception {
        for (String holder : List.of("cloud", "other")) {
            JsonObject hold = web.hold(holder);
            if (hold != null) throw new AssertionError("잠수가 먼저 비켜 주지 않음: " + hold);
        }
    }

    private boolean inWorld() throws Exception {
        return driver.game(() -> Minecraft.getInstance().player != null && Game.screen() == null);
    }

    /** 월드에서 나와 서버 목록에 있다 */
    private boolean backInList() throws Exception {
        return driver.game(() -> Minecraft.getInstance().level == null && Game.screen() instanceof JoinMultiplayerScreen);
    }

    private void webSeesGame() throws Exception {
        driver.until("웹의 플레이 중 표시", 15, () -> web.hold("game") != null);
        driver.until("게임의 플레이 중 표시", 5, () -> server().playingHere());
        afkIsGone();
    }

    private void openByKey() throws Exception {
        driver.game(() -> {
            InputConstants.Key key = InputConstants.getKey("key.keyboard.f9");
            for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
                if (mapping.getName().equals("key.jamsucraft.open")) mapping.setKey(key);
            }
            KeyMapping.resetMapping();
            KeyMapping.click(key);
            return null;
        });
        driver.untilScreen("ServersScreen");
        driver.picture("playing");
        driver.game(() -> {
            Game.setScreen(null);
            return null;
        });
    }

    private void takeFromWeb() throws Exception {
        web.post("servers/" + SERVER_ID + "/start", "{\"take\":true}");
        driver.until("서버 목록으로 나옴", 10, this::backInList);
    }

    private void toldWhy() throws Exception {
        driver.untilToast(Texts.notice(Notice.LEFT_FOR_AFK, SERVER_NAME));
        driver.picture("left-for-afk");
    }

    private void afkIsBack() throws Exception {
        driver.until("잠수 접속", 45, web::cloudOnline);
        // 게임이 이것을 알아야 다음에 들어갈 때 붙잡는다
        driver.until("게임의 잠수 상태", 10, this::seesAfk);
    }

    private void joinAgain() throws Exception {
        connect();
        connectsAfterAfk();
        driver.until("월드", 60, this::inWorld);
        driver.until("웹의 플레이 중 표시", 15, () -> web.hold("game") != null);
    }

    private void pause() throws Exception {
        openPause();
        driver.picture("pause");
        driver.game(() -> Driver.button("jamsucraft.open.off"));
    }

    private void openPause() throws Exception {
        driver.game(() -> {
            if (Game.screen() == null) Minecraft.getInstance().pauseGame(false);
            if (!(Game.screen() instanceof PauseScreen)) throw new AssertionError("ESC 화면이 뜨지 않음: " + Driver.nameOf(Game.screen()));
            return null;
        });
    }

    private void leaveByHand() throws Exception {
        openPause();
        driver.press("menu.disconnect");
        leftAt = System.nanoTime();
        driver.until("서버 목록으로 나옴", 15, this::backInList);
    }

    private void restored() throws Exception {
        driver.until("잠수가 켜짐", 40, () -> web.hold("cloud") != null);
        long seconds = (System.nanoTime() - leftAt) / 1_000_000_000L;
        if (seconds < 8 || seconds > 25) throw new AssertionError("10초쯤 뒤가 아니라 " + seconds + "초 뒤에 켜짐");
        driver.until("잠수 접속", 45, web::cloudOnline);
        driver.untilToast(Texts.notice(Notice.RESTORED, SERVER_NAME));
    }

    /** 된 것은 꺼지는 순간에 적힌다 ({@link #ended}) */
    private void quit() throws Exception {
        quitting = true;
        driver.game(() -> {
            Minecraft.getInstance().stop();
            return null;
        });
        // 26 부터는 바닐라가 15초 뒤에 억지로 끈다. 그것은 스스로 꺼진 것이 아니다
        Thread.sleep(12_000);
        giveUp("끄라고 한 지 12초가 지나도 꺼지지 않음");
    }
}
