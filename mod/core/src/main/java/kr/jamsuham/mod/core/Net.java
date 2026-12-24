package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.util.function.Consumer;

/** 우리 서버와 주고받기. 답은 아무 스레드에서나 온다. 시험에서는 가짜로 바꾼다 */
interface Net {
    /** 답 하나. 닿지 못했으면 [status] 0, JSON 객체가 아니면 [body] null */
    record Answer(int status, JsonObject body) {}

    interface Listener {
        void event(String name, String data);

        /** 끝났다 (한 번만). 거절당한 것이면 그 답, 끊긴 것이면 status 0 */
        void closed(Answer why);
    }

    /** @param token 없으면 null, [body] 도 없으면 null */
    void send(String method, String path, String token, JsonObject body, long timeoutMs, Consumer<Answer> done);

    /** 실시간 소식을 연다. 돌려준 것을 부르면 닫히고, 그 뒤로는 [listener] 를 부르지 않는다 */
    Runnable events(String path, String token, Listener listener);

    void close();
}
