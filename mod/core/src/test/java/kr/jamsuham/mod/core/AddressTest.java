package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AddressTest {
    /** 웹 서버의 Wire.addressKey 와 같은 답이어야 한다 */
    @ParameterizedTest
    @CsvSource({
        "play.example.kr, play.example.kr",
        "'  Play.Example.KR ', play.example.kr",
        "play.example.kr:25565, play.example.kr",
        "play.example.kr., play.example.kr",
        "play.example.kr.:25565, play.example.kr",
        "play.example.kr:25570, play.example.kr:25570",
        "1.2.3.4:25565, 1.2.3.4",
        "example.kr:25565., example.kr:25565",
    })
    void key(String address, String key) {
        assertEquals(key, Address.key(address));
        assertEquals(key, Jamsu.addressKey(address));
    }

    @ParameterizedTest
    @CsvSource({
        "play.example.kr, example.kr",
        "example.kr, example.kr",
        "a.b.c.example.com, example.com",
        "localhost, localhost",
        // 여럿이 나눠 쓰는 것은 세 마디
        "play.example.co.kr, example.co.kr",
        "example.co.kr, example.co.kr",
        "play.mine.kro.kr, mine.kro.kr",
        "co.kr, co.kr",
        "mine.aternos.me, mine.aternos.me",
        "eu.mine.aternos.me, mine.aternos.me",
        "0.tcp.ngrok.io, tcp.ngrok.io",
    })
    void baseDomain(String host, String base) {
        assertEquals(base, Address.base(host));
    }

    @Test
    void sameBaseDomainNeedsLookup() {
        assertTrue(Address.maybeSame("play.example.kr", "example.kr"));
        assertTrue(Address.maybeSame("play.example.co.kr", "mc.example.co.kr"));
        assertTrue(Address.maybeSame("play.example.kr", "node1.example.kr:25570"), "SRV 가 25570 을 가리킬 수 있다");
    }

    @Test
    void sharedSuffixIsNotSameOwner() {
        assertFalse(Address.maybeSame("one.co.kr", "two.co.kr"));
        assertFalse(Address.maybeSame("one.kro.kr", "two.kro.kr"));
        assertFalse(Address.maybeSame("one.aternos.me", "two.aternos.me"));
    }

    @Test
    void numericIpNeedsLookup() {
        assertTrue(Address.maybeSame("1.2.3.4:25570", "play.example.kr"));
        assertTrue(Address.maybeSame("play.example.kr", "1.2.3.4"));
        assertTrue(Address.maybeSame("[2001:db8::1]:25570", "play.example.kr"));
    }

    /** 글자만 보고 아닌 것을 안다 — 상관없는 서버에 들어갈 때 기다리는 화면이 깜박이지 않게 */
    @Test
    void differentWithoutLookup() {
        assertFalse(Address.maybeSame("play.example.kr", "play.other.kr"));
        assertFalse(Address.maybeSame("1.2.3.4", "5.6.7.8"));
        assertFalse(Address.maybeSame("1.2.3.4:25570", "1.2.3.4:25571"));
        assertFalse(Address.maybeSame("play.example.kr:25570", "play.example.kr:25571"), "25565 가 아닌 포트는 SRV 로 바뀌지 않는다");
        assertFalse(Address.maybeSame("1.2.3.4", "play.example.kr:25570"));
        assertFalse(Address.maybeSame("2001:db8::2557", "play.example.kr:2557"), "대괄호가 없으면 끝의 숫자도 주소다");
    }

    @Test
    void sameKeyIsSame() {
        assertTrue(Address.maybeSame("play.example.kr", "play.example.kr"));
        assertTrue(Address.maybeSame("1.2.3.4:25570", "1.2.3.4:25570"));
    }

    /** 같은 방어 서비스 뒤의 남의 서버: IP 가 같아도 찾아보지도 않는다 */
    @Test
    void sameIpOtherDomain() {
        assertFalse(Address.maybeSame("play.example.kr", "mc.stranger.com"));
    }

    @Test
    void sameEndpointNeedsIpAndPort() {
        assertTrue(Address.sameEndpoint(new InetSocketAddress("1.2.3.4", 25565), new InetSocketAddress("1.2.3.4", 25565)));
        assertFalse(Address.sameEndpoint(new InetSocketAddress("1.2.3.4", 25565), new InetSocketAddress("1.2.3.4", 25566)));
        assertFalse(Address.sameEndpoint(new InetSocketAddress("1.2.3.4", 25565), new InetSocketAddress("1.2.3.5", 25565)));
    }

    @Test
    void unresolvedIsNotSame() {
        InetSocketAddress found = new InetSocketAddress("1.2.3.4", 25565);
        InetSocketAddress lost = InetSocketAddress.createUnresolved("play.example.kr", 25565);
        assertFalse(Address.sameEndpoint(null, null));
        assertFalse(Address.sameEndpoint(found, null));
        assertFalse(Address.sameEndpoint(null, found));
        assertFalse(Address.sameEndpoint(found, lost));
        assertFalse(Address.sameEndpoint(lost, found));
        assertFalse(Address.sameEndpoint(lost, lost));
    }
}
