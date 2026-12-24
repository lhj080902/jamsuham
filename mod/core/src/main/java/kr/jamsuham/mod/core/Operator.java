package kr.jamsuham.mod.core;

import java.util.List;
import java.util.function.Consumer;

/** 운영 일. {@link State#ops()} 일 때만 된다. 답은 게임 스레드에서 온다 */
public interface Operator {
    /**
     * 기다리는 입금 하나.
     *
     * @param until     그 회원의 지금 이용 기간 끝 (없거나 무기한이면 0)
     * @param suspended 정지된 회원
     * @param role      {@code staff}·{@code owner}, 보통 회원이면 null (관리자는 이런 입금을 처리하지 못한다)
     */
    record Deposit(String id, String member, String depositor, long amount, int days, int sessions, long createdAt,
                   long until, boolean forever, boolean suspended, String role) {

        /** 확인하면 끝나는 때. 무기한이면 0 */
        public long untilAfter(long now) {
            return forever ? 0 : Math.max(now, until) + days * 86_400_000L;
        }
    }

    /**
     * 회원 하나.
     *
     * @param active   지금 쓸 수 있다
     * @param until    이용 기간 끝 (없거나 무기한이면 0)
     * @param sessions 이용권에 적힌 동시 잠수 수
     * @param role     {@code staff}·{@code owner}, 보통 회원이면 null
     * @param using    지금 켜 둔 잠수
     * @param screens  열어 둔 웹 화면 수
     */
    record Member(String id, String name, List<String> accounts, boolean active, long until, boolean forever, int sessions,
                  boolean suspended, String role, List<Using> using, int screens) {}

    /** 켜 둔 잠수 하나. [since] = 들어간 때 (아직이면 0) */
    record Using(String server, String address, String account, State.Phase phase, long since) {}

    void deposits(Consumer<Reply<List<Deposit>>> done);

    /** 입금 확인. 값 = 실제로 끝나는 때 (무기한이면 0) */
    void confirm(String depositId, Consumer<Reply<Long>> done);

    /** 입금 거절. 까닭은 1~100자 */
    void reject(String depositId, String reason, Consumer<Reply<Void>> done);

    /** 회원 찾기. [query] 가 비면 최근에 로그인한 차례. [using] 이면 지금 쓰고 있는 사람만 */
    void members(String query, boolean using, Consumer<Reply<List<Member>>> done);

    /** 이용 기간을 [days]일 늘린다 (1~3650) */
    void extend(String memberId, int days, Consumer<Reply<Void>> done);

    /** 이용 기간이 끝나는 때를 정한다. [sessions] 는 그 회원의 지금 값을 그대로 넣는다 */
    void setUntil(String memberId, long until, int sessions, Consumer<Reply<Void>> done);
}
