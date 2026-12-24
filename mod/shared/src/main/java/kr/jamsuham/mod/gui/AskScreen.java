package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 한 번 더 묻는 창. 제목이 물음이고, 하겠다고 하면 앞 화면으로 돌아간 뒤에 그 일을 한다 */
final class AskScreen extends JamsuScreen {
    /** 앞 화면의 단추를 두 번 누른 것이 그대로 대답이 되지 않게 이만큼은 잠가 둔다 (틱, 0.35초) */
    private static final int LOCKED = 7;

    private final List<Component> lines;
    private final Component yes;
    private final Component no;
    private final Runnable action;
    private Button yesButton;
    private int ticks;

    AskScreen(Screen parent, Component question, List<Component> lines, Component yes, Runnable action) {
        this(parent, question, lines, yes, Texts.of("cancel"), action);
    }

    AskScreen(Screen parent, Component question, List<Component> lines, Component yes, Component no, Runnable action) {
        super(parent, question);
        this.lines = lines;
        this.yes = yes;
        this.no = no;
        this.action = action;
    }

    @Override
    protected void build() {
        int y = heading();
        for (Component line : lines) y = centered(line, y, LIGHT);
        yesButton = button(yes, () -> {
            onClose();
            action.run();
        });
        yesButton.active = ticks >= LOCKED;
        rowCentered(y + LINE, yesButton, button(no, this::onClose));
    }

    @Override
    protected void ticked() {
        yesButton.active = ++ticks >= LOCKED;
    }
}
