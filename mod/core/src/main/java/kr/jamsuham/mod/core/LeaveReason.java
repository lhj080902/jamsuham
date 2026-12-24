package kr.jamsuham.mod.core;

import java.util.Locale;
import java.util.Set;

/** 게임이 서버에서 나온 까닭. 이어받은 잠수를 되돌릴지 정한다 (설계 4.5) */
public enum LeaveReason {
    /** 직접 나감, 게임 창 닫기 */
    BY_HAND(true),
    /** 서버가 꺼짐·다시 시작·점검 */
    CLOSED(true),
    /** 인터넷 끊김 */
    LOST(true),
    /** 다른 곳에서 같은 계정으로 접속해 튕김 */
    DUPLICATE(false),
    /** 킥·밴 */
    KICKED(false),
    /** 잠수를 켜려고 나옴 (서버가 이미 켰다) */
    TAKEN(false);

    private static final Set<String> LOST_KEYS = Set.of(
            "disconnect.timeout", "disconnect.endofstream", "disconnect.lost", "disconnect.genericreason", "disconnect.overflow",
            // 게임이 까닭을 받지 못하고 끊겼을 때
            "multiplayer.disconnect.generic");

    /** 잠수를 다시 켜는 까닭인지 */
    public final boolean restores;

    LeaveReason(boolean restores) {
        this.restores = restores;
    }

    /**
     * 게임이 알려 준 끊긴 까닭으로 고른다. 차례: 중복 접속 → 서버 꺼짐 → 인터넷 끊김 → 킥.
     *
     * @param key  번역 열쇠 (예: {@code multiplayer.disconnect.duplicate_login}). 번역 글이 아니면 null
     * @param text 화면에 보이는 글 (색 없이). 없으면 null
     */
    public static LeaveReason classify(String key, String text) {
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        String t = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (k.equals("multiplayer.disconnect.duplicate_login")
                || has(t, "logged in from another location", "다른 곳에서 로그인", "다른 위치에서", "already connected", "이미 접속", "이미 서버에")) {
            return DUPLICATE;
        }
        if (k.equals("multiplayer.status.quitting") || k.equals("disconnect.quitting")) return BY_HAND;
        if (k.equals("multiplayer.disconnect.server_shutdown")
                || has(t, "server closed", "server stop", "server is stopping", "restart", "reboot", "shutting down", "maintenance",
                        "재시작", "다시 시작", "재부팅", "리붓", "리부트", "리부팅", "점검",
                        "서버가 닫", "서버를 닫", "서버 닫", "서버가 꺼", "서버 종료", "서버가 종료", "서버를 종료")) {
            return CLOSED;
        }
        if (LOST_KEYS.contains(k)
                || has(t, "timed out", "timeoutexception", "connection reset", "connection lost", "lost connection", "connection error", "encountered a problem",
                        "ioexception", "socketexception", "시간 초과", "연결이 끊")) {
            return LOST;
        }
        return key == null && t.isBlank() ? LOST : KICKED;
    }

    private static boolean has(String text, String... parts) {
        for (String p : parts) if (text.contains(p)) return true;
        return false;
    }
}
