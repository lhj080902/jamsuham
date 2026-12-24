package kr.jamsuham.mod.selftest;

import com.mojang.blaze3d.platform.InputConstants;
import kr.jamsuham.mod.compat.Game;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/** 버전마다 다른 게임의 호출 가운데 시험만 쓰는 것 (26.x) */
final class Vanilla {
    private Vanilla() {}

    /** 서버 목록에서 서버를 고른 것과 같다 */
    static void connect(Screen parent, String name, String address) {
        ConnectScreen.startConnecting(parent, Minecraft.getInstance(), ServerAddress.parseString(address), new ServerData(name, address, ServerData.Type.OTHER), false, null);
    }

    /** 왼쪽 단추를 눌렀다 뗀다. 누르는 동안 화면이 바뀌면 떼는 것은 새 화면이 받는다 */
    static void click(double x, double y) {
        MouseButtonEvent event = new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0));
        Game.screen().mouseClicked(event, false);
        if (Game.screen() != null) Game.screen().mouseReleased(event);
    }

    static void type(char letter) {
        Game.screen().charTyped(new CharacterEvent(letter));
    }

    /** 게임을 켤 때의 로딩 화면이 덮고 있다 */
    static boolean loading() {
        return Minecraft.getInstance().gui.overlay() != null;
    }

    /** 오른쪽 위 알림을 쥐고 있는 것 */
    static Object toasts() {
        return Minecraft.getInstance().gui.toastManager();
    }

    /** 마지막으로 그린 화면을 저장한다. 그림은 몇 프레임 뒤에 오고, 다 적으면 끝난다 */
    static CompletableFuture<Void> picture(Path file) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Screenshot.takeScreenshot(Minecraft.getInstance().gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(file);
                done.complete(null);
            } catch (IOException | RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        return done;
    }
}
