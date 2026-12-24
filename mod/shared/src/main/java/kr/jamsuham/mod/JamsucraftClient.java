package kr.jamsuham.mod;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.compat.Keys;
import kr.jamsuham.mod.core.Jamsu;
import kr.jamsuham.mod.gui.MainScreen;
import kr.jamsuham.mod.gui.OpenButton;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 모드의 시작. 게임이 부르는 곳(시작·틱·화면 열림·서버에 들어가기·끝냄)을 모두 여기서 받아 나눠 준다 */
public final class JamsucraftClient implements ClientModInitializer {
    public static final String ID = "jamsucraft";
    public static final Logger LOG = LoggerFactory.getLogger(ID);

    /** 게임이 다 켜지기 전이거나 켜다가 오류가 났으면 null. 그동안 이 모드는 아무 일도 하지 않는다 */
    private static Jamsu jamsu;
    private static GameSide side;
    private static JoinFlow flow;

    @Override
    public void onInitializeClient() {
        Safe.run("준비", () -> {
            KeyMapping open = Keys.register("key.jamsucraft.open");
            // 모드를 불러오는 때에는 게임 계정이 아직 없다
            ClientLifecycleEvents.CLIENT_STARTED.register(minecraft -> Safe.run("시작", JamsucraftClient::start));
            ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> Safe.run("끝냄", JamsucraftClient::stop));
            ClientTickEvents.END_CLIENT_TICK.register(minecraft -> Safe.run("틱", () -> tick(open)));
            ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> Safe.run("여는 단추", () -> {
                if (jamsu != null) OpenButton.place(screen);
            }));
        });
    }

    /** 화면들이 쓴다 ({@link #start} 가 끝나야 화면이 열린다) */
    public static Jamsu jamsu() {
        return jamsu;
    }

    private static void start() {
        GameSide newSide = new GameSide();
        Jamsu.Config config = Jamsu.Config.standard(versionOf("minecraft"), versionOf(ID));
        Jamsu made = new Jamsu(config, () -> Minecraft.getInstance().getUser().getProfileId(), newSide);
        side = newSide;
        flow = new JoinFlow(made);
        jamsu = made;
    }

    private static String versionOf(String mod) {
        return FabricLoader.getInstance().getModContainer(mod).orElseThrow().getMetadata().getVersion().getFriendlyString();
    }

    private static void tick(KeyMapping open) {
        if (jamsu == null) return;
        side.tick();
        Safe.run("들어가고 나오기", flow::tick);
        while (open.consumeClick()) {
            if (Game.screen() == null) MainScreen.open(null);
        }
    }

    private static void stop() {
        if (jamsu == null) return;
        Safe.run("끝내며 나가기", flow::stop);
        jamsu.close();
    }

    /**
     * 바닐라가 서버에 접속하려고 한다 (ConnectScreenMixin).
     *
     * @param transfer 서버가 다른 주소로 옮기는 것
     * @param again    같은 접속을 나중에 다시 부른다
     * @return 그대로 접속해도 되면 true, 멈추고 기다리는 화면을 띄웠으면 false
     */
    public static boolean joining(Screen parent, ServerAddress address, ServerData data, boolean transfer, Runnable again) {
        if (jamsu == null) return true;
        return Safe.get("서버에 들어가기", () -> flow.connecting(parent, JoinFlow.typed(address, data), transfer, again), true);
    }

    /** core 가 시켜서 지금 서버에서 나간다 */
    static void leave() {
        flow.leave();
    }
}
