package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.Safe;
import kr.jamsuham.mod.compat.KeyPress;
import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** 연결 전: 웹에 나온 코드를 적는다 */
final class LinkScreen extends JamsuScreen {
    private static final int SPAN = 120;

    private EditBox code;
    private Component error;
    private boolean sending;

    LinkScreen(Screen parent) {
        super(parent, Texts.of("link.title"));
    }

    @Override
    protected void build() {
        int y = centered(Texts.of("link.guide"), heading(), DIM) + 6;
        boolean opened = code == null;
        code = field(code, (width - SPAN) / 2, y, SPAN, 12, "", Texts.of("link.code"));
        if (opened) {
            code.setResponder(text -> Safe.run("코드 칸", () -> upperCase(text)));
            setFocused(code);
        }
        y += BUTTON + 8;
        Button link = button(Texts.of("link.yes"), this::send);
        link.active = !sending;
        rowCentered(y, link, openWeb(), button(Texts.of("close"), this::onClose));
        if (error != null) centered(error, y + BUTTON + 8, RED);
    }

    /** 코드는 대문자로 보인다. 글을 바꾸면 커서가 끝으로 가므로 있던 자리로 돌려놓는다 */
    private void upperCase(String text) {
        String upper = text.toUpperCase(Locale.ROOT);
        if (upper.equals(text)) return;
        int cursor = code.getCursorPosition();
        code.setValue(upper);
        code.setCursorPosition(cursor);
        code.setHighlightPos(cursor);
    }

    private void send() {
        if (sending || code.getValue().isBlank()) return;
        sending = true;
        error = null;
        rebuild();
        // 되면 상태가 바뀌어서 목록 화면으로 넘어간다
        jamsu().link(code.getValue(), reply -> {
            sending = false;
            error = reply.ok() ? null : Texts.error(reply);
            if (showing()) rebuild();
            else if (error != null) Texts.toast(error);
        });
    }

    @Override
    protected void ticked() {
        if (state().link() != State.Link.NONE) MainScreen.open(parent);
    }

    @Override
    protected boolean keyDown(KeyPress key) {
        if (key.isEnter() && getFocused() == code) {
            send();
            return true;
        }
        return super.keyDown(key);
    }
}
