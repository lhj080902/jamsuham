package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.KoreanDay;
import kr.jamsuham.mod.core.Notice;
import kr.jamsuham.mod.core.Operator;
import kr.jamsuham.mod.core.Reply;
import kr.jamsuham.mod.core.State;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.Set;

/** 화면과 알림의 글. 말은 웹과 같게 한다. 번역 열쇠는 모두 "jamsucraft." 로 시작한다 */
public final class Texts {
    /** 이용 기간과 날짜는 웹처럼 한국 시각으로 본다 */
    static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final String PREFIX = "jamsucraft.";
    /** 꺼졌다는 말뿐이라 더 알려 주는 것이 없는 상태 글 (서버가 적는 그대로) */
    private static final Set<String> PLAIN = Set.of("꺼짐", "연결을 끊었습니다", "Disconnected");

    private Texts() {}

    static Component of(String key, Object... values) {
        return Component.translatable(PREFIX + key, values);
    }

    /** 결과와 소식은 채팅이 아니라 오른쪽 위 알림으로만 알린다 */
    public static void toast(Component text) {
        Game.toast(of("name"), text);
    }

    public static Component notice(Notice notice, String... values) {
        Object[] shown = new Object[values.length];
        System.arraycopy(values, 0, shown, 0, values.length);
        if (notice == Notice.RESTORE_FAILED) shown[1] = problem(values[1]);
        if (notice == Notice.DEPOSIT && values[1].matches("\\d{1,18}")) shown[1] = money(Long.parseLong(values[1]));
        return of("notice." + notice.name().toLowerCase(Locale.ROOT), shown);
    }

    // ------------------------------------------------------------ 거절된 까닭

    static Component error(Reply<?> reply) {
        return reason(reply.code(), reply.message());
    }

    /** {@link State.Server#problem} 처럼 까닭의 이름이거나 서버가 적은 글인 것 */
    static Component problem(String problem) {
        return reason(problem, problem);
    }

    /** 아는 까닭이면 우리 글(한·영), 모르는 것이면 서버가 적은 글 */
    private static Component reason(String code, String message) {
        if (Language.getInstance().has(PREFIX + "error." + code)) return of("error." + code);
        return message == null || message.isBlank() ? of("error") : Component.literal(message);
    }

    // ------------------------------------------------------------ 시간과 돈

    static Component duration(long ms) {
        long minutes = Math.max(0, ms) / 60_000;
        long hours = minutes / 60;
        if (hours >= 24) return of("duration.days", hours / 24, hours % 24);
        return hours > 0 ? of("duration.hours", hours, minutes % 60) : of("duration.minutes", minutes);
    }

    static Component date(LocalDate day) {
        return of("date", String.valueOf(day.getYear()), "%02d".formatted(day.getMonthValue()), "%02d".formatted(day.getDayOfMonth()),
                day.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH), String.valueOf(day.getDayOfMonth()));
    }

    /** 얼마나 지났는지. 하루가 넘으면 날짜와 시각 */
    static Component ago(long at) {
        long minutes = Math.max(0, System.currentTimeMillis() - at) / 60_000;
        if (minutes < 1) return of("ago.now");
        if (minutes < 60) return of("ago.minutes", minutes);
        if (minutes < 24 * 60) return of("ago.hours", minutes / 60);
        ZonedDateTime when = Instant.ofEpochMilli(at).atZone(KOREA);
        return of("ago.date", date(when.toLocalDate()), when.format(DateTimeFormatter.ofPattern("HH:mm")));
    }

    static Component money(long won) {
        return of("money", String.format(Locale.ROOT, "%,d", won));
    }

    // ------------------------------------------------------------ 이용 기간

    /** 쓸 수 있는 이용 기간의 끝. 끝이 없으면(무기한, 누구나 쓰게 열어 둔 서버) 무기한 */
    static Component until(boolean forever, long until) {
        return forever || until == 0 ? of("license.forever") : of("license.until", date(KoreanDay.last(until)));
    }

    static Component access(Operator.Member member) {
        if (member.suspended()) return of("license.suspended");
        if (!member.active()) return of("license.none");
        Component until = until(member.forever(), member.until());
        if (member.forever() || member.until() == 0) return until;
        long left = ChronoUnit.DAYS.between(LocalDate.now(KOREA), KoreanDay.last(member.until()));
        return of("list", until, left > 0 ? of("license.days_left", left) : of("license.today"));
    }

    /** 주인·관리자면 이름 뒤에 붙는 표시, 아니면 이름 그대로 */
    static String named(String name, String role) {
        return role == null ? name : name + " (" + of("role." + role).getString() + ")";
    }

    // ------------------------------------------------------------ 잠수 상태

    static Component status(State.Server server) {
        if (server.playingHere()) return of("status.playing");
        if (!server.on() && server.elsewhere() != null) return of("status.elsewhere", server.elsewhere());
        if (server.onPhone()) {
            return server.onlineSince() > 0 ? of("status.phone_for", duration(System.currentTimeMillis() - server.onlineSince())) : of("status.phone");
        }
        return phase(server.on() && server.phase() == State.Phase.OFF ? State.Phase.WAITING : server.phase(), server.onlineSince(), server.nextAttemptAt());
    }

    /**
     * @param since 들어간 때 (0 = 모름)
     * @param next  다시 접속할 때 (0 = 모름)
     */
    static Component phase(State.Phase phase, long since, long next) {
        long now = System.currentTimeMillis();
        return switch (phase) {
            case ONLINE -> since > 0 ? of("status.online_for", duration(now - since)) : of("status.online");
            case CONNECTING -> of("status.connecting");
            case WAITING -> next > now ? of("status.waiting_for", (next - now + 999) / 1000) : of("status.waiting");
            case OFF -> of("status.off");
        };
    }

    /** 꺼진 까닭이나 기다리는 까닭. 더 알려 줄 것이 없으면 null */
    static String explanation(State.Server server) {
        String message = server.message();
        boolean running = server.phase() == State.Phase.ONLINE || server.phase() == State.Phase.CONNECTING;
        return running || server.playingHere() || message == null || message.isBlank() || PLAIN.contains(message) ? null : message;
    }
}
