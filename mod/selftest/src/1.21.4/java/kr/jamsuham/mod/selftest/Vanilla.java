package kr.jamsuham.mod.selftest;

import com.mojang.blaze3d.platform.NativeImage;
import kr.jamsuham.mod.compat.Game;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** 버전마다 다른 게임의 호출 가운데 시험만 쓰는 것 (1.21.4) */
final class Vanilla {
    private Vanilla() {}

    /** 서버 목록에서 서버를 고른 것과 같다 */
    static void connect(Screen parent, String name, String address) {
        ConnectScreen.startConnecting(parent, Minecraft.getInstance(), ServerAddress.parseString(address), new ServerData(name, address, ServerData.Type.OTHER), false, null);
    }

    /** 왼쪽 단추를 눌렀다 뗀다. 누르는 동안 화면이 바뀌면 떼는 것은 새 화면이 받는다 */
    static void click(double x, double y) {
        Game.screen().mouseClicked(x, y, 0);
        if (Game.screen() != null) Game.screen().mouseReleased(x, y, 0);
    }

    static void type(char letter) {
        Game.screen().charTyped(letter, 0);
    }

    /** 게임을 켤 때의 로딩 화면이 덮고 있다 */
    static boolean loading() {
        return Minecraft.getInstance().getOverlay() != null;
    }

    /** 오른쪽 위 알림을 쥐고 있는 것 */
    static Object toasts() {
        return Minecraft.getInstance().getToastManager();
    }

    /** 마지막으로 그린 화면을 저장한다. 다 적으면 끝난다 */
    static CompletableFuture<Void> picture(Path file) throws IOException {
        try (NativeImage image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            image.writeToFile(file);
        }
        return CompletableFuture.completedFuture(null);
    }
}
