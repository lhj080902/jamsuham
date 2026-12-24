import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.jamsuham.core.cloud.Follow
import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.cloud.Pilot
import kr.jamsuham.core.cloud.ServerClock
import kr.jamsuham.core.cloud.Spot
import kr.jamsuham.core.cloud.Track
import kr.jamsuham.core.cloud.jsonOf
import kr.jamsuham.core.cloud.moveState
import kr.jamsuham.core.cloud.parseNear
import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.BodyState
import kr.jamsuham.core.world.NearRegion
import kr.jamsuham.core.world.TapeFrame
import java.io.File
import kotlin.math.abs

/** 두 답이 같은지. 숫자는 1e-9 까지 (자바스크립트와 자바의 sin·atan 은 마지막 자리가 다를 수 있다) */
private fun sameAnswer(a: JsonElement, b: JsonElement): Boolean = when {
    a is JsonNull || b is JsonNull -> a is JsonNull && b is JsonNull
    a is JsonObject && b is JsonObject -> a.keySet() == b.keySet() && a.keySet().all { sameAnswer(a.get(it), b.get(it)) }
    a is JsonArray && b is JsonArray -> a.size() == b.size() && a.zip(b).all { (x, y) -> sameAnswer(x, y) }
    a is JsonPrimitive && b is JsonPrimitive -> if (a.isNumber && b.isNumber) abs(a.asDouble - b.asDouble) <= 1e-9 else a == b
    else -> false
}

private fun Any?.answer(): JsonElement = when (this) {
    null -> JsonNull.INSTANCE
    is JsonElement -> this
    is Boolean -> JsonPrimitive(this)
    is Number -> if (toDouble().isInfinite()) JsonPrimitive("Infinity") else JsonPrimitive(this)
    is String -> JsonPrimitive(this)
    is Spot -> jsonOf("x" to x, "y" to y, "z" to z)
    else -> error("$this")
}

/** 웹의 시험이 부른 차례([record.mjs])를 코틀린 판에 그대로 되풀이한다. 돌려주는 것 = 일 이름 → (부른 횟수, 첫 다른 답) */
private fun replay(file: String): Map<String, Pair<Int, String?>> {
    val root = JsonParser.parseString(File(file).readText()).asJsonObject
    val nears = root.getAsJsonArray("nears").map { parseNear(it.asJsonObject) }
    val made = HashMap<Int, Any>()
    val seen = LinkedHashMap<String, Pair<Int, String?>>()
    for ((at, call) in root.getAsJsonArray("calls").withIndex()) {
        val c = call.asJsonArray
        val no = c[0].asInt
        val name = c[1].asString
        val a = c[2].asJsonArray
        fun d(i: Int) = a[i].asDouble
        fun obj(i: Int) = a[i].asJsonObject
        /** 높이가 없는 자리(다른 플레이어)는 0 으로 넣고, 답에서도 뺀다 */
        var flat = false
        val got: Any? = when (val o = made[no]) {
            is Pilot -> when (name) {
                "live" -> o.live(a[0].asBoolean).let { null }
                "region" -> o.region(a[0].takeUnless { it is JsonNull }?.let { nears[it.asInt] }).let { null }
                "regionKey" -> o.regionKey
                "me" -> o.me(moveState(obj(0)) ?: error("me $at"), d(1), d(2)).let { null }
                "press" -> o.press(a[0].asInt, a[1].asInt, a[2].asInt, d(3)).let { null }
                "tick" -> o.tick(d(0)).let { null }
                "out" -> o.out(d(0))?.json()
                "done" -> o.done(if (a.size() > 0) d(0) else 0.0).let { null }
                "took" -> o.took(d(0)).let { null }
                "hide" -> o.hide()?.json()
                "view" -> o.view(d(0))
                "yaw" -> o.yaw
                "open" -> o.open
                "spot" -> o.spot?.let { jsonOf("run" to it.run, "tick" to it.tick) }
                "reset" -> o.reset().let { null }
                "fixes" -> o.fixes
                else -> error("모르는 일: $name")
            }
            is ServerClock -> when (name) {
                "seen" -> o.seen(d(0), d(1)).let { null }
                "at" -> o.at(d(0))
                else -> error("모르는 일: $name")
            }
            is Track -> when (name) {
                "push" -> obj(1).let { p -> o.push(d(0), Spot(p.get("x").asDouble, p.get("y")?.asDouble ?: 0.0, p.get("z").asDouble)) }.let { null }
                "at" -> o.at(d(0)).also { flat = (c[3] as? JsonObject)?.has("y") == false }
                "busy" -> o.busy(d(0))
                "clear" -> o.clear().let { null }
                else -> error("모르는 일: $name")
            }
            else -> when (name) {
                "pilot" -> { made[no] = Pilot(a[0].asString); null }
                "serverClock" -> { made[no] = ServerClock(); null }
                "track" -> { made[no] = Track(d(0), d(1)); null }
                "turn" -> Follow.turn(d(0), d(1), d(2))
                "gridDrift" -> Follow.gridDrift(obj(0).get("x").asDouble, obj(0).get("z").asDouble, obj(0).get("world").asString,
                    obj(1).let { g -> MapGrid(g.get("x0").asInt, g.get("z0").asInt, g.get("size").asInt, 0, g.get("world").asString, ByteArray(0)) })
                else -> error("모르는 일: $name")
            }
        }
        val mine = got.answer()
        if (flat && mine is JsonObject) mine.remove("y")
        val (n, bad) = seen[name] ?: (0 to null)
        seen[name] = (n + 1) to (bad ?: if (sameAnswer(c[3], mine)) null else "$at 번째 — 웹 ${c[3]} / 앱 $mine")
    }
    return seen
}

/**
 * 앱이 클라우드 잠수를 먼저 걷는 계산이 웹과 같은지. [trace] = `harness walktrace` 의 파일,
 * [steer]·[follow] = `steer-test.mjs <trace> <steer>`·`follow-test.mjs <follow>` 가 적은 파일
 */
fun pilotTest(trace: String, steer: String, follow: String): Boolean {
    val c = Checks("pilot")

    // 받은 발 둘레 모양 위에서도 엔진의 몸이 같은 길을 걷는다 (자취는 청크를 받은 World 위에서 걸은 것)
    var ticks = 0
    var strayed: String? = null
    for (el in JsonParser.parseString(File(trace).readText()).asJsonArray) {
        val s = el.asJsonObject
        val region = NearRegion(parseNear(s.getAsJsonObject("near")) ?: error("near"))
        val body = Body(region)
        body.state = s.getAsJsonObject("start").let { o ->
            fun d(k: String) = o.get(k).asDouble
            BodyState(d("x"), d("y"), d("z"), d("vx"), d("vy"), d("vz"), o.get("ground").asBoolean, o.get("sneak").asBoolean)
        }
        val path = s.getAsJsonArray("path")
        var i = 0
        run {
            for (f in s.getAsJsonArray("f")) repeat(f.asJsonArray[0].asInt) {
                if (!region.covers(body.x, body.y, body.z)) return@run // 구역 밖은 앱이 계산하지 않는다
                val t = TapeFrame(f.asJsonArray[1].asInt, f.asJsonArray[2].asInt, f.asJsonArray[3].asInt)
                val loaded = region.loaded(body.x, body.y, body.z)
                body.wantSneak(t.sneak, loaded)
                body.advance(t.dx, t.dz, t.jump, loaded)
                val want = path[i++].asJsonArray
                val b = body.state
                val got = listOf(b.x, b.y, b.z, b.vx, b.vy, b.vz)
                if (strayed == null && (got.withIndex().any { (k, v) -> v != want[k].asDouble } || b.ground != want[6].asBoolean || b.sneak != want[7].asBoolean)) {
                    strayed = "${s.get("name").asString} ${i}틱 — $want / $b"
                }
                ticks++
            }
        }
    }
    c.check("받은 둘레 모양 위의 ${ticks}틱이 엔진과 한 자리까지 같음" + (strayed?.let { ": $it" } ?: ""), ticks > 1500 && strayed == null)

    val s = replay(steer)
    for ((name, r) in s) c.check("조종 $name ${r.first}번" + (r.second?.let { ": $it" } ?: ""), r.second == null)
    val all = setOf("pilot", "live", "region", "regionKey", "me", "press", "tick", "out", "done", "took", "hide", "view", "yaw", "open", "spot", "reset", "fixes")
    c.check("조종의 모든 일이 나옴" + (all - s.keys).joinToString(prefix = " "), s.keys == all && s.getValue("view").first > 5000)
    val f = replay(follow)
    for ((name, r) in f) c.check("따라가기 $name ${r.first}번" + (r.second?.let { ": $it" } ?: ""), r.second == null)
    val rest = setOf("serverClock", "seen", "at", "track", "push", "busy", "clear", "turn", "gridDrift")
    c.check("따라가기의 모든 일이 나옴" + (rest - f.keys).joinToString(prefix = " "), f.keys == rest)
    c.check("견주는 눈: 조금 다른 답은 다르다고 봄", !sameAnswer(jsonOf("x" to 1.0), jsonOf("x" to 1.00001)) && !sameAnswer(JsonNull.INSTANCE, JsonPrimitive(0)) && !sameAnswer(jsonOf("x" to 1), jsonOf("x" to 1, "y" to 0)))
    return c.done()
}
