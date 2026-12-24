import com.google.gson.JsonObject
import kr.jamsuham.core.cloud.CloudClient
import kr.jamsuham.core.cloud.CloudWalk
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.Wire
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos

/**
 * 앱의 지도 화면([CloudWalk])을 안드로이드 없이: 앱의 메인 스레드가 하는 일을 [run] 을 부른 스레드가 한다.
 * [events] = 실시간 소식이 쌓이는 목록, [pos] = 마지막 위치 소식
 */
class WalkScreen(private val c: CloudClient, private val sid: String, private val events: () -> List<Pair<String, JsonObject>>, private val pos: () -> Wire.Pos?) : CloudWalk.Line {
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    private val answers = ConcurrentLinkedQueue<() -> Unit>()
    private var read = events().size
    val walk = CloudWalk("app", this)
    var frame: CloudWalk.Frame? = null
    /** 실패한 요청의 까닭 */
    val errors = ArrayList<String>()
    /** 지도를 물은 횟수 */
    var asked = 0

    override val now get() = System.nanoTime() / 1e6
    override val online = true
    override val live = true
    override val heard get() = pos()

    private fun ask(job: () -> Unit, done: (Boolean) -> Unit) {
        pool.execute {
            val failed = try { job(); null } catch (e: Exception) { e }
            answers += { failed?.let { errors += it.toString() }; done(failed == null) }
        }
    }

    override fun steer(piece: TapePiece, done: () -> Unit) = ask({ c.steer(sid, piece) }) { done() }
    override fun sneak(on: Boolean) = ask({ c.sneak(sid, on) }) {}
    override fun map(radius: Int, known: String?, nearKnown: String?, done: (ok: Boolean, view: MapView?) -> Unit) {
        asked++
        var v: MapView? = null
        ask({ v = c.map(sid, radius, known, nearKnown) }) { done(it, v) }
    }

    /** [ms] 동안 화면을 돌린다 (그림 한 장에 약 5ms). [each] 가 true 를 주면 그만 */
    fun run(ms: Int, each: (CloudWalk.Frame?) -> Boolean = { false }): Boolean {
        val end = now + ms
        while (now < end) {
            while (true) (answers.poll() ?: break)()
            val all = events()
            while (read < all.size) {
                val (type, d) = all[read++]
                if (type == "motion" && d.get("sid")?.asString == sid) Motion.parse(d)?.let(walk::moved)
            }
            walk.step()
            walk.look(20)
            frame = walk.frame()
            if (each(frame)) return true
            Thread.sleep(5)
        }
        return false
    }
}

/** 앱의 지도 화면으로 실제 클라우드의 캐릭터를 걷게 해 본다 (평평한 땅만 있는 `walk` 장면) */
fun appWalkTest(app: CloudClient, sid: String, events: () -> List<Pair<String, JsonObject>>, pos: () -> Wire.Pos?, check: (String, Boolean) -> Unit) {
    val s = WalkScreen(app, sid, events, pos)
    val walk = s.walk
    s.run(1500)
    val f0 = s.frame
    println("        → 앱 지도: 자리 ${f0?.me} 격자 ${walk.grid?.size}칸, 물은 횟수 ${s.asked}")
    check("앱 지도: 지형·내 자리를 받음, 가만히 있으면 1초에 한 번만 물음", f0 != null && walk.grid?.size == 61 && !walk.failed && s.asked in 1..3 && abs(f0.me.x - (pos()?.x ?: 0.0)) < 0.1)
    if (f0 == null) return
    val x0 = f0.me.x
    // 서쪽으로 2초 (앞의 시험이 동쪽 끝 가까이까지 걸어 놓았을 수 있다)
    val pressedAt = s.now
    walk.press(-100, 0, 0)
    s.run(1000) { it != null && it.me.x < x0 - 0.01 }
    val first = s.now - pressedAt
    var back = 0.0
    var last = x0
    s.run(2000) { f -> if (f != null) { back = maxOf(back, f.me.x - last); last = f.me.x }; false }
    val far = x0 - last
    walk.press(0, 0, 0)
    s.run(1500)
    val end = s.frame!!.me.x
    println("        → 첫 움직임 ${"%.0f".format(first)}ms, 2초 동안 ${"%.2f".format(far)}칸, 거꾸로 ${"%.3f".format(back)}칸, 고침 ${walk.fixes}번, 멈춘 자리 $end / 클라우드 ${pos()?.x}, 방향 ${s.frame!!.yaw}")
    check("앱: 누르는 즉시(0.1초 안) 화면이 걷기 시작", first < 100)
    check("앱: 2초에 8칸 넘게, 뒤로 튀지 않고 고친 적 없이 걸음", far > 8.0 && back < 0.01 && walk.fixes == 0)
    check("앱: 손을 떼면 클라우드와 같은 자리에서 멈춤, 화살표는 서쪽", abs(end - (pos()?.x ?: 0.0)) < 0.11 && cos(Math.toRadians(s.frame!!.yaw - 90)) > 0.999)
    // 화면을 벗어남: 걷는 도중에 leave → 1.5초를 기다리지 않고 바로 멈춘다
    walk.press(100, 0, 0)
    s.run(800)
    walk.leave()
    Thread.sleep(600)
    val p1 = pos()?.x
    Thread.sleep(700)
    check("앱: 화면을 벗어나면 바로 멈춤", p1 != null && p1 == pos()?.x)
    s.run(300)
    println("        → 요청 실패 ${s.errors.take(3)}")
    check("앱: 실패한 요청 없음", s.errors.isEmpty())
}
