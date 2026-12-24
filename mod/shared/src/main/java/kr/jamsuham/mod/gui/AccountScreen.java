package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.UUID;

/** [계정]: 회원과 이용 기간, 연결된 마인크래프트 계정, 이 컴퓨터의 설정 */
final class AccountScreen extends MainScreen {
    AccountScreen(Screen parent) {
        super(parent);
    }

    @Override
    protected int footer() {
        int y = height - BUTTON - 6;
        rowRight(right, y, openWeb());
        return y - 6;
    }

    @Override
    protected int buildBody() {
        State state = state();
        int width = right - left;
        int y = 8;
        if (state.member() != null) y = paragraph(Texts.of("account.member", state.member()), left, y, width, WHITE);
        y = license(state.license(), y, width) + 8;

        y = paragraph(Texts.of("account.games"), left, y, width, WHITE);
        UUID playing = minecraft.getUser().getProfileId();
        for (State.Account account : state.accounts()) {
            boolean now = playing != null && playing.toString().replace("-", "").equalsIgnoreCase(account.uuid().replace("-", ""));
            Component line = now ? Texts.of("account.game_now", account.name()) : Component.literal("· " + account.name());
            y = paragraph(line, left + 6, y, width - 6, DIM);
        }
        if (!state.gameAccount() && state.link() == State.Link.ONLINE) y = paragraph(Texts.of("account.game_missing"), left, y, width, YELLOW);
        y += 8;

        place(button(Texts.of("account.restore", Texts.of(state.restore() ? "on" : "off")), () -> jamsu().setRestore(!state().restore())), left, y);
        y += BUTTON + 8;
        if (state.staff() && !state.ops()) y = paragraph(Texts.of("account.ops_hint"), left, y, width, DIM) + 8;
        place(button(Texts.of("account.unlink"), () -> Game.setScreen(new AskScreen(this, Texts.of("unlink.title"), List.of(Texts.of("unlink.body")),
                Texts.of("unlink.yes"), () -> jamsu().unlink()))), left, y);
        return y + BUTTON + 8;
    }

    private int license(State.License license, int y, int width) {
        if (license.active()) return paragraph(Texts.of("account.license", Texts.until(license.forever(), license.until()), license.limit()), left, y, width, WHITE);
        y = paragraph(Texts.of(license.suspended() ? "account.suspended" : "account.no_license"), left, y, width, RED);
        return license.reason() == null || license.reason().isBlank() ? y : paragraph(Component.literal(license.reason()), left, y, width, RED);
    }
}
