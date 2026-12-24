package kr.jamsuham.mod.compat;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.List;

/** 버전마다 이름이나 자리가 다른 게임의 호출 (1.20.1) */
public final class Game {
    private Game() {}

    public static Screen screen() {
        return Minecraft.getInstance().screen;
    }

    public static void setScreen(Screen screen) {
        Minecraft.getInstance().setScreen(screen);
    }

    /** 화면에 붙은 위젯 목록. 이 목록에 더하면 화면에 붙는다 */
    public static List<AbstractWidget> widgets(Screen screen) {
        return Screens.getButtons(screen);
    }

    /** 오른쪽 위 알림. 앞의 알림을 덮지 않고 차례로 띄운다 */
    public static void toast(Component title, Component text) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getToasts().addToast(SystemToast.multiline(minecraft, SystemToast.SystemToastIds.PERIODIC_NOTIFICATION, title, text));
    }

    /** 바닐라의 [연결 끊기] 단추와 같은 차례로 나가 서버 목록을 띄운다 */
    public static void leaveServer() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.level.disconnect();
        minecraft.clearLevel();
        minecraft.setScreen(new JoinMultiplayerScreen(new TitleScreen()));
    }

    /** 끊긴 까닭. 아직 적히지 않았거나 까닭 없이 끊겼으면 null */
    public static Component leaveReason(Connection connection) {
        return connection.getDisconnectedReason();
    }

    public static void openWeb(String url) {
        Util.getPlatform().openUri(URI.create(url));
    }
}
