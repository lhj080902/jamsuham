package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class ThreadsTest {
    /** 닫지 못하고 꺼져도 게임을 붙잡지 않고, 닫으면 끝난다 */
    @Test
    void doNotKeepTheGameAlive() throws Exception {
        Threads threads = new Threads();
        CompletableFuture<Thread> first = new CompletableFuture<>(), second = new CompletableFuture<>();
        // 새 스레드는 만든 스레드를 닮으므로, 게임 스레드처럼 데몬이 아닌 곳에서 맡긴다
        Thread game = new Thread(() -> {
            threads.run(() -> first.complete(Thread.currentThread()));
            threads.aside(() -> second.complete(Thread.currentThread()));
        });
        game.setDaemon(false);
        game.start();

        Thread worker = first.get(10, TimeUnit.SECONDS);
        Thread aside = second.get(10, TimeUnit.SECONDS);
        assertTrue(worker.isDaemon());
        assertTrue(aside.isDaemon());
        assertNotSame(worker, aside);

        threads.close();
        worker.join(10_000);
        assertFalse(worker.isAlive());
    }

    @Test
    void ignoresWorkAfterClosing() {
        Threads threads = new Threads();
        threads.close();
        threads.run(() -> { });
        threads.after(1, () -> { });
        threads.close();
    }
}
