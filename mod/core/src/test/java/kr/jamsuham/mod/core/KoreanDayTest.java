package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class KoreanDayTest {
    @Test
    void midnightBelongsToTheDayBefore() {
        long newYear = Instant.parse("2026-12-31T15:00:00Z").toEpochMilli(); // 한국 2027년 1월 1일 0시
        assertEquals(LocalDate.of(2026, 12, 31), KoreanDay.last(newYear));
        assertEquals(LocalDate.of(2027, 1, 1), KoreanDay.last(newYear + 1));
        assertEquals(newYear, KoreanDay.endOf(LocalDate.of(2026, 12, 31)));
    }
}
