package kr.jamsuham.mod;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.GameHooks;
import kr.jamsuham.mod.core.Notice;
import kr.jamsuham.mod.gui.JamsuScreen;
import kr.jamsuham.mod.gui.MainScreen;
import kr.jamsuham.mod.gui.OpenButton;
import kr.jamsuham.mod.gui.Texts;
import net.minecraft.client.multiplayer.resolver.ResolvedServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.multiplayer.resolver.ServerNameResolver;

import java.net.InetSocketAddress;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** core 가 게임에 시키는 일 */
final class GameSide implements GameHooks {
    /** 통신 스레드가 넘긴 일. 게임의 일 목록(Minecraft.execute)은 서버에서 나올 때 통째로 버려지므로 따로 둔다 */
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private boolean changed;

    @Override
    public void run(Runnable task) {
        tasks.add(task);
    }

    void tick() {
        // 하는 동안 새로 들어온 일은 다음 틱에 한다
        for (int left = tasks.size(); left > 0; left--) Safe.run("넘겨받은 일", tasks.poll());
        if (changed) {
            changed = false;
            Safe.run("다시 그리기", () -> {
                OpenButton.update();
                if (Game.screen() instanceof JamsuScreen screen) screen.changed();
            });
        }
    }

    /** 한 틱에 여러 번 와도 화면은 한 번만 다시 만든다 */
    @Override
    public void changed() {
        changed = true;
    }

    @Override
    public void leave(String serverName, boolean startedHere) {
        JamsucraftClient.leave();
        if (startedHere) MainScreen.open(Game.screen());
    }

    @Override
    public void notice(Notice notice, String... values) {
        Texts.toast(Texts.notice(notice, values));
    }

    @Override
    public InetSocketAddress resolve(String address) {
        return Safe.get("주소 찾기", () -> ServerNameResolver.DEFAULT.resolveAddress(ServerAddress.parseString(address))
                .map(ResolvedServerAddress::asInetSocketAddress).orElse(null), null);
    }

    @Override
    public void log(String message, Throwable error) {
        JamsucraftClient.LOG.warn("[잠수크래프트] {}", message, error);
    }
}
