package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.screens.Screen;

/** 약관이 바뀌어서 웹에서 동의할 때까지 쓸 수 없다 */
final class TermsScreen extends JamsuScreen {
    TermsScreen(Screen parent) {
        super(parent, Texts.of("name"));
    }

    @Override
    protected void build() {
        int y = centered(Texts.of("terms.body"), heading(), WHITE) + LINE;
        rowCentered(y, openWeb(), button(Texts.of("close"), this::onClose));
    }

    @Override
    protected void ticked() {
        if (state().link() != State.Link.TERMS) MainScreen.open(parent);
    }
}
