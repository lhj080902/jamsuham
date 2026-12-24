package kr.jamsuham.mod.core;

import java.util.List;

/**
 * 화면이 그릴 것 전부를 담은 한 순간의 모습. 바뀌지 않는 값이라 아무 스레드에서나 읽어도 된다.
 * 바뀔 때마다 새로 만들고 {@link GameHooks#changed()} 를 부른다.
 *
 * @param link            웹과의 연결
 * @param member          회원 이름 (연결 전이면 null)
 * @param staff           주인이거나 관리자
 * @param ops             이 컴퓨터에 운영이 허용돼 있고 지금도 주인·관리자다 ([운영] 탭을 보일지)
 * @param accounts        회원에 연결된 마인크래프트 계정
 * @param gameAccount     지금 게임 계정이 회원에 연결돼 있는지 (아니면 이어받기가 되지 않는다)
 * @param license         이용 기간
 * @param servers         서버 목록, 웹과 같은 순서
 * @param pendingDeposits 기다리는 입금 수 ({@link #ops} 일 때만 뜻이 있다)
 * @param current         지금 들어가 있는 서버의 주소 (목록에 있든 없든, 안 들어가 있으면 null)
 * @param restore         "이어받은 서버에서 나오면 잠수를 다시 켜기" 스위치
 */
public record State(
        Link link,
        String member,
        boolean staff,
        boolean ops,
        List<Account> accounts,
        boolean gameAccount,
        License license,
        List<Server> servers,
        int pendingDeposits,
        String current,
        boolean restore) {

    public enum Link {
        /** 연결 전 — 코드를 적어야 한다 */
        NONE,
        /** 처음 붙는 중이거나 끊겨서 다시 붙는 중 (목록은 마지막으로 받은 것) */
        CONNECTING,
        ONLINE,
        /** 웹에서 약관에 동의해야 한다 */
        TERMS
    }

    public record Account(String uuid, String name) {}

    /**
     * @param until     끝나는 때(ms), 없거나 무기한이면 0
     * @param reason    정지된 까닭 (적지 않았으면 null)
     * @param limit     동시에 잠수할 수 있는 수
     * @param suspended 정지됐다 (이용권이 없는 것과 다르다)
     */
    public record License(boolean active, long until, boolean forever, String reason, int limit, boolean suspended) {
        public static final License NONE = new License(false, 0, false, null, 0, false);
    }

    public enum Phase { OFF, CONNECTING, ONLINE, WAITING }

    /**
     * 서버 하나. 시각은 이 컴퓨터의 시계로 고친 값이다.
     *
     * @param accountName   잠수에 쓰는 계정 이름 (계정을 고르지 않았으면 null)
     * @param mine          잠수에 쓰는 계정이 지금 게임 계정이다
     * @param on            클라우드가 켜 두었거나 켜려는 것 (자리 대기 포함)
     * @param message       웹에 보이는 상태 글 (꺼진 까닭 등)
     * @param onlineSince   들어간 때 (0 = 없음)
     * @param nextAttemptAt 다시 접속할 때 (0 = 없음)
     * @param playingHere   지금 이 게임이 들어가 있다
     * @param elsewhere     앱이나 다른 컴퓨터의 게임이 들어가 있으면 그 이름, 아니면 null
     * @param elsewhereGame {@link #elsewhere} 가 다른 컴퓨터의 게임이다 (끊고 이어갈 수 있다)
     * @param busy          시작·끊기를 보내고 답을 기다리는 중 (단추를 잠근다)
     * @param problem       마지막으로 거절된 까닭: 화면이 글을 가진 것이면 그 이름({@code no_license} 등), 아니면 서버가 적은 글.
     *                      다음 동작이나 상태 소식이 오면 지워진다
     */
    public record Server(
            String id,
            String name,
            String address,
            String accountName,
            boolean mine,
            Phase phase,
            boolean on,
            String message,
            long onlineSince,
            long nextAttemptAt,
            boolean playingHere,
            String elsewhere,
            boolean elsewhereGame,
            boolean busy,
            String problem) {

        /** 목록에 보일 이름 (이름이 비었으면 주소) */
        public String title() {
            return name == null || name.isBlank() ? address : name;
        }

        /** 클라우드가 아니라 폰이 하고 있는 잠수인지 (켜진 것으로 오는 것은 같다) */
        public boolean onPhone() {
            return on && elsewhere != null && !elsewhereGame;
        }
    }

    /** 켜 둔 잠수 수 */
    public int running() {
        int n = 0;
        for (Server s : servers) if (s.on()) n++;
        return n;
    }

    /** 그 가운데 클라우드가 하는 것 (이용권의 동시 잠수 수에 드는 것) */
    public int inCloud() {
        int n = 0;
        for (Server s : servers) if (s.on() && !s.onPhone()) n++;
        return n;
    }

    public Server server(String id) {
        for (Server s : servers) if (s.id().equals(id)) return s;
        return null;
    }

    /** 지금 들어가 있는 목록의 서버 (없으면 null) */
    public Server playing() {
        for (Server s : servers) if (s.playingHere()) return s;
        return null;
    }
}
