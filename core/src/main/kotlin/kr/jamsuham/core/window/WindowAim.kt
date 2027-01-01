package kr.jamsuham.core.window

/**
 * 무엇을 보고 눌렀나: 사람은 누르기 0.35초쯤 전의 그림을 보고 손을 뻗는다. 서버는 창을 1초에 두 번도 바꾸므로, 손가락이 닿은 순간의 그림에서 찾으면 막 밀려 온 다른 상품을 사게 된다.
 * 그래서 뜬 그림을 차례로 적어 두고 그때 떠 있던 것을 돌려준다 — 그것의 누르는 번호를 보내면 엔진([WindowDesk])이 지금 창에서 같은 것을 찾는다.
 * 다른 창이 떴거나 그림의 자리·크기가 바뀌었으면 [clear] — 앞 그림의 어디를 보았는지 알 수 없으니 0.35초 동안은 누르지 않는다.
 * 웹 windowrules.js 의 makeAim 과 같은 규칙이다 — 한쪽을 고치면 다른 쪽도 (window-test.mjs 가 견줌)
 */
class WindowAim<T : Any> {
    private val seen = ArrayDeque<Pair<Long, T>>()

    fun show(pic: T, now: Long) {
        while (seen.size > 1 && seen[1].first <= now - LOOK_MS) seen.removeFirst()
        seen += now to pic
    }

    fun clear() = seen.clear()

    fun pick(now: Long): T? = seen.lastOrNull { it.first <= now - LOOK_MS }?.second

    private companion object {
        const val LOOK_MS = 350L
    }
}
