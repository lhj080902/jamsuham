package kr.jamsuham.mod.core;

/**
 * 요청의 결과. 됐으면 {@link #code} 가 null 이고 {@link #value} 에 답이 있다.
 *
 * @param code     거절된 까닭의 이름 ({@code bad_code}·{@code rate_limited}·{@code in_use}·{@code no_license}·{@code limit} …).
 *                 우리 서버에 닿지 못했으면 {@link #NO_ANSWER}, 연결이 풀렸으면 {@code login_required}
 * @param message  서버가 적은 까닭 (한국어). 닿지 못했으면 null
 * @param label    {@code in_use} 일 때 누가 쓰고 있는지
 * @param canForce 다른 클라이언트가 들어가 있을 수 있다 — 묻고 {@code force} 로 켤 수 있다
 * @param canTake  게임이 들어가 있다 — 묻고 {@code take} 로 켤 수 있다
 */
public record Reply<T>(T value, String code, String message, String label, boolean canForce, boolean canTake) {
    public static final String NO_ANSWER = "no_answer";

    public boolean ok() {
        return code == null;
    }

    public static <T> Reply<T> of(T value) {
        return new Reply<>(value, null, null, null, false, false);
    }

    public static <T> Reply<T> failed(String code, String message) {
        return new Reply<>(null, code, message, null, false, false);
    }
}
