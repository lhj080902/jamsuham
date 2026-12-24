package kr.jamsuham.mod.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** 이용 기간의 날짜. 웹처럼 늘 한국 날짜로 보고, 밤 12시 정각에 끝나는 것은 그 앞날이 마지막 날이다 */
public final class KoreanDay {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private KoreanDay() {}

    /** [until](ms) 에 끝나는 기간의 마지막으로 쓸 수 있는 날 */
    public static LocalDate last(long until) {
        return Instant.ofEpochMilli(until - 1).atZone(SEOUL).toLocalDate();
    }

    /** [day] 까지 쓸 수 있는 기간이 끝나는 때(ms) = 다음 날 0시 */
    public static long endOf(LocalDate day) {
        return day.plusDays(1).atStartOfDay(SEOUL).toInstant().toEpochMilli();
    }
}
