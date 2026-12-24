package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.Jamsu;
import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** [내 잠수]: 서버마다 상태와 켜고 끄는 단추 */
final class ServersScreen extends MainScreen {
    private static final int GREEN = 0xFF7BE07B;
    private static final int BLUE = 0xFF7FD0FF;
    /** 상태 표시(●)가 쓰는 폭 */
    private static final int SYMBOL = 12;

    ServersScreen(Screen parent) {
        super(parent);
    }

    @Override
    protected int footer() {
        State state = state();
        int y = height - BUTTON - 6;
        Button web = openWeb();
        if (canAdd(state)) {
            rowRight(right, y, button(Texts.of("add.open"), () -> Game.setScreen(new AddServerScreen(this))), web);
        } else {
            rowRight(right, y, web);
        }
        boolean licensed = state.license().active();
        String text = (state.link() != State.Link.ONLINE ? Texts.of("link.connecting")
                : licensed ? Texts.of("servers.count", state.inCloud(), state.license().limit()) : Texts.of("license.none")).getString();
        int color = state.link() != State.Link.ONLINE ? YELLOW : licensed ? DIM : RED;
        drawn(canvas -> canvas.text(font, text, left, y + 6, color));
        return y - 6;
    }

    /** 목록에 없는 서버에 들어가 있을 때만 넣을 수 있다. 잠수는 지금 게임 계정으로 하므로 그 계정이 회원에 연결돼 있어야 한다 */
    private static boolean canAdd(State state) {
        if (state.current() == null || state.playing() != null || !state.gameAccount()) return false;
        String key = Jamsu.addressKey(state.current());
        return state.servers().stream().noneMatch(server -> Jamsu.addressKey(server.address()).equals(key));
    }

    @Override
    protected int buildBody() {
        List<State.Server> servers = state().servers();
        if (servers.isEmpty()) return paragraph(Texts.of("servers.empty"), left, 8, right - left, DIM) + 8;
        int y = 0;
        for (State.Server server : servers) {
            if (y > 0) rule(y);
            y = server(server, y + 5);
        }
        return y;
    }

    private int server(State.Server server, int y) {
        int top = y;
        int x = left + SYMBOL;
        int width = buttons(y, action(server)) - 8 - x;

        boolean on = server.on();
        String symbol = server.playingHere() ? "▶" : on ? "●" : "○";
        int color = server.playingHere() ? BLUE : !on ? DIM : server.phase() == State.Phase.ONLINE ? GREEN : YELLOW;
        paint(y, LINE, (canvas, at) -> canvas.text(font, symbol, left, at, color));

        String title = cut(server.title(), width);
        text(x, y, width, WHITE, title);
        // 상태는 이름 옆에. 자리가 모자라면 아랫줄로 (시간이 흐르며 조금 길어질 자리를 남긴다)
        int beside = x + font.width(title) + 8;
        if (beside + font.width(Texts.status(server)) + 12 > x + width) {
            y += LINE;
            beside = x;
        }
        text(beside, y, x + width - beside, color, () -> Texts.status(server).getString());
        y += LINE;

        String account = server.accountName() != null ? server.accountName() : Texts.of("servers.no_account").getString();
        text(x, y, width, DIM, account + " · " + server.address());
        y += LINE;
        String explanation = Texts.explanation(server);
        if (explanation != null) y = paragraph(Component.literal(explanation), x, y, width, DIM);
        if (server.problem() != null) y = paragraph(Texts.problem(server.problem()), x, y, width, RED);
        return Math.max(y, top + BUTTON) + 4;
    }

    private Button action(State.Server server) {
        Button button;
        if (server.playingHere()) {
            button = button(Texts.of("servers.take"), () -> Game.setScreen(new AskScreen(this, Texts.of("take.here"),
                    List.of(Texts.of("take.here_body", server.title())), Texts.of("servers.take"), () -> start(server.id(), true, false))));
        } else if (server.on()) {
            button = button(Texts.of("servers.stop"), () -> jamsu().stop(server.id(), reply -> {
                if (!reply.ok() && !showing()) Texts.toast(Texts.error(reply));
            }));
        } else {
            button = button(Texts.of("servers.start"), () -> start(server.id(), false, false));
        }
        button.active = !server.busy();
        return button;
    }

    /** 켠다. 거절된 까닭은 그 줄에 붉게 보이고(State.Server.problem), 물어보고 켤 수 있는 것이면 묻는다 */
    private void start(String id, boolean take, boolean force) {
        jamsu().start(id, take, force, reply -> {
            if (reply.ok()) return;
            if (!showing()) {
                Texts.toast(Texts.error(reply));
            } else if (reply.canTake()) {
                Game.setScreen(new AskScreen(this, Texts.of("take.other"), List.of(Texts.of("take.other_body", reply.label())),
                        Texts.of("take.yes"), () -> start(id, true, force)));
            } else if (reply.canForce()) {
                Game.setScreen(new AskScreen(this, Texts.of("force.title"), List.of(Texts.of("force.body")),
                        Texts.of("force.yes"), () -> start(id, take, true)));
            }
        });
    }
}
