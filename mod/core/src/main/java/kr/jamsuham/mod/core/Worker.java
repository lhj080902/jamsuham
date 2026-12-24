package kr.jamsuham.mod.core;

/** 일하는 차례와 시각. 시험에서는 손으로 돌리는 것으로 바꾼다 */
interface Worker {
    /** 지나간 시간을 잴 때 쓰는 시각(ms). 컴퓨터 시계를 바꿔도 뛰지 않는다. 아무 스레드에서나 부른다 */
    long now();

    /** 컴퓨터 시계(ms). 우리 서버가 준 시각을 고칠 때만 쓴다 */
    long clock();

    /** 일꾼 스레드에서 차례대로 한다. 아무 스레드에서나 부른다 */
    void run(Runnable task);

    /** 일꾼 스레드에서 [ms] 뒤에 한다. 취소는 없다 — 그때 가서 아직 할 일인지 보고 한다 */
    void after(long ms, Runnable task);

    /** 오래 걸릴 수 있는 일(주소 찾기)을 다른 스레드에서 한다 */
    void aside(Runnable task);

    void close();
}
