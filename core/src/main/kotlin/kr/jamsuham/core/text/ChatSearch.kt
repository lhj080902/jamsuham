package kr.jamsuham.core.text

import kr.jamsuham.core.tr

/**
 * 채팅 검색의 규칙 (v2.7.0, 설계 docs/superpowers/specs/2026-12-04-chat-search-design.md).
 * 화면에 남은 줄(`LogLine.text.plain`, 줄 앞의 시간은 빼고)에서 검색어가 들어 있는 줄을 찾는다.
 */
object ChatSearch {
    /** 검색어를 찾을 형태로: 앞뒤 빈칸은 뺀다(폰 키보드가 낱말 뒤에 빈칸을 붙인다), 가운데 빈칸은 그대로. 남는 것이 없으면 null = 검색하지 않음 */
    fun normalize(input: String): String? = input.trim().ifEmpty { null }

    /** [text] 안에서 [query](정리된 것)가 나오는 자리들 — 대소문자를 가리지 않고, 겹치지 않게 앞에서부터 */
    fun find(text: String, query: String): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        var from = 0
        var out: ArrayList<IntRange>? = null
        while (true) {
            val at = text.indexOf(query, from, ignoreCase = true)
            if (at < 0) break
            (out ?: ArrayList<IntRange>().also { out = it }).add(at until at + query.length)
            from = at + query.length
        }
        return out ?: emptyList()
    }

    /**
     * 줄 글자 좌표의 자리들([occurrences]) 가운데 한 조각 `[pieceStart, pieceStart + pieceLength)` 와 겹치는 부분을
     * 그 조각 안의 좌표(0부터)로 잘라 돌려준다 — 하이라이트를 글자 조각마다 칠할 때 쓴다 (자리가 조각 경계를 넘을 수 있음).
     */
    fun within(occurrences: List<IntRange>, pieceStart: Int, pieceLength: Int): List<IntRange> {
        val end = pieceStart + pieceLength
        var out: ArrayList<IntRange>? = null
        for (r in occurrences) {
            val s = maxOf(r.first, pieceStart)
            val e = minOf(r.last + 1, end)
            if (s < e) (out ?: ArrayList<IntRange>().also { out = it }).add((s - pieceStart) until (e - pieceStart))
        }
        return out ?: emptyList()
    }

    /** 검색 줄의 개수 글자: 검색어 없음 = 비움, 0줄 = 없음, 고른 줄 없음 = "–/n", 그 밖 = "k/n" (k 는 오래된 것부터 1부터) */
    fun label(query: String?, position: Int, count: Int): String = when {
        query == null -> ""
        count == 0 -> tr("없음", "No results")
        position < 0 -> "–/$count"
        else -> "${position + 1}/$count"
    }
}

/**
 * 바뀌는 채팅 목록(오래된 것 → 새것) 안에서 검색어에 맞는 줄들(찾은 줄)과 지금 보고 있는 줄(고른 줄).
 * 목록은 들고 있지 않고, 목록이 바뀔 때마다 알려 받는다 (끝에 붙음 / 앞에서 빠짐 / 통째로 다시 채움).
 * 줄은 같은 객체(===)로만 구분한다 — `LogLine` 은 data class 라 내용이 같은 줄이 여럿일 수 있다.
 */
class SearchHits<T : Any>(private val textOf: (T) -> String) {
    private val hits = ArrayList<T>()

    /** 정리된 검색어. 검색하지 않으면 null */
    var query: String? = null
        private set

    /** 고른 줄의 순번 (0 = 가장 오래된 찾은 줄). 고른 줄이 없으면 -1 */
    var position: Int = -1
        private set

    /** 찾은 줄 수 */
    val count: Int get() = hits.size

    val current: T? get() = hits.getOrNull(position)

    /** ▲ (더 예전) 를 누를 수 있는지 — 고른 줄이 없으면 누르면 가장 최근 줄로 */
    val canOlder: Boolean get() = hits.isNotEmpty() && (position == -1 || position > 0)

    /** ▼ (더 최근) 를 누를 수 있는지 */
    val canNewer: Boolean get() = hits.isNotEmpty() && (position == -1 || position < hits.size - 1)

    /** 새 검색어(입력 그대로)로 [items] 전체를 찾고 가장 최근 찾은 줄을 고른다. 검색어가 빈칸뿐이면 [clear] 와 같다 */
    fun search(input: String, items: List<T>) {
        query = ChatSearch.normalize(input)
        collect(items)
        position = hits.size - 1
    }

    fun clear() {
        query = null
        hits.clear()
        position = -1
    }

    /** 목록 끝에 붙은 줄 — 맞으면 찾은 줄에 더한다. 고른 줄과 화면은 그대로 */
    fun appended(item: T) {
        if (matches(item)) hits.add(item)
    }

    /** 목록 앞에서 빠진 줄들 (오래된 것부터). 고른 줄이 빠지면 남은 것 중 가장 오래된 줄, 남은 것이 없으면 고른 줄 없음 */
    fun dropped(items: List<T>) {
        for (item in items) {
            if (hits.isEmpty() || hits[0] !== item) continue
            hits.removeAt(0)
            position = when {
                position > 0 -> position - 1
                position == 0 -> if (hits.isEmpty()) -1 else 0
                else -> -1
            }
        }
    }

    /** 목록을 통째로 다시 채웠을 때: 같은 검색어로 다시 찾는다. 고른 줄이 남아 있으면 그 줄, 없어졌으면 같은 순번(넘치면 마지막) */
    fun refill(items: List<T>) {
        if (query == null) return
        val old = current
        val oldPosition = position
        collect(items)
        position = when {
            old == null -> -1
            hits.isEmpty() -> -1
            else -> hits.indexOfFirst { it === old }.takeIf { it >= 0 } ?: minOf(oldPosition, hits.size - 1)
        }
    }

    /** ▲: 더 예전 찾은 줄을 골라 돌려준다. 고른 줄이 없으면 가장 최근 줄. 못 옮기면 null (그대로) */
    fun older(): T? {
        if (hits.isEmpty()) return null
        position = when {
            position == -1 -> hits.size - 1
            position > 0 -> position - 1
            else -> return null
        }
        return current
    }

    /** ▼: 더 최근 찾은 줄을 골라 돌려준다. 고른 줄이 없으면 가장 최근 줄. 못 옮기면 null (그대로) */
    fun newer(): T? {
        if (hits.isEmpty()) return null
        position = when {
            position == -1 -> hits.size - 1
            position < hits.size - 1 -> position + 1
            else -> return null
        }
        return current
    }

    private fun matches(item: T): Boolean {
        val q = query ?: return false
        return textOf(item).contains(q, ignoreCase = true)
    }

    private fun collect(items: List<T>) {
        hits.clear()
        if (query == null) return
        for (item in items) if (matches(item)) hits.add(item)
    }
}
