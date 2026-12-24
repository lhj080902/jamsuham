package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class LeaveReasonTest {
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        // 다른 곳에서 같은 계정
        "multiplayer.disconnect.duplicate_login, 다른 위치에서 로그인했습니다, DUPLICATE",
        "-, You logged in from another location, DUPLICATE",
        "-, 다른 곳에서 로그인하여 접속이 끊겼습니다, DUPLICATE",
        "-, 다른 위치에서 접속했습니다, DUPLICATE",
        "-, You are ALREADY CONNECTED to this proxy!, DUPLICATE",
        "-, 이미 접속 중인 계정입니다, DUPLICATE",
        "-, 이미 서버에 있는 플레이어입니다, DUPLICATE",
        // 직접 나감
        "multiplayer.status.quitting, 종료 중, BY_HAND",
        "disconnect.quitting, Quitting, BY_HAND",
        // 서버가 꺼짐
        "multiplayer.disconnect.server_shutdown, 서버가 닫혔습니다, CLOSED",
        "-, Server closed, CLOSED",
        "-, Server is restarting, CLOSED",
        "-, Auto RESTART in progress, CLOSED",
        "-, The server is shutting down, CLOSED",
        "-, 서버를 재시작합니다, CLOSED",
        "-, 재부팅 중입니다, CLOSED",
        "-, 서버 리붓, CLOSED",
        "-, 리부팅합니다, CLOSED",
        "-, 점검 중입니다, CLOSED",
        "-, 서버가 닫혔습니다, CLOSED",
        "-, 서버 종료, CLOSED",
        "-, 서버가 종료되었습니다, CLOSED",
        "-, 서버를 종료합니다, CLOSED",
        "-, 서버가 꺼졌습니다, CLOSED",
        "-, 서버를 닫습니다, CLOSED",
        "-, 서버 닫힘, CLOSED",
        "-, 서버를 다시 시작하는 중입니다, CLOSED",
        "-, 서버 리부트 중입니다, CLOSED",
        "-, The server is rebooting, CLOSED",
        "-, Server is under maintenance, CLOSED",
        "-, Server stopped, CLOSED",
        "-, Server is stopping, CLOSED",
        // 인터넷 끊김
        "disconnect.timeout, 시간 초과, LOST",
        "disconnect.endOfStream, End of stream, LOST",
        "disconnect.lost, 연결이 끊어졌습니다, LOST",
        "disconnect.genericReason, Internal Exception, LOST",
        "disconnect.overflow, Buffer overflow, LOST",
        "multiplayer.disconnect.generic, Disconnected, LOST",
        "multiplayer.disconnect.generic, 연결 끊김, LOST",
        "-, Timed out, LOST",
        "-, java.net.SocketException: Connection reset, LOST",
        "-, Connection lost, LOST",
        "-, java.io.IOException: 현재 연결은 원격 호스트에 의해 강제로 끊겼습니다, LOST",
        "-, io.netty.channel.unix.Errors$NativeIoException, LOST",
        "-, 서버와의 연결이 끊어졌습니다, LOST",
        "-, 접속 시간 초과, LOST",
        "-, [Proxy] Lost connection to server., LOST",
        "-, Your connection to lobby encountered a problem., LOST",
        "-, An internal server connection error occurred., LOST",
        "-, ReadTimeoutException : null, LOST",
        "-, -, LOST",
        "-, '', LOST",
        "-, '   ', LOST",
        // 나머지는 킥
        "-, 운영자가 추방했습니다, KICKED",
        "-, You have been banned, KICKED",
        "multiplayer.disconnect.kicked, Kicked by an operator, KICKED",
        "multiplayer.disconnect.idling, 너무 오래 가만히 있었습니다, KICKED",
        "multiplayer.disconnect.kicked, -, KICKED",
    })
    void classify(String key, String text, LeaveReason expected) {
        assertEquals(expected, LeaveReason.classify(key, text));
    }

    /** 앞의 것이 이긴다: 중복 접속 → 직접 → 서버 꺼짐 → 인터넷 끊김 */
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
        "disconnect.genericReason, You logged in from another location, DUPLICATE",
        "disconnect.genericReason, Server closed, CLOSED",
        "multiplayer.disconnect.duplicate_login, 서버 재시작, DUPLICATE",
        "multiplayer.disconnect.server_shutdown, Connection reset, CLOSED",
        "-, 서버 점검으로 연결이 끊어졌습니다, CLOSED",
        "-, 이미 접속 중입니다. 재시작 뒤 다시 시도하세요, DUPLICATE",
    })
    void order(String key, String text, LeaveReason expected) {
        assertEquals(expected, LeaveReason.classify(key, text));
    }
}
