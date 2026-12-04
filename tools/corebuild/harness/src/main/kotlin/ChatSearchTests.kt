import kr.jamsuham.core.Lang
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.text.ChatSearch
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.text.ReadingAnchor
import kr.jamsuham.core.text.SearchHits

/**
 * 채팅 검색의 판단 (v2.7.0, 설계 docs/superpowers/specs/2026-12-04-chat-search-design.md) — 서버 없이.
 * 찾기 규칙, 하이라이트를 조각마다 칠할 자리, 개수 글자, 찾은 줄과 고른 줄(새 줄·빠진 줄·다시 채우기),
 * 위로 올려 읽는 동안 읽던 줄의 새 번호, 1만 줄을 찾는 시간.
 */
fun chatSearchTest(): Boolean {
    val ck = Checks("chatsearch")
    val S = ChatSearch
    // 같은 내용이면 equals 가 같은 줄 (LogLine 은 data class) — 줄은 늘 같은 객체(===)로 구분해야 한다
    fun line(s: String) = LogLine(0L, LogLine.Kind.CHAT, ChatText.of(s))
    fun hits() = SearchHits<LogLine> { it.text.plain }

    // --- 찾기 규칙
    ck.check("앞뒤 빈칸은 뺀다", S.normalize("  광산 ") == "광산")
    ck.check("빈칸뿐이면 검색하지 않음", S.normalize("   ") == null)
    ck.check("빈 글자는 검색하지 않음", S.normalize("") == null)
    ck.check("가운데 빈칸은 그대로", S.normalize("광산 입구") == "광산 입구")
    ck.check("대소문자를 가리지 않고 여러 번", S.find("AFK mode, afk", "afk") == listOf(0..2, 10..12))
    ck.check("한글", S.find("오늘 광산 가실 분? 광산!", "광산") == listOf(3..4, 12..13))
    ck.check("겹치지 않게 앞에서부터", S.find("ㅋㅋㅋㅋ", "ㅋㅋ") == listOf(0..1, 2..3))
    ck.check("검색어가 대문자여도", S.find("Diamond x1", "DIAMOND") == listOf(0..6))
    ck.check("없으면 빈 목록", S.find("hello", "bye").isEmpty())

    // --- 조각 안의 자리 (하이라이트를 글자 조각마다 칠할 때)
    ck.check("조각 안에 다 들어감", S.within(listOf(2..5), 0, 10) == listOf(2..5))
    ck.check("앞 조각에서 넘어온 끝", S.within(listOf(2..5), 4, 10) == listOf(0..1))
    ck.check("뒤 조각으로 넘어가는 앞", S.within(listOf(2..5), 0, 4) == listOf(2..3))
    ck.check("조각 밖이면 없음", S.within(listOf(2..5), 6, 3).isEmpty())
    ck.check("한 조각에 여러 자리", S.within(listOf(0..1, 4..5), 0, 6) == listOf(0..1, 4..5))

    // --- 개수 글자
    ck.check("검색어가 없으면 비움", S.label(null, -1, 0) == "")
    ck.check("0줄이면 없음", S.label("x", -1, 0) == "없음")
    Lang.english = true
    val en = S.label("x", -1, 0)
    Lang.english = false
    ck.check("영어로는 No results", en == "No results")
    ck.check("고른 줄이 없으면 –/n", S.label("x", -1, 3) == "–/3")
    ck.check("고른 줄은 오래된 것부터 1부터", S.label("x", 2, 12) == "3/12")

    // --- 찾은 줄과 고른 줄
    val a = line("광산 가요")
    val b = line("안녕")
    val c = line("광산 입구")
    val d = line("ㅎㅎ")
    val e = line("광산 끝")
    var h = hits()
    h.search("광산", listOf(a, b, c, d))
    ck.check("새로 찾으면 가장 최근 줄을 고른다", h.count == 2 && h.position == 1 && h.current === c && h.canOlder && !h.canNewer)
    ck.check("▲ 는 더 예전 줄", h.older() === a && h.position == 0 && !h.canOlder)
    ck.check("가장 예전에서 ▲ 는 그대로", h.older() == null && h.current === a)
    ck.check("▼ 는 더 최근 줄", h.newer() === c)
    ck.check("가장 최근에서 ▼ 는 그대로", h.newer() == null && h.current === c)

    h.search("   ", listOf(a, b, c, d))
    ck.check("빈칸뿐인 검색어는 비운 것과 같다", h.query == null && h.count == 0 && h.position == -1 && h.current == null)
    h.search("zzz", listOf(a, b, c, d))
    ck.check("없으면 0줄, ▲▼ 는 아무것도 안 함", h.count == 0 && h.older() == null && h.newer() == null)

    // 새 줄
    h = hits()
    h.search("광산", listOf(a, b, c, d))
    h.appended(e)
    ck.check("맞는 새 줄은 개수에 더하고 고른 줄은 그대로", h.count == 3 && h.current === c && h.position == 1)
    h.appended(line("아무 말"))
    ck.check("안 맞는 새 줄은 그대로", h.count == 3)
    h.clear()
    h.appended(line("광산 또"))
    ck.check("검색하지 않을 때 새 줄은 세지 않음", h.count == 0)

    // 앞에서 빠진 줄 (1만 줄이 찼을 때)
    h = hits()
    h.search("광산", listOf(a, b, c, d, e)) // 찾은 줄 a c e, 고른 줄 e
    h.older() // c
    h.dropped(listOf(a))
    ck.check("앞에서 빠진 찾은 줄은 빼고 고른 줄은 그대로", h.count == 2 && h.current === c && h.position == 0)
    h = hits()
    h.search("광산", listOf(a, b, c, d, e))
    h.older()
    h.older() // a
    h.dropped(listOf(a, b))
    ck.check("고른 줄이 빠지면 남은 것 중 가장 오래된 줄", h.current === c && h.position == 0 && h.count == 2)
    h = hits()
    h.search("광산", listOf(a))
    h.dropped(listOf(a))
    ck.check("찾은 줄이 모두 빠지면 고른 줄 없음", h.count == 0 && h.position == -1 && h.current == null)

    // 없다가 생김
    h = hits()
    h.search("광산", listOf(b))
    h.appended(a)
    ck.check("없다가 생기면 고른 줄 없이 –/1", h.count == 1 && h.position == -1 && S.label(h.query, h.position, h.count) == "–/1" && h.canOlder && h.canNewer)
    ck.check("고른 줄이 없을 때 ▲ 는 가장 최근 줄로", h.older() === a && h.position == 0)

    // 다시 채우기 (숨기기·차단·화면으로 돌아옴)
    h = hits()
    h.search("광산", listOf(a, b, c, d))
    h.older() // a
    h.refill(listOf(a, c, d))
    ck.check("다시 채워도 고른 줄이 남아 있으면 그대로", h.current === a && h.count == 2)
    h = hits()
    h.search("광산", listOf(a, b, c, d, e))
    h.older() // c (순번 1)
    h.refill(listOf(a, b, d, e))
    ck.check("고른 줄이 없어지면 같은 순번의 줄", h.count == 2 && h.position == 1 && h.current === e)
    h = hits()
    h.search("광산", listOf(c))
    h.refill(listOf(b))
    ck.check("다시 채워 찾은 줄이 없으면 고른 줄 없음", h.position == -1 && h.count == 0)
    h = hits()
    h.search("광산", listOf(b))
    h.appended(a) // 고른 줄 없음
    h.refill(listOf(b, a))
    ck.check("고른 줄이 없었으면 다시 채워도 없음", h.position == -1 && h.count == 1)

    // 같은 내용의 다른 줄
    val a1 = line("광산")
    val a2 = line("광산")
    h = hits()
    h.search("광산", listOf(a1, a2))
    ck.check("같은 내용의 다른 줄은 따로 센다", a1 == a2 && a1 !== a2 && h.count == 2)
    h.dropped(listOf(a1))
    ck.check("빠진 줄은 같은 객체로 찾는다", h.count == 1 && h.current === a2)

    // --- 읽던 자리
    val R = ReadingAnchor
    ck.check("앞에서 빠진 만큼 당김", R.afterDrop(5, 2) == 3)
    ck.check("보던 줄까지 빠지면 0", R.afterDrop(1, 3) == 0)
    ck.check("빠진 줄이 없으면 그대로", R.afterDrop(0, 0) == 0)
    val f = line("f")
    val g = line("g")
    val x = line("x")
    val y = line("y")
    ck.check("위의 줄을 숨기면 그만큼 당김", R.afterRefill(listOf(a, b, c, d, e), listOf(a, c, d, e), 2) == 1)
    ck.check("보던 줄을 숨기면 다음 줄", R.afterRefill(listOf(a, b, c, d, e), listOf(a, c, d, e), 1) == 1)
    ck.check("앞이 빠지고 끝에 붙어도", R.afterRefill(listOf(a, b, c, d, e), listOf(c, d, e, f, g), 3) == 1)
    ck.check("보던 줄이 앞에서 빠지면 남은 첫 줄", R.afterRefill(listOf(a, b, c, d, e), listOf(c, d, e, f, g), 0) == 0)
    ck.check("하나도 안 남으면 마지막 줄", R.afterRefill(listOf(a, b), listOf(x, y), 0) == 1)
    ck.check("새 목록이 비면 -1", R.afterRefill(listOf(a, b), emptyList(), 0) == -1)
    val c2 = line("광산 셋")
    ck.check("같은 내용이어도 같은 객체로", R.afterRefill(listOf(a1, a2, c2), listOf(a2, c2), 1) == 0)

    // --- 1만 줄을 찾는 시간 (줄마다 다른 30~60자 글, 10줄에 한 줄꼴로 "광산")
    val rnd = java.util.Random(7)
    val words = listOf("안녕하세요", "오늘", "같이", "가실", "분", "다이아", "팝니다", "ㅋㅋㅋ", "hello", "trade", "AFK", "보상", "지급", "완료", "저녁")
    val many = (0 until 10_000).map { i ->
        val sb = StringBuilder()
        val want = 30 + rnd.nextInt(31)
        while (sb.length < want) sb.append(words[rnd.nextInt(words.size)]).append(' ')
        if (i % 10 == 0) sb.append("광산 ")
        line(sb.append('#').append(i).toString())
    }
    val big = hits()
    big.search("광산", many)
    big.search("a", many) // 데우기
    var t0 = System.nanoTime()
    big.search("광산", many)
    val ms1 = (System.nanoTime() - t0) / 1_000_000.0
    val n1 = big.count
    t0 = System.nanoTime()
    big.search("a", many)
    val ms2 = (System.nanoTime() - t0) / 1_000_000.0
    println("  1만 줄 검색: 광산 %.1fms (%d줄), a %.1fms (%d줄)".format(ms1, n1, ms2, big.count))
    ck.check("1만 줄에서 광산 찾기가 100ms 안", ms1 < 100 && n1 == 1000)
    ck.check("1만 줄에서 흔한 글자 찾기가 100ms 안", ms2 < 100 && big.count > 5000)
    return ck.done()
}
