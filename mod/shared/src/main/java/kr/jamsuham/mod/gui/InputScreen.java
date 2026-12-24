package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.KeyPress;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/** 글 하나를 적는 창. 맞게 적으면 앞 화면으로 돌아간 뒤에 그 글을 넘긴다 */
final class InputScreen extends JamsuScreen {
    private final List<Component> lines;
    private final Component label;
    private final int maxLength;
    private final Component yes;
    private final Function<String, Component> check;
    private final Consumer<String> done;
    private EditBox box;
    private Component error;

    /**
     * @param label 칸의 이름
     * @param check 틀리게 적었으면 알려 줄 글, 맞으면 null
     */
    InputScreen(Screen parent, Component title, List<Component> lines, Component label, int maxLength, Component yes,
            Function<String, Component> check, Consumer<String> done) {
        super(parent, title);
        this.lines = lines;
        this.label = label;
        this.maxLength = maxLength;
        this.yes = yes;
        this.check = check;
        this.done = done;
    }

    @Override
    protected void build() {
        int y = heading();
        for (Component line : lines) y = centered(line, y, LIGHT);
        y += 6;
        boolean opened = box == null;
        int span = Math.min(width - 40, 260);
        box = labelled(box, (width - span) / 2, y, span, maxLength, "", label);
        if (opened) setFocused(box);
        y += LINE + BUTTON + 6;
        rowCentered(y, button(yes, this::submit), button(Texts.of("cancel"), this::onClose));
        if (error != null) centered(error, y + BUTTON + 6, RED);
    }

    private void submit() {
        String text = box.getValue().trim();
        error = check.apply(text);
        if (error != null) {
            rebuild();
            return;
        }
        onClose();
        done.accept(text);
    }

    @Override
    protected boolean keyDown(KeyPress key) {
        if (key.isEnter() && getFocused() == box) {
            submit();
            return true;
        }
        return super.keyDown(key);
    }
}
