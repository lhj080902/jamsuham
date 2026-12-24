package kr.jamsuham.mod.core;

/** 게임 오른쪽 위에 띄울 알림. 글은 게임 쪽 언어 파일에 있다 ({@code jamsucraft.notice.<이름 소문자>}) */
public enum Notice {
    /** 웹과 연결됐다 (값: 회원 이름) */
    LINKED,
    /** 웹에서 이 기기를 로그아웃시켰다 */
    UNLINKED,
    /** 잠수를 끊고 들어왔다 (값: 서버 이름) */
    TOOK,
    /** 나와서 잠수를 다시 켰다 (값: 서버 이름) */
    RESTORED,
    /** 다시 켜지 못했다 (값: 서버 이름, 까닭) */
    RESTORE_FAILED,
    /** 잠수를 시작해 게임을 나왔다 (값: 서버 이름) */
    LEFT_FOR_AFK,
    /** 새 입금 (값: 입금자, 금액) */
    DEPOSIT
}
