package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearShapes
import kr.jamsuham.core.world.TapeFrame
import java.util.Base64
import kotlin.math.floor

/*
 * 부드러운 이동 (3.7.0): 웹 화면이 먼저 걷고 보낸 입력 녹음과, 실행기가 돌려주는 움직임 소식·발 둘레 지형.
 * 본 서버 ↔ 화면(REST·SSE)과 본 서버 ↔ 접속용 서버(링크)가 같은 모양을 쓴다.
 */

// ------------------------------------------------------------ 입력 녹음 (화면 → 실행기)

/** 녹음 한 조각: [from] 번째 틱부터의 [frames]. [end] = 이 뒤로는 아무것도 누르지 않음 */
class TapePiece(val run: String, val from: Int, val frames: List<TapeFrame>, val end: Boolean) {
    /** `{run, from, f: [[틱 수, 동, 남, 비트]…], end}` — 같은 입력이 이어지면 한 묶음 */
    fun json(): JsonObject {
        val f = JsonArray()
        var i = 0
        while (i < frames.size) {
            val a = frames[i]
            var n = 1
            while (i + n < frames.size && frames[i + n].let { it.east == a.east && it.south == a.south && it.bits == a.bits }) n++
            f.add(JsonArray().apply { add(n); add(a.east); add(a.south); add(a.bits) })
            i += n
        }
        return jsonOf("run" to run, "from" to from, "f" to f, "end" to end)
    }
}

/** 어느 녹음의 몇 번째 틱까지 재생한 뒤인지 (문 누르기의 차례) */
class TapeSpot(val run: String, val tick: Int)

private val TAPE_RUN = Regex("[A-Za-z0-9-]{1,32}")

/** 요청 하나에 담는 틱 수의 한도 (묶음 수도 같다) */
private const val PIECE_TICKS = 60

/** 범위 안의 정수만 (소수·글자·없음이면 null) */
private fun JsonElement?.whole(range: IntRange): Int? {
    val n = (this as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble ?: return null
    return if (n >= range.first && n <= range.last && n == floor(n)) n.toInt() else null
}

private fun JsonObject.tapeRun(): String? = str("run")?.takeIf { TAPE_RUN.matches(it) }

/** 화면(또는 본 서버)이 보낸 조각. 하나라도 틀리면 null */
fun tapePiece(o: JsonObject): TapePiece? {
    val run = o.tapeRun() ?: return null
    val from = o.get("from").whole(0..Int.MAX_VALUE) ?: return null
    val packs = o.get("f") as? JsonArray ?: return null
    if (packs.size() > PIECE_TICKS || (o.has("end") && o.bool("end") == null)) return null
    val frames = ArrayList<TapeFrame>()
    for (p in packs) {
        if (p !is JsonArray || p.size() != 4) return null
        val n = p[0].whole(1..PIECE_TICKS - frames.size) ?: return null
        val frame = TapeFrame(p[1].whole(-100..100) ?: return null, p[2].whole(-100..100) ?: return null, p[3].whole(0..3) ?: return null)
        repeat(n) { frames += frame }
    }
    return TapePiece(run, from, frames, o.bool("end") == true)
}

/** 문 누르기에 붙는 차례 `{run, tick}`. 틀리면 null */
fun tapeSpot(o: JsonObject): TapeSpot? {
    return TapeSpot(o.tapeRun() ?: return null, o.get("tick").whole(0..Int.MAX_VALUE) ?: return null)
}

// ------------------------------------------------------------ 움직임 소식 (실행기 → 화면)

/** 다른 플레이어 한 명의 자리 ([id] = 엔티티 번호) */
class Moved(val id: Int, val x: Double, val z: Double)

/**
 * 움직임 소식 하나. 달라진 것만 들어 있다: 내 상태([me], [nk] = 지금 발 둘레 지형의 열쇠), 다른 플레이어([others]), 보이지 않게 된 번호([gone]).
 * [t] = 실행기의 시계(ms, 멈추지 않는 시계라서 시각은 아니다) — 지도 답의 `t` 와 같은 시계이고, 큰 쪽이 새것이다
 */
class Motion(val t: Long, val me: MoveState?, val nk: String?, val others: List<Moved>, val gone: List<Int>) {
    fun json(): JsonObject = jsonOf(
        "t" to t,
        "me" to me?.json(nk),
        "o" to others.ifEmpty { null }?.let { l -> JsonArray().also { a -> for (m in l) a.add(JsonArray().apply { add(m.id); add(m.x); add(m.z) }) } },
        "g" to gone.ifEmpty { null }?.let { l -> JsonArray().also { a -> for (id in l) a.add(id) } },
    )

    companion object {
        /** 모양이 틀리면 null */
        fun parse(o: JsonObject): Motion? = try {
            val others = (o.get("o") as? JsonArray)?.map { it.asJsonArray.let { p -> Moved(p[0].asInt, p[1].asDouble, p[2].asDouble) } } ?: emptyList()
            val gone = (o.get("g") as? JsonArray)?.map { it.asInt } ?: emptyList()
            val t = o.long("t")
            val me = o.obj("me")?.let { moveState(it) ?: throw IllegalArgumentException("me") }
            if (t == null || others.size > MapView.MAX_PLAYERS || gone.size > MapView.MAX_PLAYERS) null else Motion(t, me, o.obj("me")?.nk(), others, gone)
        } catch (e: RuntimeException) {
            null
        }
    }
}

/** 자리와 속도는 반올림하지 않는다 (화면이 같은 계산을 이어 가야 한다). 숫자가 아닌 값이 있으면 null — JSON 으로 적을 수 없다 */
fun MoveState.json(nk: String?): JsonObject? {
    if (listOf(x, y, z, vx, vy, vz, yaw.toDouble()).any { !it.isFinite() }) return null
    return jsonOf(
        "run" to run, "tick" to tick, "next" to next, "x" to x, "y" to y, "z" to z, "vx" to vx, "vy" to vy, "vz" to vz,
        "ground" to ground, "sneak" to sneak, "yaw" to yaw, "nk" to nk,
    )
}

/** [MoveState.json] 의 반대. 모양이 틀리면 null */
fun moveState(o: JsonObject): MoveState? = try {
    fun d(k: String) = o.get(k).asDouble.also { require(it.isFinite()) }
    MoveState(
        if (o.has("run")) requireNotNull(o.tapeRun()) else null, o.get("tick").asInt, o.get("next").asInt, d("x"), d("y"), d("z"), d("vx"), d("vy"), d("vz"),
        o.get("ground").asBoolean, o.get("sneak").asBoolean, o.get("yaw").asFloat,
    )
} catch (e: RuntimeException) {
    null
}

/** 내 상태에 붙어 온 발 둘레 지형의 열쇠 */
internal fun JsonObject.nk(): String? = str("nk")?.take(NEAR_KEY)

/**
 * 잠수 하나의 움직임 소식에서 무엇을 언제 보낼지 (3.7.0): 달라진 것만, 다른 플레이어는 지도를 보는 창이 있을 때만 0.2초에 한 번까지.
 * 시각을 재고 상태를 읽어 [next] 를 부르기까지를 이 객체로 잠근다 ([LocalRunner])
 */
class MotionFeed {
    private var askedAt: Long? = null
    private var lastMe: MoveState? = null
    private var lastNk: String? = null
    private var othersAt: Long? = null
    private val seen = HashMap<Int, Moved>()

    /** 지도 요청이 왔다 (= 보고 있는 창이 있다) */
    fun watch(now: Long) {
        askedAt = now
    }

    fun watched(now: Long): Boolean = askedAt.let { it != null && now - it < WATCH_MS }

    /** 보낼 것이 없으면 null. [players] 는 볼 차례일 때만 부른다 */
    fun next(now: Long, me: MoveState?, nk: String?, players: () -> List<MapPlayer>): Motion? {
        val changed = me.takeIf { it != lastMe || nk != lastNk }
        lastMe = me
        lastNk = nk
        val moved = ArrayList<Moved>()
        var gone = emptyList<Int>()
        if (watched(now) && othersAt.let { it == null || now - it >= OTHERS_MS }) {
            othersAt = now
            val here = HashSet<Int>()
            for (p in players()) {
                here += p.id
                val m = Moved(p.id, round2(p.x), round2(p.z))
                if (seen[p.id]?.let { it.x == m.x && it.z == m.z } == true) continue
                seen[p.id] = m
                moved += m
            }
            gone = seen.keys.filter { it !in here }
            seen.keys.removeAll(gone.toSet())
        }
        return if (changed == null && moved.isEmpty() && gone.isEmpty()) null else Motion(now, changed, nk, moved, gone)
    }

    private companion object {
        const val WATCH_MS = 3000L

        /** 차례가 0.1초마다라 실제로는 0.2초 간격. 차례가 몇 ms 일찍 와도 다음 차례(0.3초)로 밀리지 않게 사이의 값으로 */
        const val OTHERS_MS = 150L
    }
}

/** 다른 플레이어의 자리는 소수 2자리 (지도 답과 소식이 같은 값을 내야 서 있는 사람이 흔들리지 않는다) */
internal fun round2(v: Double): Double = Math.round(v * 100) / 100.0

// ------------------------------------------------------------ 발 둘레 지형

private const val NEAR_CELLS = NearShapes.SX * NearShapes.SY * NearShapes.SZ
internal const val NEAR_KEY = 64

/** `{k, x0, y0, z0, sx, sy, sz, minY, shapes, cells}` — 화면의 `walk.js` `region` 이 읽는다 */
fun NearShapes.json(): JsonObject = jsonOf(
    "k" to key, "x0" to x0, "y0" to y0, "z0" to z0, "sx" to NearShapes.SX, "sy" to NearShapes.SY, "sz" to NearShapes.SZ, "minY" to minY,
    "shapes" to JsonArray().also { a -> for (s in shapes) a.add(JsonArray().also { b -> for (v in s) b.add(v) }) },
    "cells" to Base64.getEncoder().encodeToString(cells),
)

/** [NearShapes.json] 의 반대 (접속용 서버 → 본 서버). 모양이 틀리면 null */
fun parseNear(o: JsonObject): NearShapes? = try {
    fun i(k: String) = requireNotNull(o.get(k).whole(Int.MIN_VALUE..Int.MAX_VALUE))
    require(i("sx") == NearShapes.SX && i("sy") == NearShapes.SY && i("sz") == NearShapes.SZ)
    val shapes = o.getAsJsonArray("shapes").map { s -> s.asJsonArray.map { v -> requireNotNull(v.whole(-32..64)) }.toIntArray().also { require(it.size % 6 == 0) } }
    require(shapes.size in 2..256)
    val cells = Base64.getDecoder().decode(o.str("cells"))
    require(cells.size == NEAR_CELLS && cells.all { (it.toInt() and 0xFF) < shapes.size })
    NearShapes(requireNotNull(o.str("k")).also { require(it.length <= NEAR_KEY) }, i("x0"), i("y0"), i("z0"), i("minY"), shapes, cells)
} catch (e: RuntimeException) {
    null
}
