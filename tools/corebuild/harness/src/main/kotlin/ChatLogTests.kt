import kr.jamsuham.cloud.ChatLogs
import kr.jamsuham.core.LogLine
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.TimeZone

// 채팅 기록 저장소 시험 (`harness chatlog`, 서버 없이). 계획: docs/superpowers/plans/2026-12-08-web-phase3-chat.md Task 1

private fun kst(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0, s: Int = 0): Long =
    ZonedDateTime.of(y, mo, d, h, mi, s, 0, ChatLogs.SEOUL).toInstant().toEpochMilli()

fun chatLogTest(): Boolean {
    val c = Checks("chatlog")
    val root = File(TMP, "chatlog-${System.nanoTime()}").also { it.deleteRecursively(); it.mkdirs() }
    val oldZone = TimeZone.getDefault()
    TimeZone.setDefault(TimeZone.getTimeZone("UTC")) // 노트북 시간대가 한국이 아니어도 날짜는 한국 기준이어야 한다
    try {
        val dir1 = File(root, "basic")
        val logs = ChatLogs(dir1)
        val day1 = File(dir1, "m1/s1/2026-12-08.txt")

        logs.append("m1", "s1", kst(2026, 12, 8, 14, 32, 5), LogLine.Kind.CHAT, "<Steve> 안녕")
        logs.flush()
        c.check("한 줄 형식", day1.readText() == "[14:32:05] <Steve> 안녕\n")

        logs.append("m1", "s1", kst(2026, 12, 8, 14, 32, 6), LogLine.Kind.SYSTEM, "나: hi")
        logs.append("m1", "s1", kst(2026, 12, 8, 14, 32, 7), LogLine.Kind.ERROR, "끊김")
        logs.flush()
        val lines = day1.readLines()
        c.check("안내는 * , 오류는 !", lines.getOrNull(1) == "[14:32:06] * 나: hi" && lines.getOrNull(2) == "[14:32:07] ! 끊김")

        logs.append("m1", "s1", kst(2026, 12, 8, 14, 32, 8), LogLine.Kind.CHAT, "a\nb\rc")
        logs.flush()
        c.check("줄바꿈은 빈칸", day1.readLines().lastOrNull() == "[14:32:08] a b c")

        logs.append("m1", "s1", ZonedDateTime.parse("2026-12-08T15:00:00Z").toInstant().toEpochMilli(), LogLine.Kind.CHAT, "자정")
        logs.flush()
        c.check("날짜는 한국 시간", File(dir1, "m1/s1/2026-12-09.txt").readText() == "[00:00:00] 자정\n")

        c.check("기본 상한 값", ChatLogs.DAY_CAP == 10_485_760L && ChatLogs.MEMBER_CAP == 314_572_800L && ChatLogs.KEEP_DAYS == 30)

        // ---- 하루 상한
        val dir2 = File(root, "daycap")
        val small = ChatLogs(dir2, dayCap = 200)
        val line60 = "x".repeat(47) // "[12:00:00] " 11자 + 47 + 줄바꿈 = 59바이트
        repeat(5) { small.append("m1", "s1", kst(2026, 12, 8), LogLine.Kind.CHAT, line60) }
        small.flush()
        val capped = File(dir2, "m1/s1/2026-12-08.txt")
        val cappedLines = capped.readLines()
        c.check("하루 상한: 마지막 줄은 멈춤 안내", cappedLines.lastOrNull() == "[12:00:00] ! " + ChatLogs.STOP_NOTE && cappedLines.count { it.endsWith(line60) } == 3)
        val sizeAfter = capped.length()
        small.append("m1", "s1", kst(2026, 12, 8, 13), LogLine.Kind.CHAT, "더")
        small.flush()
        c.check("하루 상한: 그 뒤 같은 날 줄은 늘지 않음", capped.length() == sizeAfter)
        small.append("m1", "s1", kst(2026, 12, 9), LogLine.Kind.CHAT, "다음 날")
        small.flush()
        c.check("하루 상한: 다음 날 파일은 새로", File(dir2, "m1/s1/2026-12-09.txt").readText() == "[12:00:00] 다음 날\n")

        // ---- 30일
        val dir3 = File(root, "keep")
        val keep = ChatLogs(dir3)
        val today = LocalDate.of(2026, 12, 8)
        for (back in listOf(0L, 1L, 29L, 30L, 45L)) {
            val d = today.minusDays(back)
            keep.append("m1", "s1", kst(d.year, d.monthValue, d.dayOfMonth), LogLine.Kind.CHAT, "줄")
        }
        keep.flush()
        keep.sweep(kst(2026, 12, 8, 0, 0, 30))
        val left = File(dir3, "m1/s1").list()?.sorted() ?: emptyList()
        c.check("30일: 오늘·어제·29일 전은 남고 30일 전부터 지움", left == listOf("2026-11-09.txt", "2026-12-07.txt", "2026-12-08.txt"))

        // ---- 회원 상한
        val dir4 = File(root, "membercap")
        val mcap = ChatLogs(dir4, memberCap = 300)
        val body = "y".repeat(88) // 11 + 88 + 1 = 100바이트
        mcap.append("m1", "a", kst(2026, 12, 5), LogLine.Kind.CHAT, body)
        mcap.append("m1", "b", kst(2026, 12, 6), LogLine.Kind.CHAT, body)
        mcap.append("m1", "a", kst(2026, 12, 7), LogLine.Kind.CHAT, body)
        mcap.append("m1", "b", kst(2026, 12, 8), LogLine.Kind.CHAT, body)
        mcap.append("m2", "a", kst(2026, 12, 1), LogLine.Kind.CHAT, body)
        mcap.append("m2", "a", kst(2026, 12, 2), LogLine.Kind.CHAT, body)
        mcap.append("m2", "a", kst(2026, 12, 3), LogLine.Kind.CHAT, body)
        mcap.flush()
        mcap.sweep(kst(2026, 12, 8))
        val m1Left = listOf("a", "b").flatMap { s -> File(dir4, "m1/$s").list()?.map { "$s/$it" } ?: emptyList() }.sorted()
        c.check("회원 상한: 가장 오래된 날짜 파일부터", m1Left == listOf("a/2026-12-07.txt", "b/2026-12-06.txt", "b/2026-12-08.txt"))
        c.check("회원 상한: 다른 회원은 그대로", (File(dir4, "m2/a").list()?.size ?: 0) == 3)

        // ---- 날짜 목록·읽기
        val days = logs.days("m1", "s1")
        c.check("날짜 목록은 최근부터, 바이트 수", days.map { it.date } == listOf("2026-12-09", "2026-12-08") && days[1].bytes == day1.length())
        logs.append("m1", "s1", kst(2026, 12, 9, 1), LogLine.Kind.CHAT, "밀린 줄")
        c.check("읽기는 밀린 줄까지", logs.read("m1", "s1", "2026-12-09")?.contains("밀린 줄") == true)
        c.check("없는 날짜·잘못된 날짜는 null",
            logs.read("m1", "s1", "2026-12-01") == null && logs.read("m1", "s1", "../x") == null && logs.read("m1", "s1", "2026-1-1") == null &&
                logs.read("m1", "../s1", "2026-12-08") == null)

        val dir5 = File(root, "evil")
        val evil = ChatLogs(dir5)
        evil.append("m1", "../evil", kst(2026, 12, 8), LogLine.Kind.CHAT, "x")
        evil.append("../m", "s1", kst(2026, 12, 8), LogLine.Kind.CHAT, "x")
        evil.flush()
        c.check("잘못된 id 는 무시", !File(root, "evil.txt").exists() && (dir5.walkTopDown().count { it.isFile } == 0) && !File(root, "m").exists())

        // ---- 지우기
        val dir6 = File(root, "delete")
        val del = ChatLogs(dir6)
        del.append("m1", "s1", kst(2026, 12, 8), LogLine.Kind.CHAT, "먼저")
        del.append("m1", "s2", kst(2026, 12, 8), LogLine.Kind.CHAT, "다른 서버")
        del.flush()
        del.append("m1", "s1", kst(2026, 12, 8, 13), LogLine.Kind.CHAT, "밀린 줄")
        del.deleteServer("m1", "s1")
        del.flush()
        c.check("서버 지우기: 밀린 줄이 다시 만들지 않음", !File(dir6, "m1/s1").exists() && File(dir6, "m1/s2/2026-12-08.txt").exists())
        del.append("m2", "s1", kst(2026, 12, 8), LogLine.Kind.CHAT, "남의 것")
        del.flush()
        del.append("m1", "s2", kst(2026, 12, 8, 14), LogLine.Kind.CHAT, "밀린 줄")
        del.deleteMember("m1")
        del.flush()
        c.check("회원 지우기", !File(dir6, "m1").exists() && File(dir6, "m2/s1/2026-12-08.txt").exists())

        // 적는 스레드가 돌지 않아도(start 전·멈춤) 밀린 줄이 메모리를 다 쓰지 않게: 글자 수가 많아지면 그 자리에서 적는다
        val dir8 = File(root, "pending")
        val big = ChatLogs(dir8)
        val huge = "z".repeat(60_000)
        repeat(80) { i -> big.append("m1", "s1", kst(2026, 12, 8, 12, 0, i % 60), LogLine.Kind.CHAT, "$i $huge") }
        val bigFile = File(dir8, "m1/s1/2026-12-08.txt")
        val writtenEarly = bigFile.isFile && bigFile.length() > 0
        big.flush()
        c.check("밀린 글자가 많으면 flush 전에도 적고, 줄은 잃지 않음", writtenEarly && bigFile.readLines().size == 80)

        val dir7 = File(root, "empty")
        val empty = ChatLogs(dir7)
        empty.append("m1", "s1", kst(2026, 10, 1), LogLine.Kind.CHAT, "오래됨")
        empty.flush()
        empty.sweep(kst(2026, 12, 8))
        c.check("빈 폴더 정리", !File(dir7, "m1").exists())
    } finally {
        TimeZone.setDefault(oldZone)
        root.deleteRecursively()
    }
    return c.done()
}
