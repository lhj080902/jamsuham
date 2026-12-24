package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/** 탭이 있는 화면: [내 잠수] [계정] [운영]. 탭마다 화면 하나다 */
public abstract class MainScreen extends ScrollScreen {
    private static final int TOP = 6;

    protected MainScreen(Screen parent) {
        super(parent, Texts.of("name"));
    }

    /** 지금 상태에 맞는 첫 화면을 띄운다 */
    public static void open(Screen parent) {
        Game.setScreen(switch (state().link()) {
            case NONE -> new LinkScreen(parent);
            case TERMS -> new TermsScreen(parent);
            case CONNECTING, ONLINE -> new ServersScreen(parent);
        });
    }

    /** 이 탭을 계속 보여도 되는 상태인지 */
    protected boolean fits(State state) {
        return state.link() == State.Link.ONLINE || state.link() == State.Link.CONNECTING;
    }

    /** 탭 아래에 굴러가지 않는 것을 놓고 본문이 시작하는 y 를 돌려준다 */
    protected int header(int y) {
        return y;
    }

    /** 맨 아래에 굴러가지 않는 것을 놓고 본문이 끝나는 y 를 돌려준다 */
    protected int footer() {
        return height - TOP;
    }

    @Override
    protected void ticked() {
        if (!fits(state())) open(parent);
    }

    @Override
    public void changed() {
        rebuild();
    }

    @Override
    protected final void buildFixed() {
        State state = state();
        Button servers = tab(Texts.of("tab.servers"), ServersScreen.class, () -> new ServersScreen(parent));
        Button account = tab(Texts.of("tab.account"), AccountScreen.class, () -> new AccountScreen(parent));
        if (state.ops()) {
            Component label = state.pendingDeposits() > 0 ? Texts.of("tab.ops_count", state.pendingDeposits()) : Texts.of("tab.ops");
            row(left, TOP, servers, account, tab(label, OpsScreen.class, () -> new OpsScreen(parent)));
        } else {
            row(left, TOP, servers, account);
        }
        rowRight(right, TOP, button(Texts.of("close"), this::onClose));
        area(header(TOP + BUTTON + 5), footer());
    }

    private Button tab(Component label, Class<? extends MainScreen> type, Supplier<MainScreen> screen) {
        Button tab = button(label, () -> Game.setScreen(screen.get()));
        tab.active = getClass() != type;
        return tab;
    }
}
