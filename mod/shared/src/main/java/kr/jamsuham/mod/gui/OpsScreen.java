package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.compat.KeyPress;
import kr.jamsuham.mod.core.Operator;
import kr.jamsuham.mod.core.Reply;
import kr.jamsuham.mod.core.State;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** [운영]: 기다리는 입금, 회원 찾기, 지금 사용 중. 웹에서 이 컴퓨터를 허용한 주인·관리자만 */
final class OpsScreen extends MainScreen {
    private enum Tab { DEPOSITS, MEMBERS, USING }

    private Tab tab = Tab.DEPOSITS;
    /** 받아 둔 목록. 아직이면 null */
    private List<Operator.Deposit> deposits;
    private List<Operator.Member> members;
    private Component error;
    /** 보낸 요청의 차례. 늦게 온 앞 요청의 답은 버린다 */
    private int turn;
    private int seenDeposits = state().pendingDeposits();
    /** 입금을 확인하기 전에 새로 받는 중 */
    private boolean checking;
    private EditBox search;

    OpsScreen(Screen parent) {
        super(parent);
        load();
    }

    @Override
    protected boolean fits(State state) {
        return super.fits(state) && state.ops();
    }

    /** 이 화면에 상관있는 소식은 입금 수뿐이다. 새 입금이 왔거나 다른 곳에서 처리했으면 목록도 새로 받는다 */
    @Override
    public void changed() {
        if (state().pendingDeposits() == seenDeposits) return;
        seenDeposits = state().pendingDeposits();
        if (tab == Tab.DEPOSITS && !checking) load();
        rebuild();
    }

    /** 지금 탭의 목록을 새로 받는다. 받는 동안 앞의 목록은 그대로 보인다 */
    void load() {
        int mine = ++turn;
        checking = false;
        switch (tab) {
            case DEPOSITS -> jamsu().operator().deposits(reply -> arrived(mine, reply, list -> deposits = list));
            case MEMBERS -> jamsu().operator().members(search == null ? "" : search.getValue().trim(), false, reply -> arrived(mine, reply, list -> members = list));
            case USING -> jamsu().operator().members("", true, reply -> arrived(mine, reply, list -> members = list));
        }
    }

    private <T> void arrived(int mine, Reply<T> reply, Consumer<T> keep) {
        if (mine != turn) return;
        error = reply.ok() ? null : Texts.error(reply);
        if (reply.ok()) keep.accept(reply.value());
        if (showing()) rebuild();
    }

    private void open(Tab next) {
        tab = next;
        members = null;
        error = null;
        load();
        rebuild();
    }

    @Override
    protected int header(int y) {
        int waiting = state().pendingDeposits();
        row(left, y, opens(Tab.DEPOSITS, waiting > 0 ? Texts.of("ops.deposits_count", waiting) : Texts.of("ops.deposits")),
                opens(Tab.MEMBERS, Texts.of("ops.members")), opens(Tab.USING, Texts.of("ops.using")));
        rowRight(right, y, button(Texts.of("ops.reload"), this::load));
        y += BUTTON + 5;
        if (tab != Tab.MEMBERS) return y;

        Button find = button(Texts.of("ops.find"), this::load);
        search = field(search, left, y, right - left - find.getWidth() - GAP, 40, "", Texts.of("ops.search"));
        rowRight(right, y, find);
        return y + BUTTON + 5;
    }

    private Button opens(Tab next, Component label) {
        Button button = button(label, () -> open(next));
        button.active = tab != next;
        return button;
    }

    @Override
    protected boolean keyDown(KeyPress key) {
        if (key.isEnter() && search != null && getFocused() == search) {
            load();
            return true;
        }
        return super.keyDown(key);
    }

    @Override
    protected int buildBody() {
        int width = right - left;
        List<?> list = tab == Tab.DEPOSITS ? deposits : members;
        if (error != null) return paragraph(error, left, 8, width, RED) + 8;
        if (list == null) return paragraph(Texts.of("ops.loading"), left, 8, width, DIM) + 8;
        if (list.isEmpty()) {
            boolean found = tab == Tab.MEMBERS && !search.getValue().isBlank();
            Component empty = Texts.of(tab == Tab.DEPOSITS ? "ops.no_deposits" : tab == Tab.USING ? "ops.no_using" : found ? "ops.not_found" : "ops.no_members");
            return paragraph(empty, left, 8, width, DIM) + 8;
        }
        int y = 0;
        for (Object item : list) {
            if (y > 0) rule(y);
            y = item instanceof Operator.Deposit deposit ? deposit(deposit, y + 5) : member((Operator.Member) item, y + 5);
        }
        return y;
    }

    // ------------------------------------------------------------ 입금

    private int deposit(Operator.Deposit deposit, int y) {
        Button confirm = button(Texts.of("deposit.confirm"), () -> askConfirm(deposit.id()));
        Button reject = button(Texts.of("deposit.reject"), () -> askReject(deposit));
        confirm.active = !checking;
        int width = buttons(y, confirm, reject) - 8 - left;
        text(left, y, width, WHITE, paid(deposit).getString());
        text(left, y + LINE, width, DIM, () -> Texts.of("list", gets(deposit), Texts.ago(deposit.createdAt())).getString());
        return y + LINE * 2 + 4;
    }

    /** 통장과 견줄 것: 입금자와 금액 */
    private static Component paid(Operator.Deposit deposit) {
        return Texts.of("deposit.paid", deposit.depositor(), Texts.money(deposit.amount()));
    }

    /** 누가 며칠을 받는지 */
    private static Component gets(Operator.Deposit deposit) {
        return Texts.of("deposit.gets", Texts.named(deposit.member(), deposit.role()), deposit.days());
    }

    /** 다른 곳에서 처리했거나 그 사이 기간이 바뀌었을 수 있다 → 새로 받은 것으로 묻는다 */
    private void askConfirm(String id) {
        int mine = ++turn;
        checking = true;
        rebuild();
        jamsu().operator().deposits(reply -> {
            if (mine != turn) return;
            checking = false;
            arrived(mine, reply, list -> deposits = list);
            if (!reply.ok() || !showing()) return;
            for (Operator.Deposit now : reply.value()) {
                if (now.id().equals(id)) {
                    Game.setScreen(new AskScreen(this, Texts.of("deposit.ask"), confirmLines(now), Texts.of("deposit.confirm"), () -> confirm(now)));
                    return;
                }
            }
            Texts.toast(Texts.of("deposit.gone"));
        });
    }

    private static List<Component> confirmLines(Operator.Deposit deposit) {
        List<Component> lines = new ArrayList<>();
        lines.add(paid(deposit));
        lines.add(gets(deposit));
        lines.add(Texts.of("deposit.check"));
        long until = deposit.untilAfter(System.currentTimeMillis());
        lines.add(until == 0 ? Texts.of("license.stays_forever") : Texts.of("deposit.result", deposit.days(), Texts.until(false, until)));
        if (deposit.suspended()) lines.add(Texts.of("deposit.suspended"));
        return lines;
    }

    private void confirm(Operator.Deposit deposit) {
        jamsu().operator().confirm(deposit.id(), reply -> {
            Texts.toast(reply.ok() ? Texts.of("list", Texts.of("deposit.confirmed"), Texts.until(reply.value() == 0, reply.value())) : Texts.error(reply));
            load();
        });
    }

    private void askReject(Operator.Deposit deposit) {
        Game.setScreen(new InputScreen(this, Texts.of("deposit.ask_reject"), List.of(paid(deposit), gets(deposit)), Texts.of("deposit.reason"), 100, Texts.of("deposit.reject"),
                reason -> reason.isEmpty() ? Texts.of("deposit.no_reason") : null,
                reason -> jamsu().operator().reject(deposit.id(), reason, reply -> {
                    Texts.toast(reply.ok() ? Texts.of("deposit.rejected") : Texts.error(reply));
                    load();
                })));
    }

    // ------------------------------------------------------------ 회원

    private int member(Operator.Member member, int y) {
        int top = y;
        int width = right - left;
        if (tab == Tab.MEMBERS) width = buttons(y, button(Texts.of("member.open"), () -> Game.setScreen(new MemberScreen(this, member)))) - 8 - left;
        text(left, y, width, WHITE, Texts.named(member.name(), member.role()));
        y += LINE;
        if (tab == Tab.MEMBERS) {
            text(left, y, width, member.active() ? DIM : RED, Texts.access(member).getString());
            y += LINE;
        } else {
            for (Operator.Using using : member.using()) {
                text(left + 6, y, width - 6, DIM, () -> Texts.of("using.line", using.server(), using.account(), Texts.phase(using.phase(), using.since(), 0)).getString());
                y += LINE;
            }
            if (member.screens() > 0) {
                text(left + 6, y, width - 6, DIM, Texts.of("using.site").getString());
                y += LINE;
            }
        }
        return Math.max(y, top + (tab == Tab.MEMBERS ? BUTTON : 0)) + 4;
    }
}
