package kr.jamsuham.cloud

import kr.jamsuham.core.cloud.Wire
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch

// 게임(마인크래프트 모드, 3.10.0)·폰 앱(3.11.0) 연결: 한 번 쓰는 연결 코드와 "게임에서 플레이 중"·"폰에서 잠수 중" 표시. 통신은 HttpLink.kt, 잠수를 켜고 끄는 판단은 Sessions.kt

/** 웹이나 앱에서 만들어 게임이나 앱에 한 번 적는 코드. 메모리에만 둔다 — 서버를 다시 켜면 모두 무효 */
class LinkCodes(private val clock: () -> Long = System::currentTimeMillis) {
    /** [account] = 코드를 만든 화면이 로그인한 마인크래프트 계정, [app] = 앱에서 만들었으면 그 앱의 토큰 해시: 게임만 이을 수 있다 (null = 웹) */
    class Code(val memberId: String, val account: String, val expiresAt: Long, val app: String? = null)

    private val random = SecureRandom()
    private val codes = HashMap<String, Code>()

    /** 새 코드(`K7PM-4XQD`)와 끝나는 때. 회원마다 웹에서 만든 것 하나, 앱에서 만든 것 하나 — 같은 쪽에서 만든 앞의 것은 무효가 된다 */
    @Synchronized
    fun create(memberId: String, account: String, app: String? = null): Pair<String, Long> {
        val now = clock()
        codes.values.removeIf { it.memberId == memberId && (it.app == null) == (app == null) || it.expiresAt <= now }
        val until = now + CODE_MS
        while (true) {
            val code = String(CharArray(8) { LETTERS[random.nextInt(LETTERS.length)] })
            if (codes.putIfAbsent(code, Code(memberId, account, until, app)) == null) return code.take(4) + "-" + code.drop(4) to until
        }
    }

    /** 사람이 [kind] (game·app) 에 적은 코드를 쓴다 (빈칸·`-`·소문자는 정리한다). 맞고 5분 안이면 돌려주고 지운다 */
    @Synchronized
    fun claim(input: String, kind: String = "game"): Code? {
        if (input.length > 40) return null
        val code = input.filterNot { it.isWhitespace() || it == '-' }.uppercase()
        // 게임에 적을 코드를 다른 폰에 잘못 적은 것 — 지우지 않는다 (게임에 적으면 된다)
        if (kind != "game" && codes[code]?.app != null) return null
        return codes.remove(code)?.takeIf { it.expiresAt > clock() }
    }

    companion object {
        /** 헷갈리는 글자(0·O·1·I·L·U)를 뺀 30글자 */
        private const val LETTERS = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
        private const val CODE_MS = 300_000L
    }
}

/**
 * 게임이나 폰 하나가 [sid] 서버에 들어가 있다고 알려 온 것. [run] = 게임을 켤 때마다(폰은 잠수를 켤 때마다) 새로 만든 번호 (한 PC 에서 게임 둘을 켜도 섞이지 않게).
 * [account]·[address] = 들어갈 때 그 서버 항목에 적혀 있던 것 (그 뒤 항목을 고쳐도 게임은 이 계정으로 그 서버에 있다).
 * [phone] = 폰 앱의 직접 잠수 (3.11.0)
 */
class Playing(
    val device: String, val run: String, val label: String, val sid: String, val account: String?, val address: String, val since: Long, @Volatile var seenAt: Long,
    val phone: Boolean = false,
) {
    val key: String = Wire.addressKey(address)
    /** 나갔거나 치워졌다 — 이어받기([SessionManager.start])가 이것을 기다린다 */
    val gone = CountDownLatch(1)
    /** 게임에 자리를 비켜 주라고 한 폰이면 무엇을 기다리는지. null = 들어가 있는(들어가도 되는) 것 */
    var rest: Rest? = null
    /** 실제로 들어가 있는지 (비켜 주고 쉬는 폰이면 아니다) */
    val inside: Boolean get() = rest?.out != true
}

/** 게임에 자리를 비켜 준 폰이 기다리는 것 (3.11.0). [device]·[run] = 자리를 넘겨받은 게임 (null = 아직 모른다 — 우리 서버를 막 다시 켰을 때) */
class Rest(private var device: String?, private var run: String?, now: Long) {
    enum class Next { WAIT, RESUME, END }

    /** 폰이 정말 나왔다고 답했다 */
    var out = false
    /** 그 게임이 스스로 나갔다고 알린 때 (0 = 아니다) */
    private var leftAt = 0L
    /** 게임이 이 자리에 있던(처음에는 들어오겠다고 한) 마지막 때 */
    private var gameAt = now
    /** 그 게임이 켜져 있는 것을 본 마지막 때 */
    private var aliveAt = now

    fun waitsFor(device: String, run: String): Boolean = this.device == device && this.run == run

    /** 이 게임이 자리에 있다 */
    fun hold(device: String, run: String, now: Long) {
        this.device = device
        this.run = run
        gameAt = now
        aliveAt = now
        leftAt = 0
    }

    fun left(now: Long) {
        leftAt = now
    }

    /**
     * 더 기다릴지. [game] = 지금 이 자리에 있는 게임, [online] = 기다리던 게임의 소식 연결이 열려 있는지.
     * 스스로 나간 게임은 잠수를 다시 켤 것이면 곧 start 를 보낸다 → 오지 않으면 END. 들어가는 중인 게임(리소스팩을 받는 중 등)은 켜져 있는 동안 기다리고,
     * 꺼지거나 소식이 끊기면(컴퓨터가 꺼짐) RESUME
     */
    fun next(now: Long, game: Playing?, online: Boolean): Next {
        if (game != null) hold(game.device, game.run, now)
        if (leftAt > 0) return if (now - leftAt >= START_MS) Next.END else Next.WAIT
        if (online && now - gameAt < JOIN_MS) aliveAt = now
        return if (now - aliveAt >= GONE_MS) Next.RESUME else Next.WAIT
    }

    companion object {
        /** 게임이 나간 뒤 다시 켜 달라는 말을 기다리는 시간 (모드는 10초 뒤에 보낸다) */
        private val START_MS = java.lang.Long.getLong("jamsu.restStartMs", 30_000L)
        /** 게임이 꺼진 것으로 보기까지 */
        private val GONE_MS = java.lang.Long.getLong("jamsu.restGoneMs", 60_000L)
        /** 들어가는 중인 게임을 기다리는 가장 긴 시간 */
        private const val JOIN_MS = 600_000L
    }
}

/** "플레이 중" 알림의 답. [took] = 이 게임 때문에 잠수를 끊었다, [leave] = 이 서버는 잠수가 이어 가기로 했으니 나가야 한다 */
class PlayReply(val took: Boolean, val leave: Boolean)

/** 폰의 알림에 대한 답 (3.11.0). [leave] = 들어가지(있지) 말 것 — 그 자리에 [holder](cloud·app·game, 없으면 누가 껐다)가 있다, [rest] = 게임이 끝날 때까지 쉴 것 */
class SeatReply(val leave: Boolean, val rest: Boolean, val holder: String? = null, val label: String? = null)

/**
 * 회원 한 명의 "게임에서 플레이 중"·"폰에서 잠수 중" 표시. 모두 그 회원의 잠금 안에서 부른다 ([Playing.gone] 만 밖에서 기다린다).
 * 게임과 폰은 1분마다 다시 알리고, [TTL_MS] 동안 소식이 없으면 끝난 것으로 본다.
 */
class Games {
    // 기기(토큰 해시) + 실행 번호 → 표시
    private val holds = LinkedHashMap<String, Playing>()
    /** 서버 id → 그 잠수를 끊게 한 게임. 답을 못 받은 게임이 다시 물어도 같은 답을 주고, 튕긴 뒤 다시 켠 게임이 이어서 알게([inherit]) 둔다 */
    private val tookBy = HashMap<String, Took>()

    /** [seenAt] = 그 게임이 들어가 있다고 알려 온 마지막 때 */
    private class Took(val device: String, val run: String, var seenAt: Long)

    /** 나가라고 한 게임·폰: 실행 번호 + 서버 id → 이때까지는 그쪽이 들어가 있다고 해도 듣지 않는다 (답을 못 받은 쪽도 다음 알림에서 알게) */
    private val yielded = HashMap<String, Long>()

    fun live(now: Long): List<Playing> = holds.values.filter { now - it.seenAt < TTL_MS }

    fun find(device: String, run: String, now: Long): Playing? = holds["$device/$run"]?.takeIf { now - it.seenAt < TTL_MS }

    /** [sid] 에 들어가 있다고 알려 왔다. 화면에 보일 것이 달라졌으면 true */
    fun enter(device: String, run: String, label: String, sid: String, account: String?, address: String, now: Long, phone: Boolean = false): Boolean {
        val key = "$device/$run"
        val old = holds[key]
        for (t in tookBy.values) if (t.run == run) t.seenAt = now
        if (old != null && old.sid == sid && now - old.seenAt < TTL_MS) {
            old.seenAt = now
            return false
        }
        old?.gone?.countDown()
        if (old != null) gameLeft(device, run, now)
        // 앱이 다시 켜져 새 번호로 알려 왔으면 앞의 것을 대신한다 (한 폰은 한 서버에 하나만 들어간다)
        if (phone) dropIf { it.phone && it.device == device && it.sid == sid }
        // 다른 서버로 옮겼으면 앞 서버의 일은 끝났다
        tookBy.entries.removeIf { it.value.run == run && it.key != sid }
        holds.remove(key)
        // 번호만 바꿔 가며 끝없이 알려 와도 쌓이지 않게 (먼저 들어온 것부터 뺀다)
        while (holds.size >= MAX_GAMES) drop(holds.values.first())
        holds[key] = Playing(device, run, label, sid, account, address, now, now, phone)
        return true
    }

    /** 그 게임(폰)이 서버에서 나왔다. 표시가 있었으면 true */
    fun leave(device: String, run: String, now: Long = System.currentTimeMillis()): Boolean {
        tookBy.values.removeIf { it.run == run }
        yielded.keys.removeIf { it.startsWith("$run/") }
        gameLeft(device, run, now)
        return holds.remove("$device/$run")?.also { it.gone.countDown() } != null
    }

    /** 이 게임을 기다리며 쉬던 폰들에게: 게임이 스스로 나갔다 */
    private fun gameLeft(device: String, run: String, now: Long) {
        for (p in holds.values) p.rest?.let { if (it.waitsFor(device, run)) it.left(now) }
    }

    fun drop(p: Playing): Boolean = holds.remove("${p.device}/${p.run}", p).also { p.gone.countDown() }

    /** 로그아웃한 기기의 것 */
    fun dropDevice(device: String): Boolean {
        tookBy.values.removeIf { it.device == device }
        return dropIf { it.device == device }
    }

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

    fun markTook(sid: String, device: String, run: String, now: Long = System.currentTimeMillis()) {
        tookBy[sid] = Took(device, run, now)
    }

    fun took(sid: String, run: String): Boolean = tookBy[sid]?.run == run

    /** [sid] 의 잠수를 끊게 한 것이 이 기기([device])의 게임인지 */
    fun tookFrom(sid: String, device: String): Boolean = tookBy[sid]?.device == device

    /** 같은 PC 에서 튕긴 뒤 다시 켠 게임(새 번호)이 [sids] 에 들어왔다: 앞의 것이 끊은 잠수도 이번에 나올 때 되돌리게 넘겨받는다 (튕긴 지 [CRASH_MS] 안이면) */
    fun inherit(sids: List<String>, device: String, run: String, now: Long) {
        for (sid in sids) tookBy[sid]?.let { if (it.device == device && it.run != run && now - it.seenAt < CRASH_MS) markTook(sid, device, run, now) }
    }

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
        private const val CRASH_MS = 600_000L
        private const val MAX_GAMES = 16
    }
}
