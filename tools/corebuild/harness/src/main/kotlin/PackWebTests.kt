import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.pack.PackFonts
import kr.jamsuham.core.pack.PackNet
import java.io.File
import java.io.IOException
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

// 웹 칭호 그림 시험 (`harness packweb`, 서버 없이). 계획: docs/superpowers/plans/2026-12-09-web-phase5-glyphs.md
// 묶음: 엔진(PackNet) — Task 1

/** 그림 글자 둘(U+E001·U+E002, 16×8 그림의 두 칸)이 든 작은 팩 */
internal fun tinyPack(): ByteArray = craftZip(
    listOf(
        CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", listOf(0xE001, 0xE002), perRow = 2)))),
        CraftEntry("assets/minecraft/textures/font/a.png", realPng(16, 8)),
    ),
)

/** 확인한 주소와 받은 양을 적어 두는 PackNet. [refuse] 가 true 인 주소는 막는다 */
private class RecordingNet(private val refuse: (URL) -> Boolean = { false }) : PackNet {
    val checked = CopyOnWriteArrayList<String>()
    val got = AtomicLong()
    override fun check(url: URL) {
        checked += url.toString()
        if (refuse(url)) throw IOException("막음: $url")
    }
    override fun received(bytes: Int) {
        got.addAndGet(bytes.toLong())
    }
}

fun packWebTest(): Boolean {
    val c = Checks("packweb")
    val quiet = CoreLog { _, _, _ -> }
    val dirs = ArrayList<File>()
    fun fresh(name: String) = File("" + TMP + "/packweb-$name-" + System.nanoTime()).also { dirs += it }
    val servers = ArrayList<RangeServer>()
    fun server() = RangeServer().also { servers += it }
    fun attempt(name: String, body: () -> Boolean) {
        c.check(name, try {
            body()
        } catch (t: Throwable) {
            println("    $name: ${t.javaClass.simpleName} ${t.message}")
            false
        })
    }
    try {
        // ---- 엔진: PackNet
        val a = server()
        val b = server()
        b.body = tinyPack()
        a.redirect = b.url
        attempt("check: 처음 주소와 리디렉션한 주소를 차례로") {
            val net = RecordingNet()
            val set = PackFonts.load(a.url, null, fresh("e1"), 0, quiet, net)
            println("    → 글자 ${set.glyphCount} · 확인한 주소 ${net.checked.take(4)}")
            set.glyphCount == 2 && net.checked.take(2) == listOf(a.url, b.url)
        }
        attempt("check 가 막은 리디렉션 주소로는 요청이 가지 않음") {
            val a2 = server()
            val b2 = server()
            b2.body = tinyPack()
            a2.redirect = b2.url
            val port = URL(b2.url).port
            val blocked = try {
                PackFonts.load(a2.url, null, fresh("e2"), 0, quiet, RecordingNet { it.port == port })
                false
            } catch (e: IOException) {
                true
            }
            blocked && a2.requests.get() == 1 && b2.requests.get() == 0
        }
        attempt("received: 받은 바이트를 모두 셈") {
            b.served.set(0)
            val net = RecordingNet()
            val set = PackFonts.load(b.url, null, fresh("e3"), 0, quiet, net)
            val diff = b.served.get() - net.got.get()
            println("    → 서버가 보냄 ${b.served.get()} · 셈 ${net.got.get()}")
            set.glyphCount == 2 && net.got.get() > 0 && diff in 0..1
        }
        attempt("net 없이 부르면 예전과 같음") {
            PackFonts.load(b.url, null, fresh("e4"), 0, quiet).glyphCount == 2
        }
    } finally {
        servers.forEach { it.stop() }
        dirs.forEach { it.deleteRecursively() }
    }
    return c.done()
}
