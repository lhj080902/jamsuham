package kr.jamsuham.mod.compat;

import com.mojang.blaze3d.Blaze3D;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;

import java.net.URI;
import java.util.List;

/** 버전마다 이름이나 자리가 다른 게임의 호출 (26.x) */
public final class Game {
    /** 알림 하나가 떠 있는 시간 (ms) */
    private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(6000);

    private Game() {}

    public static Screen screen() {
        return Minecraft.getInstance().gui.screen();
    }

    public static void setScreen(Screen screen) {
        Minecraft.getInstance().gui.setScreen(screen);
    }

    /** 화면에 붙은 위젯 목록. 이 목록에 더하면 화면에 붙는다 */
    public static List<AbstractWidget> widgets(Screen screen) {
        return Screens.getWidgets(screen);
    }

    /** 오른쪽 위 알림. 앞의 알림을 덮지 않고 차례로 띄운다 */
    public static void toast(Component title, Component text) {
        SystemToast.add(Minecraft.getInstance().gui.toastManager(), TOAST, title, text);
    }

    /** 바닐라의 [연결 끊기] 단추와 같은 호출로 나가 서버 목록을 띄운다 */
    public static void leaveServer() {
        Minecraft.getInstance().disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
    }

    /** 끊긴 까닭. 아직 적히지 않았거나 까닭 없이 끊겼으면 null */
    public static Component leaveReason(Connection connection) {
        DisconnectionDetails details = connection.getDisconnectionDetails();
        return details == null ? null : details.reason();
    }

    public static void openWeb(String url) {
        Blaze3D.openUri(URI.create(url));
    }
}
