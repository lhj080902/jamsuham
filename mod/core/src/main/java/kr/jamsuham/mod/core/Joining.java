package kr.jamsuham.mod.core;

/**
 * 서버 하나에 들어가는 일 하나. {@link Jamsu#join} 이 만들고, 게임 쪽은 들어가기부터 나올 때까지 이것 하나를 쥐고 있는다.
 * 모두 게임 스레드에서 부르며 바로 돌아온다. 끝난 뒤에 또 불러도 아무 일도 없다.
 */
public interface Joining {
    enum Step {
        /** 들어가도 된다 (처음부터 이것이면 기다리는 화면을 띄우지 않는다) */
        GO,
        /** 잠수 상태를 알아보는 중 (다시 붙기 2초, 주소 찾기 1초까지) */
        CHECKING,
        /** 잠수를 끊는 중 (8초까지) */
        STOPPING
    }

    /** 지금 어디까지 왔는지. 기다리는 화면이 틱마다 본다 */
    Step step();

    /** {@link Step#STOPPING} 일 때 끊고 있는 서버의 이름, 아니면 null */
    String serverName();

    /** [기다리지 않고 들어가기] — 그 뒤로 {@link #step()} 은 {@link Step#GO} */
    void skip();

    /** [취소] — 들어가지 않는다. 이미 끊은 잠수는 10초 뒤 다시 켠다 */
    void cancel();

    /** 서버에 들어갔다 (플레이 화면이 됐을 때 한 번) */
    void entered();

    /** 들어가지 못했다 (연결 실패·로그인 거절·연결 화면에서 취소) */
    void failed();

    /** 들어갔던 서버에서 나왔다 */
    void left(LeaveReason reason);
}
