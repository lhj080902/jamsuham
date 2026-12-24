package kr.jamsuham.mod;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** 게임이 우리 코드를 부르는 곳을 감싼다: 오류가 나도 게임은 그대로 가고, 같은 곳의 오류는 한 번만 기록한다 */
public final class Safe {
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private Safe() {}

    public static void run(String place, Runnable body) {
        get(place, () -> {
            body.run();
            return null;
        }, null);
    }

    /** @param otherwise 오류가 났을 때의 답 (바닐라대로 가게 하는 값) */
    public static <T> T get(String place, Supplier<T> body, T otherwise) {
        try {
            return body.get();
        } catch (Throwable error) {
            if (LOGGED.add(place)) {
                JamsucraftClient.LOG.error("[잠수크래프트] {}: 오류가 났습니다 (게임은 그대로 갑니다)", place, error);
            }
            return otherwise;
        }
    }
}
