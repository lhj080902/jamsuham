package kr.jamsuham.mod.core;

import java.net.URI;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 모드의 머리. 마인크래프트를 모른다: 게임이 켜질 때 하나 만들고 꺼질 때 {@link #close()} 한다.
 * 모든 메서드는 게임 스레드에서 부르고 ({@link #state()} 는 아무 데서나) 바로 돌아온다. 통신은 뒤의 스레드에서 하고 답은 {@link GameHooks#run} 으로 온다.
 * 안에서 난 오류는 기록만 하고 밖으로 던지지 않는다.
 */
public final class Jamsu implements AutoCloseable {
    /**
     * @param server      웹 서버 (늘 {@code https://jamsucraft.com}, 시험할 때만 다름)
     * @param file        토큰과 스위치를 두는 파일
     * @param gameVersion 마인크래프트 버전 (예: 26.4.1)
     * @param modVersion  모드 버전
     * @param os          Windows · macOS · Linux
     */
    public record Config(URI server, Path file, String gameVersion, String modVersion, String os) {
        /** 보통 때의 값. {@code -Djamsucraft.server=} (http 는 127.0.0.1 만) 와 {@code -Djamsucraft.file=} 로 바꿀 수 있다 (시험용) */
        public static Config standard(String gameVersion, String modVersion) {
            throw new UnsupportedOperationException("Task 2");
        }
    }

    /** @param account 지금 게임에 로그인한 계정 (게임 안에서 계정을 바꾸는 모드가 있어서 쓸 때마다 묻는다. 아무 스레드에서나 부른다) */
    public Jamsu(Config config, Supplier<UUID> account, GameHooks hooks) {
        throw new UnsupportedOperationException("Task 2");
    }

    public State state() {
        throw new UnsupportedOperationException("Task 2");
    }

    /** 브라우저로 열 주소 (예: https://jamsucraft.com) */
    public String webUrl() {
        throw new UnsupportedOperationException("Task 2");
    }

    // ------------------------------------------------------------ 연결

    /** 웹에 나온 코드로 연결한다. 빈칸·-·소문자는 알아서 고친다 */
    public void link(String code, Consumer<Reply<Void>> done) {
        throw new UnsupportedOperationException("Task 2");
    }

    /** 이 컴퓨터의 연결을 끊는다. 우리 서버에 닿지 못해도 토큰은 지운다 */
    public void unlink() {
        throw new UnsupportedOperationException("Task 2");
    }

    // ------------------------------------------------------------ 잠수

    /**
     * 잠수를 켠다. 거절되면 까닭을 {@link State.Server#problem} 에도 적는다.
     *
     * @param take  그 서버에서 게임을 하고 있으면 끊고 켠다 (이 게임이면 {@link GameHooks#leave} 가 불린다)
     * @param force 다른 클라이언트가 들어가 있을 수 있어도 켠다
     */
    public void start(String serverId, boolean take, boolean force, Consumer<Reply<Void>> done) {
        throw new UnsupportedOperationException("Task 2");
    }

    public void stop(String serverId, Consumer<Reply<Void>> done) {
        throw new UnsupportedOperationException("Task 2");
    }

    /** 지금 게임 계정으로 잠수할 서버를 목록에 넣는다 */
    public void add(String name, String address, Consumer<Reply<Void>> done) {
        throw new UnsupportedOperationException("Task 2");
    }

    /** "이어받은 서버에서 나오면 잠수를 다시 켜기" 스위치 (이 컴퓨터에만) */
    public void setRestore(boolean on) {
        throw new UnsupportedOperationException("Task 2");
    }

    // ------------------------------------------------------------ 들어가고 나오기

    /**
     * 서버에 들어가려고 한다. 아직 들어가지 못한 앞의 {@link Joining} 은 못 들어간 것으로 친다.
     *
     * @param address 서버 목록에 적는 모양 그대로
     * @param from    서버가 다른 주소로 옮기는 것이면 지금까지의 것, 아니면 null
     */
    public Joining join(String address, Joining from) {
        throw new UnsupportedOperationException("Task 2");
    }

    // ------------------------------------------------------------ 운영

    public Operator operator() {
        throw new UnsupportedOperationException("Task 2");
    }

    /** 게임이 꺼진다: 이어받은 서버에 있었으면 잠수를 다시 켜고(스위치대로) 3초 안에 끝낸다 */
    @Override
    public void close() {
        throw new UnsupportedOperationException("Task 2");
    }
}
