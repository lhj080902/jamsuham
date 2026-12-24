package kr.jamsuham.mod.core;

import java.net.InetSocketAddress;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 서버 주소 비교 (설계 4.1). 글자만 보고 아는 것까지만 하고, 실제 IP 는 부르는 쪽이 찾아 {@link #sameEndpoint} 에 넣는다.
 * IP 만 보면 같은 방어 서비스 뒤의 남의 서버를 같은 서버로 알기 때문에 뿌리 도메인도 같아야 한다.
 */
final class Address {
    /** 여럿이 나눠 쓰는 도메인. 이것은 바로 앞 마디까지가 한 주인의 것이다. 새로 보이면 여기에만 더한다 */
    private static final Set<String> SHARED = Set.of(
            "co.kr", "or.kr", "ne.kr", "re.kr", "pe.kr", "go.kr", "ac.kr", "kro.kr", "p-e.kr", "o-r.kr", "n-e.kr", "r-e.kr",
            "co.uk", "com.au", "co.jp", "com.br", "com.tr",
            // 이용자마다 앞 이름을 하나씩 주는 서버 호스팅·터널
            "aternos.me", "mcsv.kr", "ddns.net", "duckdns.org", "playit.gg", "joinmc.link", "minehut.gg", "mcpro.io", "apexmc.co",
            "serveminecraft.net", "falixsrv.me", "feathermc.gg", "mc.gg", "ngrok.io");

    private static final String DEFAULT_PORT = ":25565";
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");

    private Address() {}

    /** 26.4 부터 서버 목록에 "이름@주소?값" 으로도 적는다. 이름과 값은 서버가 읽는 것이라 들어가는 곳만 남긴다 (게임의 ServerAddress.parseString 과 같은 차례) */
    static String place(String typed) {
        int query = typed.lastIndexOf('?');
        String a = query < 0 ? typed : typed.substring(0, query);
        return a.substring(a.indexOf('@') + 1);
    }

    /** 비교용 주소. 웹 서버의 {@code Wire.addressKey} 와 같은 규칙이다 — 바꾸면 함께 바꾼다 */
    static String key(String address) {
        String a = address.strip().toLowerCase(Locale.ROOT);
        if (a.endsWith(DEFAULT_PORT)) a = a.substring(0, a.length() - DEFAULT_PORT.length());
        return a.endsWith(".") ? a.substring(0, a.length() - 1) : a;
    }

    /** 뿌리 도메인: 끝 두 마디, 여럿이 나눠 쓰는 것은 세 마디 */
    static String base(String host) {
        int at = lastLabels(host, 2);
        if (at > 0 && SHARED.contains(host.substring(at))) at = lastLabels(host, 3);
        return host.substring(at);
    }

    /** 끝에서 [n]마디가 시작하는 자리 */
    private static int lastLabels(String host, int n) {
        int at = host.length();
        while (n-- > 0) {
            at = host.lastIndexOf('.', at - 1);
            if (at < 0) return 0;
        }
        return at + 1;
    }

    /** 같은 서버일 수 있는지 글자만 보고 답한다 ({@link #key} 끼리). true 이고 글자가 다르면 실제 IP 까지 봐야 안다 */
    static boolean maybeSame(String a, String b) {
        if (a.equals(b)) return true;
        Place x = Place.of(a), y = Place.of(b);
        if (x.numeric && y.numeric) return false;
        if (x.fixedPort() && y.fixedPort() && x.port != y.port) return false;
        return x.numeric || y.numeric || base(x.host).equals(base(y.host));
    }

    static boolean sameEndpoint(InetSocketAddress a, InetSocketAddress b) {
        return a != null && !a.isUnresolved() && a.equals(b);
    }

    private record Place(String host, int port, boolean numeric) {
        static Place of(String key) {
            int bracket = key.lastIndexOf(']');
            int colon = key.lastIndexOf(':');
            // 대괄호 없이 : 이 여럿이면 포트가 없는 IPv6 이다 (게임도 그렇게 읽는다)
            boolean port = colon > bracket && (bracket >= 0 || key.indexOf(':') == colon);
            String host = port ? key.substring(0, colon) : key;
            return new Place(host, port ? number(key.substring(colon + 1)) : 25565, host.indexOf(':') >= 0 || IPV4.matcher(host).matches());
        }

        private static int number(String s) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException e) {
                return 25565;
            }
        }

        /** 게임은 이름이고 포트가 25565 일 때만 SRV 를 찾는다. 그 밖에는 적힌 포트 그대로다 */
        boolean fixedPort() {
            return numeric || port != 25565;
        }
    }
}
