package kr.jamsuham.cloud

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.window.ServerWindow

/** [WindowFeed] 에 줄 시각 (ms). 컴퓨터 시계를 고쳐도 거꾸로 가지 않는다 */
fun clock(): Long = System.nanoTime() / 1_000_000

/**
 * 잠수 하나의 서버 창([ServerWindow])을 언제 무엇으로 알릴지 (3.16.0): 바뀐 줄만, 0.25초에 한 번까지 — 마지막 모습은 [next] 가 꼭 내준다.
 * 도스온라인은 열어 둔 창을 0.45초마다 다시 보낸다 (한 번에 수십 KB). 접속용 서버 → 본 서버, 본 서버 → 화면이 같이 쓴다. 한 번에 한 곳에서만 부를 것.
 */
class WindowFeed {
    /** 마지막으로 보낸 것. 새로 붙은 화면에는 이것을 준다 (다음 조각이 여기에서 이어진다) */
    var sent: ServerWindow? = null
        private set
    private var latest: ServerWindow? = null
    private var told: ServerWindow? = null
    private var at: Long? = null

    /** 아직 보내지 않은 것이 있다 → 잠시 뒤 [next] 를 부를 것 */
    val waiting: Boolean get() = latest !== told

    /** 창이 바뀌었다 ([now] = 거꾸로 가지 않는 시계, ms). 지금 보낼 것이 있으면 그 JSON (닫힘은 JSON null) */
    fun offer(w: ServerWindow?, now: Long): JsonElement? {
        latest = w
        return next(now)
    }

    fun next(now: Long): JsonElement? {
        if (!waiting) return null
        var w = latest
        if (w != null && at?.let { now - it < GAP_MS } == true) return null
        var json = json(w)
        if (w != null && json.toString().length > MAX_CHARS) {
            w = ServerWindow(w.id, w.rev, ChatText(emptyList()), emptyList(), emptyList(), emptyList(), emptyList(), 1, null, w.canClose, "big")
            json = json(w)
        }
        told = latest
        sent = w
        if (w != null) at = now
        return json
    }

    private fun json(w: ServerWindow?): JsonElement = if (w == null) JsonNull.INSTANCE else Wire.windowPatch(sent, w) ?: Wire.window(w)

    private companion object {
        const val GAP_MS = 250L

        /** 소식 하나의 최대 크기 (글자). 넘으면 까닭만 보내고 화면은 버튼 목록을 보여 준다 */
        const val MAX_CHARS = 300_000
    }
}
