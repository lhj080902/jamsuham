package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.Safe;
import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.compat.Widgets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** 서버 목록과 ESC 화면의 오른쪽 위에 붙는 [잠수크래프트 ● 1]. 숫자는 켜 둔 잠수 수 */
public final class OpenButton {
    private static final int MARGIN = 6;
    private static final int HEIGHT = 20;
    /** 자리가 막혔으면 이만큼씩 내려간다 */
    private static final int STEP = 24;
    /** 이보다 큰 것(서버 목록)은 비켜 갈 수 있는 것이 아니다 */
    private static final int BIG = 40;

    /** 화면마다 붙인 단추. 26.x 의 서버 목록은 창 크기가 바뀌어도 위젯을 지우지 않아서, 있던 것을 다시 써야 둘이 되지 않는다 */
    private static final Map<Screen, Button> PLACED = new WeakHashMap<>();

    private OpenButton() {}

    /** 화면이 열리거나 크기가 바뀐 뒤 */
    public static void place(Screen screen) {
        if (!(screen instanceof JoinMultiplayerScreen || screen instanceof PauseScreen)) return;
        List<AbstractWidget> widgets = Game.widgets(screen);
        // F3+Esc 로 멈춘 화면에는 단추가 하나도 없다
        if (screen instanceof PauseScreen && widgets.stream().noneMatch(Button.class::isInstance)) return;

        // 단추가 화면을 붙잡으면 WeakHashMap 에서 지워지지 않는다 → 누를 때 떠 있는 화면을 쓴다
        Button button = PLACED.computeIfAbsent(screen, key -> Button.builder(label(), pressed -> Safe.run("화면 열기", () -> MainScreen.open(Game.screen())))
                .bounds(0, 0, Minecraft.getInstance().font.width(Texts.of("open.on", 99)) + 12, HEIGHT).build());
        button.setMessage(label());
        int x = screen.width - MARGIN - button.getWidth();
        int y = MARGIN;
        while (y + HEIGHT <= screen.height && taken(widgets, button, x, y)) y += STEP;
        button.setX(x);
        button.setY(y + HEIGHT <= screen.height ? y : MARGIN);
        if (!widgets.contains(button)) widgets.add(button);
    }

    /** 잠수 수가 바뀌었다 */
    public static void update() {
        Button button = PLACED.get(Game.screen());
        if (button != null) button.setMessage(label());
    }

    private static Component label() {
        int running = JamsuScreen.state().running();
        return running > 0 ? Texts.of("open.on", running) : Texts.of("open.off");
    }

    private static boolean taken(List<AbstractWidget> widgets, Button button, int x, int y) {
        for (AbstractWidget other : widgets) {
            if (other != button && Widgets.visible(other) && other.getHeight() < BIG
                    && other.getX() < x + button.getWidth() && other.getX() + other.getWidth() > x
                    && other.getY() < y + HEIGHT && other.getY() + other.getHeight() > y) {
                return true;
            }
        }
        return false;
    }
}
