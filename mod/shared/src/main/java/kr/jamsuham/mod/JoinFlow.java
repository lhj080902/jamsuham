package kr.jamsuham.mod;

import com.google.common.net.HostAndPort;
import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.Jamsu;
import kr.jamsuham.mod.core.Joining;
import kr.jamsuham.mod.core.LeaveReason;
import kr.jamsuham.mod.gui.WaitScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * 서버에 들어가고 나오는 것을 지켜보고 core 에 알린다. 들어가기는 ConnectScreen 앞에서 붙잡고,
 * 들어갔는지·못 들어갔는지·나왔는지는 틱마다 게임의 모습으로 안다. 게임 스레드에서만 쓴다.
 */
final class JoinFlow {
    /** 바닐라가 직접 나갈 때 쓰는 까닭 */
    private static final String QUITTING = "multiplayer.status.quitting";
    /** 끊긴 까닭은 연결이 닫힌 조금 뒤에 다른 스레드가 적는다. 이만큼 기다려 본다 */
    private static final int REASON_TICKS = 2;

    /** 들어가려는 중인 것 하나 */
    private static final class Attempt {
        final Joining joining;
        final Screen parent;
        final Runnable again;
        /** 이미 다른 서버에 들어가 있던 연결 (게임 중에 서버 목록을 여는 모드). 새로 들어간 것으로 세지 않는다 */
        final Connection before;
        /** 떠 있는 기다리는 화면. 바닐라의 접속이 시작됐으면 null */
        WaitScreen waiting;

        Attempt(Joining joining, Screen parent, Runnable again, Connection before) {
            this.joining = joining;
            this.parent = parent;
            this.again = again;
            this.before = before;
        }
    }

    private final Jamsu jamsu;
    private Attempt attempt;
    /** 들어가 있는 서버와 그 연결 */
    private Joining inside;
    private Connection connection;
    private int reasonTicks;
    /** 기다린 뒤 우리가 다시 부르는 중 */
    private boolean passing;

    JoinFlow(Jamsu jamsu) {
        this.jamsu = jamsu;
    }

    /** 이용자가 서버 목록에 적은 주소 그대로. 서버가 옮길 때는 [data] 가 옛 서버의 것이라, 같은 곳을 가리킬 때만 쓴다 */
    static String typed(ServerAddress address, ServerData data) {
        if (data != null && data.ip != null && ServerAddress.parseString(data.ip).equals(address)) return data.ip;
        return HostAndPort.fromParts(address.getHost(), address.getPort()).toString();
    }

    /** @return 바닐라가 그대로 접속해도 되면 true */
    boolean connecting(Screen parent, String address, boolean transfer, Runnable again) {
        // 접속하는 화면이 이미 떠 있으면 바닐라가 아무 일도 하지 않는다
        if (passing || Game.screen() instanceof ConnectScreen) return true;

        Joining from = null;
        if (transfer) {
            from = inside != null ? inside : attempt != null ? attempt.joining : null;
            inside = null;
        } else if (inside != null && !connection.isConnected()) {
            // 나오자마자 다른 서버로 들어간다 (게임 중에 서버를 바꾸는 모드). 나온 것을 먼저 알린다
            out(reasonOf(Game.leaveReason(connection)));
        }
        Joining joining = jamsu.join(address, from);
        attempt = new Attempt(joining, parent, again, playing());
        if (joining.step() == Joining.Step.GO) return true;

        WaitScreen waiting = new WaitScreen(parent, joining);
        Game.setScreen(waiting);
        // 띄우다 오류가 나면 바닐라가 그대로 접속한다 (Safe). 그때 기다리는 중으로 남지 않게 띄운 뒤에 적는다
        attempt.waiting = waiting;
        return false;
    }

    void tick() {
        watchInside();
        if (attempt != null) watchAttempt(attempt);
    }

    /**
     * 나왔는지는 연결로 본다. 플레이어나 월드가 없어진 것으로는 알 수 없다 (서버가 설정 단계로 잠깐 되돌리기도 한다).
     */
    private void watchInside() {
        if (inside == null) return;
        LeaveReason reason;
        if (!connection.isConnected()) {
            Component text = Game.leaveReason(connection);
            if (text == null && reasonTicks++ < REASON_TICKS) return;
            reason = reasonOf(text);
        } else if (playing() != null && playing() != connection) {
            reason = LeaveReason.BY_HAND;
        } else {
            return;
        }
        out(reason);
    }

    private void out(LeaveReason reason) {
        Joining left = inside;
        inside = null;
        left.left(reason);
    }

    private void watchAttempt(Attempt now) {
        if (now.waiting != null) {
            if (Game.screen() != now.waiting) {
                // [취소]·Esc 를 눌렀거나 다른 화면이 덮었다
                attempt = null;
                now.joining.cancel();
            } else if (now.joining.step() == Joining.Step.GO) {
                now.waiting = null;
                passing = true;
                try {
                    now.again.run();
                } finally {
                    passing = false;
                }
            }
            return;
        }

        Connection entered = playing();
        if (entered != null && entered != now.before) {
            attempt = null;
            inside = now.joining;
            connection = entered;
            reasonTicks = 0;
            inside.entered();
            return;
        }
        // 접속하는 화면·설정 단계·리소스팩을 묻는 창은 아직 가는 중이다. 분명히 돌아온 것만 못 들어간 것으로 본다
        Screen screen = Game.screen();
        if (screen instanceof DisconnectedScreen || screen instanceof JoinMultiplayerScreen || screen instanceof TitleScreen
                || screen != null && screen == now.parent) {
            attempt = null;
            now.joining.failed();
        }
    }

    /** 플레이 중인 멀티플레이 서버의 연결. 없으면 null */
    private static Connection playing() {
        Minecraft minecraft = Minecraft.getInstance();
        ClientPacketListener listener = minecraft.getConnection();
        return listener == null || minecraft.player == null || minecraft.isLocalServer() ? null : listener.getConnection();
    }

    private static LeaveReason reasonOf(Component reason) {
        // 상대가 말없이 끊으면 까닭이 적히지 않는다. 바닐라도 이 글을 보인다
        Component shown = reason != null ? reason : Component.translatable("multiplayer.disconnect.generic");
        String key = shown.getContents() instanceof TranslatableContents translated ? translated.getKey() : null;
        if (QUITTING.equals(key)) return LeaveReason.BY_HAND;
        return LeaveReason.classify(key, ChatFormatting.stripFormatting(shown.getString()));
    }

    /** 바닐라의 [연결 끊기] 처럼 서버 목록으로 나간다 */
    void leave() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null && !minecraft.isLocalServer()) {
            Game.leaveServer();
        } else if (inside != null) {
            // 서버가 설정 단계로 되돌린 사이라 월드가 없다. 연결만 끊으면 바닐라가 끊긴 화면을 띄운다
            connection.disconnect(Component.translatable(QUITTING));
        }
    }

    /** 게임이 꺼진다: 서버에 잠수가 다시 들어갈 자리를 먼저 비운다 */
    void stop() {
        if (attempt != null) attempt.joining.cancel();
        if (inside != null) {
            connection.disconnect(Component.translatable(QUITTING));
            inside.left(LeaveReason.BY_HAND);
        }
    }
}
