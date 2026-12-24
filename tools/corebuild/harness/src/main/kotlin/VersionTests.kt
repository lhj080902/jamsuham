import kr.jamsuham.core.*
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.via.ViaSetup
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * 여러 버전을 받는 프록시(벨로시티) 흉내: 목록 핑에는 물어본 번호를 그대로 돌려주고, 로그인하면 [refuse] 가 준 글로 끊는다 (null = 들여보냄 — 그대로 둔다).
 * 도스온라인이 이렇다: 핑은 늘 "Velocity 1.7.2-26.4.1" + 물어본 번호, 1.21.4 로 들어가면 lobby 가 거절.
 */
private class EchoProxy(val name: String = "Velocity 1.7.2-26.4.1", @Volatile var refuse: (protocol: Int) -> String?) : AutoCloseable {
    private val server = ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort
    /** 로그인하러 온 프로토콜 번호들 (온 차례대로) */
    val logins = CopyOnWriteArrayList<Int>()
    private val open = CopyOnWriteArrayList<Socket>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = try { server.accept() } catch (_: Exception) { break }
                open += s
                thread(isDaemon = true) { try { serve(s) } catch (_: Exception) {} }
            }
        }
    }

    private fun serve(s: Socket) {
        val input = DataInputStream(s.getInputStream())
        varInt(input); varInt(input) // 길이, 번호 0
        val protocol = varInt(input)
        input.skipBytes(varInt(input) + 2) // 주소, 포트
        if (varInt(input) == 1) {
            reply(s, """{"version":{"name":"$name","protocol":$protocol},"players":{"max":100,"online":7},"description":{"text":"시험"}}""")
            return
        }
        logins += protocol
        input.skipBytes(varInt(input)) // 로그인 시작
        val why = refuse(protocol) ?: return
        reply(s, com.google.gson.JsonObject().apply { addProperty("text", why) }.toString())
        s.shutdownOutput()
    }

    private fun reply(s: Socket, json: String) {
        val text = json.toByteArray()
        val body = ByteArrayOutputStream().apply { write(0); varInt(this, text.size); write(text) }
        s.getOutputStream().apply { write(ByteArrayOutputStream().apply { varInt(this, body.size()); body.writeTo(this) }.toByteArray()); flush() }
    }

    private fun varInt(i: DataInputStream): Int { var v = 0; var n = 0; while (true) { val b = i.readUnsignedByte(); v = v or ((b and 127) shl n); if (b < 128) return v; n += 7 } }
    private fun varInt(o: ByteArrayOutputStream, value: Int) { var v = value; while (v > 127) { o.write((v and 127) or 128); v = v ushr 7 }; o.write(v) }
    override fun close() { server.close(); open.forEach { runCatching { it.close() } } }
}

/** 여러 버전을 받는 프록시 뒤의 서버가 버전 때문에 거절했을 때 맞는 버전으로 다시 들어가는지 (서버 없이) */
fun versionTest(): Boolean {
    val c = Checks("version")
    ViaSetup.init(File(TMP + "/data/via"))
    fun version(name: String) = ViaSetup.versionByName(name)!!
    val old = version("1.21.4").version; val new = version("26.4.1").version
    val dose = "lobby에 연결할 수 없습니다: You are using an unsupported Minecraft version!"
    val velocity = "Velocity 1.7.2-26.4.1"

    // 글과 핑의 이름만 보고 고르기
    fun pick(what: String, kick: String, expect: String?, ping: String = velocity, refused: List<String> = listOf("1.21.4")) {
        val got = if (VersionKick.matches(kick)) VersionKick.next(kick, ping, refused.map(::version).toSet()) else null
        c.check("$what → ${expect ?: "바꾸지 않음"} (${got?.name})", got == expect?.let(::version))
    }
    fun vanilla(key: String) = ChatText.fromJson("""{"translate":"$key","with":["26.4.1"]}""").plain
    pick("ViaVersion 이 막은 버전 (버전을 안 적음)", dose, "26.4.1")
    pick("바닐라 (한국어로 옮긴 글)", vanilla("multiplayer.disconnect.incompatible"), "26.4.1")
    Lang.english = true
    pick("바닐라 (영어)", vanilla("multiplayer.disconnect.outdated_client"), "26.4.1")
    Lang.english = false
    pick("Paper: 서버가 더 옛 버전", "Outdated server! I'm still on 1.20.1", "1.20.1", refused = listOf("26.4.1"))
    pick("직접 적은 글", "§c26.3 버전으로 접속해 주세요!", "26.3")
    pick("범위로 적은 글은 높은 쪽", "1.20.1 ~ 1.21.1 버전만 들어올 수 있습니다.", "1.21.1")
    pick("이름에 버전이 없으면 앱이 아는 가장 새 버전", "지원하지 않는 버전입니다", ViaSetup.selectableVersions().first().name, ping = "도스온라인")
    pick("앱이 모르는 버전을 달라고 하면 찍어 보지 않음", "Outdated client! Please use 99.1", null)
    pick("이미 거절당한 것뿐", dose, null, refused = listOf("1.21.4", "26.4.1"))
    pick("버전 이야기가 아닌 킥", "서버가 가득 찼습니다", null)
    pick("날짜는 버전이 아님", "버전 점검 중입니다 (26.12.24 03:00, 10.0.0.1)", null)

    /** [ms] 동안 잠수를 켜 두고 로그인하러 온 번호들을 돌려준다 ([until] 번 오면 바로) */
    fun run(p: EchoProxy, ms: Long, until: Int = Int.MAX_VALUE, fixed: String? = null): List<Int> {
        p.logins.clear()
        val sess = AfkSession(File(TMP + "/data"), SessionConfig("127.0.0.1:${p.port}", fixedVersion = fixed), { JoinCredentials.offline("Tester") }, object : SessionListener {})
        sess.start()
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end && p.logins.size < until) Thread.sleep(20)
        if (p.logins.size >= until) Thread.sleep(300)
        sess.stop()
        return p.logins.toList()
    }

    val long = "version 1.9 ".repeat(200_000)
    val t0 = System.nanoTime()
    repeat(5) { if (VersionKick.matches(long)) VersionKick.next("unsupported version", long, setOf(version("1.21.4"))) }
    val took = (System.nanoTime() - t0) / 1_000_000
    c.check("아주 긴 글도 금방 (240만 자 다섯 번 ${took}ms)", took < 500)

    EchoProxy { if (it == old) dose else null }.use { p ->
        val first = run(p, 12_000, 2)
        c.check("도스온라인처럼 1.21.4 를 받지 않으면 프록시의 최신 버전으로 다시 ($first)", first == listOf(old, new))
        val again = run(p, 6_000, 1)
        c.check("다음에 시작할 때는 처음부터 그 버전 ($again)", again == listOf(new))
        p.refuse = { if (it == old) null else "Outdated server! I'm still on 1.21.4" }
        val back = run(p, 12_000, 2)
        c.check("서버가 다시 1.21.4 를 원하면 되돌아감 ($back)", back == listOf(new, old))
    }

    // 바꿔도 소용없는 서버들: 따로따로 5초씩 함께 지켜본다
    val steps = listOf("26.4.1", "26.3", "1.21.11", "1.21.8", "1.21.1", "1.20.1")
    val cases = listOf(
        Triple("모두 거절하면 한 번만 바꿔 보고 여느 킥처럼 기다림", { _: Int -> dose }, null),
        Triple("부를 때마다 다른 버전을 달라고 해도 세 번까지만 바꿈", { n: Int -> "Outdated client! Please use ${steps[n]}" }, null),
        Triple("버전과 상관없는 킥이면 바꾸지 않음", { _: Int -> "서버가 가득 찼습니다" }, null),
        Triple("설정에 버전을 적어 두었으면 바꾸지 않음", { _: Int -> dose }, "1.21.4"),
    )
    val got = arrayOfNulls<List<Int>>(cases.size)
    cases.mapIndexed { i, (_, say, fixed) ->
        thread {
            var n = 0
            EchoProxy { say(n++) }.use { got[i] = run(it, 6_000, fixed = fixed) }
        }
    }.forEach { it.join() }
    val expect = listOf(listOf(old, new), listOf(old) + steps.take(3).map { version(it).version }, listOf(old), listOf(old))
    cases.forEachIndexed { i, (what) -> c.check("$what (${got[i]})", got[i] == expect[i]) }
    return c.done()
}
