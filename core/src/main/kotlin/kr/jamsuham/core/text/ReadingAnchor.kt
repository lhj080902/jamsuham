package kr.jamsuham.core.text

/**
 * 위로 올려 읽는 동안 채팅 목록이 바뀌어도 읽던 줄을 제자리에 두기 위한 계산 (v2.7.0).
 * 안드로이드 `ListView` 는 목록이 바뀌면 맨 위에 보이던 줄의 "번호"를 지켜서, 앞의 줄이 빠지면 읽던 글이 밀려 올라간다.
 * 줄은 같은 객체(===)로만 비교한다 (`LogLine` 은 data class).
 */
object ReadingAnchor {
    /** 목록 앞에서 [dropped] 줄이 빠진 뒤, 맨 위에 보이던 줄([first])의 새 번호. 그 줄까지 빠졌으면 0 */
    fun afterDrop(first: Int, dropped: Int): Int = maxOf(0, first - dropped)

    /**
     * 목록을 다시 채운 뒤([old] → [new]) 맨 위에 보이던 줄([first], old 의 번호)의 새 번호.
     * 그 줄이 없어졌으면(숨김·차단·앞에서 빠짐) 그 뒤에서 처음 남아 있는 줄, 하나도 없으면 new 의 마지막 줄 (new 가 비었으면 -1).
     * new 는 old 에서 몇 줄이 빠지고 끝에 새 줄이 붙은 것이라고 본다 (남은 줄의 순서는 그대로).
     */
    fun <T : Any> afterRefill(old: List<T>, new: List<T>, first: Int): Int {
        var j = 0
        for (i in old.indices) {
            if (j < new.size && old[i] === new[j]) {
                if (i >= first) return j
                j++
            }
        }
        return new.size - 1
    }
}
