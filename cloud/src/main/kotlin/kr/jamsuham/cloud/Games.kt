package kr.jamsuham.cloud

import kr.jamsuham.core.cloud.Wire
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch

// 게임(마인크래프트 모드) 연결 (3.10.0): 한 번 쓰는 연결 코드와 "게임에서 플레이 중" 표시. 통신은 HttpLink.kt, 잠수를 켜고 끄는 판단은 Sessions.kt

/** 웹에서 만들어 게임에 한 번 적는 코드. 메모리에만 둔다 — 서버를 다시 켜면 모두 무효 */
class LinkCodes(private val clock: () -> Long = System::currentTimeMillis) {
    /** [account] = 코드를 만든 웹 화면이 로그인한 마인크래프트 계정 */
    class Code(val memberId: String, val account: String, val expiresAt: Long)

    private val random = SecureRandom()
    private val codes = HashMap<String, Code>()

    /** 새 코드(`K7PM-4XQD`)와 끝나는 때. 회원마다 하나라 앞의 것은 무효가 된다 */
    @Synchronized
    fun create(memberId: String, account: String): Pair<String, Long> {
        val now = clock()
        codes.values.removeIf { it.memberId == memberId || it.expiresAt <= now }
        val until = now + CODE_MS
        while (true) {
            val code = String(CharArray(8) { LETTERS[random.nextInt(LETTERS.length)] })
            if (codes.putIfAbsent(code, Code(memberId, account, until)) == null) return code.take(4) + "-" + code.drop(4) to until
        }
    }

    /** 사람이 적은 코드를 쓴다 (빈칸·`-`·소문자는 정리한다). 맞고 5분 안이면 돌려주고 지운다 */
    @Synchronized
    fun claim(input: String): Code? {
        if (input.length > 40) return null
        val code = input.filterNot { it.isWhitespace() || it == '-' }.uppercase()
        return codes.remove(code)?.takeIf { it.expiresAt > clock() }
    }

    companion object {
        /** 헷갈리는 글자(0·O·1·I·L·U)를 뺀 30글자 */
        private const val LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
        private const val CODE_MS = 300_000L
    }
}

/**
 * 게임 하나가 [sid] 서버에 들어가 있다고 알려 온 것. [run] = 게임을 켤 때마다 새로 만든 번호 (한 PC 에서 게임 둘을 켜도 섞이지 않게).
 * [account]·[address] = 들어갈 때 그 서버 항목에 적혀 있던 것 (그 뒤 항목을 고쳐도 게임은 이 계정으로 그 서버에 있다)
 */
class Playing(
    val device: String, val run: String, val label: String, val sid: String, val account: String?, val address: String, val since: Long, @Volatile var seenAt: Long,
) {
    val key: String = Wire.addressKey(address)
    /** 나갔거나 치워졌다 — 이어받기([SessionManager.start])가 이것을 기다린다 */
    val gone = CountDownLatch(1)
}

/** "플레이 중" 알림의 답. [took] = 이 게임 때문에 잠수를 끊었다, [leave] = 이 서버는 잠수가 이어 가기로 했으니 나가야 한다 */
class PlayReply(val took: Boolean, val leave: Boolean)

/**
 * 회원 한 명의 "게임에서 플레이 중" 표시. 모두 그 회원의 잠금 안에서 부른다 ([Playing.gone] 만 밖에서 기다린다).
 * 게임은 1분마다 다시 알리고, [TTL_MS] 동안 소식이 없으면 끝난 것으로 본다.
 */
class Games {
    // 기기(토큰 해시) + 실행 번호 → 표시
    private val holds = LinkedHashMap<String, Playing>()
    /** 서버 id → 그 잠수를 끊게 한 게임의 실행 번호. 답을 못 받은 게임이 다시 물어도 같은 답을 주려고 둔다 */
    private val tookBy = HashMap<String, String>()
    /** 답하지 않는 게임에게서 이어받은 것: 실행 번호 + 서버 id → 이때까지는 그 게임이 플레이 중이라고 해도 듣지 않는다 */
    private val yielded = HashMap<String, Long>()

    fun live(now: Long): List<Playing> = holds.values.filter { now - it.seenAt < TTL_MS }

    /** [sid] 에 들어가 있다고 알려 왔다. 화면에 보일 것이 달라졌으면 true */
    fun enter(device: String, run: String, label: String, sid: String, account: String?, address: String, now: Long): Boolean {
        val key = "$device/$run"
        val old = holds[key]
        if (old != null && old.sid == sid && now - old.seenAt < TTL_MS) {
            old.seenAt = now
            return false
        }
        old?.gone?.countDown()
        // 다른 서버로 옮겼으면 앞 서버의 일은 끝났다
        tookBy.entries.removeIf { it.value == run && it.key != sid }
        holds.remove(key)
        // 번호만 바꿔 가며 끝없이 알려 와도 쌓이지 않게 (먼저 들어온 것부터 뺀다)
        while (holds.size >= MAX_GAMES) drop(holds.values.first())
        holds[key] = Playing(device, run, label, sid, account, address, now, now)
        return true
    }

    /** 그 게임이 서버에서 나왔다. 표시가 있었으면 true */
    fun leave(device: String, run: String): Boolean {
        tookBy.values.removeIf { it == run }
        yielded.keys.removeIf { it.startsWith("$run/") }
        return holds.remove("$device/$run")?.also { it.gone.countDown() } != null
    }

    fun drop(p: Playing): Boolean = holds.remove("${p.device}/${p.run}", p).also { p.gone.countDown() }

    /** 로그아웃한 기기의 것 */
    fun dropDevice(device: String): Boolean = dropIf { it.device == device }

    /** 지운 서버의 것 */
    fun dropServer(sid: String): Boolean {
        tookBy.remove(sid)
        return dropIf { it.sid == sid }
    }

    /** 소식이 끊긴 것과 로그아웃한 기기의 것을 치운다. 치운 것이 있으면 true */
    fun sweep(now: Long, alive: (String) -> Boolean): Boolean {
        yielded.values.removeIf { it <= now }
        return dropIf { now - it.seenAt >= TTL_MS || !alive(it.device) }
    }

    private fun dropIf(test: (Playing) -> Boolean): Boolean = holds.values.removeIf { p -> test(p).also { if (it) p.gone.countDown() } }

    fun markTook(sid: String, run: String) {
        tookBy[sid] = run
    }

    fun took(sid: String, run: String): Boolean = tookBy[sid] == run

    /** 잠수가 다시 켜졌다 */
    fun started(sid: String) {
        tookBy.remove(sid)
    }

    fun markYielded(run: String, sid: String, until: Long) {
        yielded["$run/$sid"] = until
    }

    fun forgetYielded(run: String, sid: String) {
        yielded.remove("$run/$sid")
    }

    fun yielded(run: String, sid: String, now: Long): Boolean = (yielded["$run/$sid"] ?: 0) > now

    companion object {
        const val TTL_MS = 150_000L
        private const val MAX_GAMES = 16
    }
}
