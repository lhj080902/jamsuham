package kr.jamsuham.app

import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.gson.JsonObject
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudWalk
import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.Wire
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** 받은 지형을 한 칸 = 한 화소로 푼 것. [tops] = 칸마다 보이는 블록의 높이 (빈칸은 [Int.MIN_VALUE]) */
class MapImage(val grid: MapGrid) {
    val pixels = IntArray(grid.size * grid.size)
    val tops = IntArray(pixels.size)

    init {
        val c = grid.cells
        for (i in pixels.indices) {
            val dy = c[i * 4 + 3]
            if (dy == MapGrid.NONE) {
                tops[i] = Int.MIN_VALUE
            } else {
                pixels[i] = Color.rgb(c[i * 4].toInt() and 0xFF, c[i * 4 + 1].toInt() and 0xFF, c[i * 4 + 2].toInt() and 0xFF)
                tops[i] = grid.feet + dy
            }
        }
    }
}

/**
 * 지도 탭에서 클라우드 잠수를 보고 걷게 하는 것. 판단은 [CloudWalk], 여기서는 요청을 백그라운드 스레드로 보내고 답과 소식을 메인 스레드에서 넣는다.
 * [wake] = 지도를 다시 그려 달라
 */
class CloudMap(override val serverId: String, private val wake: () -> Unit) : CloudHub.Ear, CloudWalk.Line {
    private val main = Handler(Looper.getMainLooper())
    private val walk = CloudWalk(UUID.randomUUID().toString().take(8), this)
    private var east = 0
    private var south = 0
    private var jump = false
    private val pump = Runnable { step() }

    /** 웅크리기를 켜 두었는지 */
    var sneaking = false
        private set

    /** 마지막 이동 요청이 거절된 까닭 */
    private var refused: String? = null

    /** 마지막으로 받은 지형의 그림 */
    var image: MapImage? = null
        private set
        get() = field?.takeIf { it.grid === walk.grid }

    val view: MapView? get() = walk.view

    /** 손이 닿는 문 (open·close·ironOpen·ironClose) */
    val door: String? get() = if (online) CloudHub.door(serverId) else null

    /** 문 버튼이 누를 NPC (문이 먼저거나 없으면 null) */
    val npc: NpcRef? get() = if (online) CloudHub.npc(serverId) else null

    /** 지도에 겹쳐 보일 안내 */
    val trouble: String? get() = if (walk.failed) tr("지도를 받지 못했습니다. 다시 시도합니다", "Couldn't get the map. Retrying") else refused

    // ------------------------------------------------------------ 손가락

    /** 조이스틱: 동쪽·남쪽 성분 -1~1 */
    fun stick(east: Float, south: Float) {
        this.east = Math.round(east * 100)
        this.south = Math.round(south * 100)
        press()
    }

    fun jump(on: Boolean) {
        jump = on
        press()
    }

    fun toggleSneak() {
        if (!online) return
        sneaking = !sneaking
        press()
    }

    private fun press() {
        tell()
        step()
        wake()
    }

    private fun tell() = walk.press(east, south, (if (jump) CloudWalk.JUMP else 0) or (if (sneaking) CloudWalk.SNEAK else 0))

    private fun step() {
        main.removeCallbacks(pump)
        // 켜 둔 웅크리기는 다시 접속하면 꺼진 채로. 누르고 있는 조이스틱은 그대로 둔다
        if (sneaking && !online) {
            sneaking = false
            tell()
        }
        if (walk.step()) main.postDelayed(pump, 25)
    }

    /** 화면을 벗어남: 모두 뗀 것으로 (웅크리기도) */
    fun leave() {
        east = 0
        south = 0
        jump = false
        sneaking = false
        walk.leave()
        step()
    }

    // ------------------------------------------------------------ 지도

    /** 그릴 때마다: 물을 때가 됐으면 지도를 묻고, 지금 그릴 것을 준다. [reach] = 화면 가운데에서 가장자리까지 몇 칸 */
    fun frame(reach: Int): CloudWalk.Frame? {
        walk.look(reach)
        return walk.frame()
    }

    /** 지도에 보이는 내 자리 (모르면 null) */
    fun place(): Wire.Pos? = walk.place()?.let { Wire.Pos(it.x, it.y, it.z, walk.world) }

    /** 손이 닿는 문을 누른다. [done] = 결과 또는 실패한 까닭 (연결이 풀려 이미 알렸으면 둘 다 null) */
    fun pressDoor(done: (CloudClient.Door?, String?) -> Unit) {
        val spot = walk.spot
        var door: CloudClient.Door? = null
        ask({ c, web -> door = c.door(web, spot) }) { e -> done(door, e?.let(CloudHub::explain)) }
    }

    /** [id] NPC 를 누른다. [done] = 결과의 이름 또는 실패한 까닭 (연결이 풀려 이미 알렸으면 둘 다 null) */
    fun pressNpc(id: Int, done: (String?, String?) -> Unit) {
        val spot = walk.spot
        var result: String? = null
        ask({ c, web -> result = c.npc(web, id, spot) }) { e -> done(result, e?.let(CloudHub::explain)) }
    }

    // ------------------------------------------------------------ 소식

    override fun heard(type: String, d: JsonObject) {
        if (type == "motion") Motion.parse(d)?.let(walk::moved)
        if (!online) refused = null
        wake()
    }

    override fun live(on: Boolean) = wake()

    // ------------------------------------------------------------ [CloudWalk] 가 부탁하는 것

    override val now: Double get() = SystemClock.elapsedRealtimeNanos() / 1e6
    override val online: Boolean get() = CloudHub.online(serverId)
    override val live: Boolean get() = CloudHub.live
    override val heard: Wire.Pos? get() = CloudHub.position(serverId)

    override fun steer(piece: TapePiece, done: () -> Unit) = ask({ c, web -> c.steer(web, piece) }) { e ->
        done()
        moved(e)
    }

    override fun sneak(on: Boolean) = ask({ c, web -> c.sneak(web, on) }, ::moved)

    private fun moved(e: Exception?) {
        val why = if (e == null || !online) null else CloudHub.explain(e)
        if (why == refused) return
        refused = why
        wake()
    }

    override fun map(radius: Int, known: String?, nearKnown: String?, done: (ok: Boolean, view: MapView?) -> Unit) {
        var view: MapView? = null
        var drawn: MapImage? = null
        ask({ c, web ->
            view = c.map(web, radius, known, nearKnown)
            drawn = view?.grid?.let(::MapImage)
        }) { e ->
            drawn?.let { image = it }
            if (e != null) CloudHub.explain(e)
            done(e == null, view)
            wake()
        }
    }

    /** 요청 하나를 백그라운드에서 보내고 결과를 메인 스레드로 */
    private fun ask(job: (CloudClient, String) -> Unit, done: (Exception?) -> Unit) {
        val to = CloudHub.target(serverId) ?: return done(IOException("not linked"))
        POOL.execute {
            val failed = try {
                job(to.client, to.web)
                null
            } catch (e: Exception) {
                e
            }
            main.post { done(failed) }
        }
    }

    private companion object {
        /** 이동 조각은 답을 기다리지 않고 네 개까지 이어 보낸다 (지도·문도 서로 기다리지 않게) */
        val POOL = Executors.newCachedThreadPool { r -> Thread(r, "jamsuham-cloud-map").apply { isDaemon = true } }
    }
}
