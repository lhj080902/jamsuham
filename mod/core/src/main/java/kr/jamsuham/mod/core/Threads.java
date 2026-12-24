package kr.jamsuham.mod.core;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** 진짜 일꾼. 모두 데몬 스레드라 게임이 꺼지는 것을 막지 않는다. 닫은 뒤에 온 일은 버린다 */
final class Threads implements Worker {
    private final ScheduledThreadPoolExecutor one = new ScheduledThreadPoolExecutor(1, Threads::daemon, new ThreadPoolExecutor.DiscardPolicy());
    /** 0 은 곳곳에서 "아직" 이라는 뜻이라 1부터 센다 */
    private final long start = System.nanoTime() - 1_000_000;

    private static Thread daemon(Runnable task) {
        Thread t = new Thread(task, "jamsucraft");
        t.setDaemon(true);
        return t;
    }

    @Override
    public long now() {
        return (System.nanoTime() - start) / 1_000_000;
    }

    @Override
    public long clock() {
        return System.currentTimeMillis();
    }

    @Override
    public void run(Runnable task) {
        one.execute(task);
    }

    @Override
    public void after(long ms, Runnable task) {
        one.schedule(task, ms, TimeUnit.MILLISECONDS);
    }

    @Override
    public void aside(Runnable task) {
        daemon(task).start();
    }

    @Override
    public void close() {
        one.shutdownNow();
    }
}
