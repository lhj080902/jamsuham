package kr.jamsuham.mod.core;

import java.net.InetSocketAddress;

/** 게임 쪽이 해 주는 일. {@link #resolve} 와 {@link #log} 말고는 모두 게임 스레드에서 불린다 */
public interface GameHooks {
    /** 게임 스레드에서 실행하게 넘긴다. 아무 스레드에서나 부른다 */
    void run(Runnable task);

    /** {@link Jamsu#state()} 가 바뀌었다 — 열린 화면이 다시 그린다 */
    void changed();

    /**
     * 잠수를 켜려고 지금 들어가 있는 서버에서 나간다. 나간 뒤에는 평소처럼 {@link Joining#left} 를 부르면 된다
     * (까닭은 무엇으로 불러도 {@link LeaveReason#TAKEN} 으로 본다).
     *
     * @param startedHere 이 게임의 화면에서 [게임 나가고 잠수] 를 눌렀다 → 나간 뒤 잠수크래프트 화면을 띄운다
     */
    void leave(String serverName, boolean startedHere);

    void notice(Notice notice, String... values);

    /**
     * 게임의 주소 찾기 그대로 (SRV 포함). 통신 스레드에서 부르고 오래 걸려도 된다. 못 찾으면 null
     *
     * @param address 서버 목록에 적는 모양 그대로 ({@code play.example.kr}, {@code 1.2.3.4:25570})
     */
    InetSocketAddress resolve(String address);

    /** 게임 기록에 남긴다. 토큰·코드는 넣지 않는다. [error] 는 없어도 된다. 아무 스레드에서나 부른다 */
    void log(String message, Throwable error);
}
