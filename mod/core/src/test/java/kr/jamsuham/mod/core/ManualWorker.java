package kr.jamsuham.mod.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/** 손으로 돌리는 일꾼. 부른 자리에서 바로 하지 않고 쌓아 두므로, 게임 스레드가 기다리지 않고 바로 답을 받는지도 드러난다 */
final class ManualWorker implements Worker {
    /** 시험이 시작할 때의 컴퓨터 시계 */
    static final long START = 1_800_000_000_000L;

    private record Timed(long at, long order, Runnable task) {}

    private final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    private final PriorityQueue<Timed> timers = new PriorityQueue<>(Comparator.comparingLong(Timed::at).thenComparingLong(Timed::order));
    private long now = 5_000;
    private long order;
    /** 켜 두면 옆에서 하는 일(주소 찾기)이 끝나지 않고 [held] 에 쌓인다 */
    boolean hold;
    final List<Runnable> held = new ArrayList<>();
    boolean closed;

    @Override
    public long now() {
        return now;
    }

    @Override
    public long clock() {
        return START + now - 5_000;
    }

    @Override
    public void run(Runnable task) {
        if (!closed) queue.add(task);
    }

    @Override
    public void after(long ms, Runnable task) {
        if (!closed) timers.add(new Timed(now + ms, order++, task));
    }

    @Override
    public void aside(Runnable task) {
        if (hold) held.add(task);
        else queue.add(task);
    }

    @Override
    public void close() {
        closed = true;
        queue.clear();
        timers.clear();
    }

    /** 쌓인 일 하나를 한다. 없으면 false */
    boolean step() {
        Timed t = timers.peek();
        Runnable task = t != null && t.at <= now ? timers.poll().task : queue.poll();
        if (task != null) task.run();
        return task != null;
    }

    /** 다음 예약이 [until] 안에 있으면 그때로 시계를 돌리고 true, 없으면 [until] 로 돌리고 false */
    boolean skipTo(long until) {
        Timed t = timers.peek();
        boolean found = t != null && t.at <= until;
        now = Math.max(now, found ? t.at : until);
        return found;
    }
}
