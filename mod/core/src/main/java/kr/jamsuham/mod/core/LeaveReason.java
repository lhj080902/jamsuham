package kr.jamsuham.mod.core;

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
        throw new UnsupportedOperationException("Task 2");
    }
}
