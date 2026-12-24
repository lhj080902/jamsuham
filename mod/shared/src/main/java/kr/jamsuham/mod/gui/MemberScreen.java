package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.KoreanDay;
import kr.jamsuham.mod.core.Operator;
import kr.jamsuham.mod.core.Reply;
import net.minecraft.network.chat.Component;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;

/** 회원 하나의 이용 기간을 늘리거나 끝나는 날을 정한다. 바꾸기 전에 한 번 더 묻는다 */
final class MemberScreen extends JamsuScreen {
    private static final long DAY = 86_400_000L;
    private static final int MAX_DAYS = 3650;

    private final OpsScreen list;
    private Operator.Member member;

    MemberScreen(OpsScreen list, Operator.Member member) {
        super(list, Component.literal(Texts.named(member.name(), member.role())));
        this.list = list;
        this.member = member;
    }

    @Override
    protected void build() {
        int y = heading();
        y = centered(Component.literal(String.join(", ", member.accounts())), y, DIM);
        y = centered(Texts.access(member), y, member.active() ? WHITE : RED);
        y = centered(Texts.of("member.sessions", member.sessions()), y, DIM) + LINE;
        rowCentered(y, button(Texts.of("member.plus", 7), () -> askExtend(7)), button(Texts.of("member.plus", 30), () -> askExtend(30)),
                button(Texts.of("member.days"), this::typeDays), button(Texts.of("member.end"), this::typeEnd));
        rowCentered(y + BUTTON + 8, button(Texts.of("back"), this::onClose));
    }

    private void typeDays() {
        Game.setScreen(new InputScreen(this, Texts.of("member.days_title", member.name()), List.of(), Texts.of("member.days_label"), 4, Texts.of("next"),
                text -> days(text) == 0 ? Texts.of("member.bad_days") : null, text -> askExtend(days(text))));
    }

    /** 1~3650, 아니면 0 */
    private static int days(String text) {
        int days = text.matches("\\d{1,4}") ? Integer.parseInt(text) : 0;
        return days <= MAX_DAYS ? days : 0;
    }

    private void askExtend(int days) {
        List<Component> lines = member.forever() ? List.of(Texts.of("license.stays_forever"))
                : change(Math.max(System.currentTimeMillis(), member.until()) + days * DAY);
        Game.setScreen(new AskScreen(this, Texts.of("member.ask_extend", member.name(), days), lines, Texts.of("member.plus", days),
                () -> jamsu().operator().extend(member.id(), days, reply -> done(reply, "member.extended"))));
    }

    private void typeEnd() {
        Game.setScreen(new InputScreen(this, Texts.of("member.end_title", member.name()), List.of(), Texts.of("member.end_label"), 10, Texts.of("next"),
                text -> day(text) == null ? Texts.of("member.bad_day") : null, text -> askEnd(day(text))));
    }

    /** 오늘부터의 날짜, 잘못 적었거나 지난 날이면 null */
    private static LocalDate day(String text) {
        try {
            LocalDate day = LocalDate.parse(text);
            return text.length() == 10 && !day.isBefore(LocalDate.now(Texts.KOREA)) ? day : null;
        } catch (DateTimeException e) {
            return null;
        }
    }

    private void askEnd(LocalDate day) {
        long until = KoreanDay.endOf(day);
        Game.setScreen(new AskScreen(this, Texts.of("member.ask_end", member.name(), Texts.date(day)), change(until), Texts.of("member.set"),
                () -> jamsu().operator().setUntil(member.id(), until, member.sessions(), reply -> done(reply, "member.changed"))));
    }

    private List<Component> change(long until) {
        return List.of(Texts.of("member.now", Texts.access(member)), Texts.of("member.after", Texts.until(false, until)));
    }

    /** 바뀐 값은 새로 받아서 보인다 (id 로 찾으면 그 회원이 나온다) */
    private void done(Reply<Void> reply, String text) {
        Texts.toast(reply.ok() ? Texts.of(text) : Texts.error(reply));
        list.load();
        jamsu().operator().members(member.id(), false, found -> {
            if (!found.ok()) return;
            for (Operator.Member now : found.value()) {
                if (now.id().equals(member.id())) member = now;
            }
            if (showing()) rebuild();
        });
    }
}
