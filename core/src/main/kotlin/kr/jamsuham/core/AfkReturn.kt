package kr.jamsuham.core

/** 어느 월드의 어디인지. [seed] = 서버가 알려 주는 시드 지문 (0 = 모름 — 1.14 이하 서버는 이름도 차원 이름뿐이다) */
data class Place(val world: String, val seed: Long, val x: Double, val y: Double, val z: Double)

/**
 * 접속은 그대로인데 서버가 잠수 자리에서 로비로 옮긴 것을 알아내고, 언제 자동 명령어를 다시 보낼지 정한다 (3.7.2).
 * 설계 `docs/superpowers/specs/2026-12-13-return-to-afk-place-design.md`.
 *
 * 일어난 일을 시각과 함께 받아 할 일([poll])을 돌려줄 뿐, 보내는 것은 [AfkSession] 이 한다. 기억은 이 잠수 동안만.
 * 부르는 스레드는 하나(세션 스레드), 시각은 멈추지 않는 시계의 ms.
 */
class AfkReturn {
    enum class Todo {
        /** 내보내졌다 → 안내하고, 접속했을 때처럼 자동 명령어를 처음부터 */
        RETURN,
        /** 재접속했는데 잠수 자리로 못 갔다 → 안내만 (다시 보내기는 [RETRY] 로 따로) */
        WAITING,
        /** 자동 명령어를 지금 다시 */
        RETRY,
        /** 자꾸 내보내져서 여기 머문다 */
        KICKED_TOO_OFTEN,
        /** 옮겨 준 적 없는 명령어라 그만 보내고 여기 머문다 */
        GAVE_UP,
    }

    /** JOINING = 접속해서 첫 자동 명령어의 결과를 보기 전, HOME = 잠수 자리, OUT = 내보내져서 돌아가는 중, STAY = 돌아가기를 그만둠 */
    private enum class State { JOINING, HOME, OUT, STAY }

    /** 옮겨지는 중인 것 하나. 누가 옮겼는지는 처음 옮겨진 순간에 정해 둔다 */
    private class Move(val from: Place, var to: Place, var died: Boolean, var at: Long, var own: Boolean, val byCommand: Boolean)

    // ---- 이번 잠수 동안 (재접속해도 남는다)
    private var home: Place? = null
    /** 자동 명령어가 나를 다른 월드·서버로 옮긴 적이 있는지 */
    private var movesMe = false

    // ---- 이번 접속 동안
    private var state = State.JOINING
    private var move: Move? = null
    private var due: Todo? = null
    /** 내보내진 시각들 (1시간 안, 사용자가 무엇을 하기 전까지) */
    private val outs = ArrayList<Long>()

    // 자동 명령어 묶음: 마지막으로 보낸 때, 보낸 곳들, 이 묶음이 이미 나를 옮겼는지
    private var sentAt: Long? = null
    private val origins = ArrayList<Place>()
    private var carried = false
    private var checkAt: Long? = null
    private var tries = 0
    private var retryAt: Long? = null

    /** 사용자가 나를 옮길 수 있는 일을 / 무엇이든 마지막으로 한 때 */
    private var ownAt: Long? = null
    private var touchedAt: Long? = null

    /** 내보내져서 돌아가는 중인지 (돌아가는 첫 명령어를 보내기 직전에 다시 본다) */
    val out: Boolean get() = state == State.OUT

    /** 옮겨지는 중이라 어디로 가는지 아직 모름 */
    val settling: Boolean get() = move != null

    /** 다음에 [poll] 할 때. 할 일이 없으면 null */
    val wakeAt: Long?
        get() = if (due != null) 0 else move?.let { it.at + SETTLE_MS } ?: listOfNotNull(checkAt, retryAt).minOrNull()

    /** 접속할 때마다 */
    fun joined() {
        state = State.JOINING
        move = null
        due = null
        outs.clear()
        sentAt = null
        origins.clear()
        carried = false
        checkAt = null
        tries = 0
        retryAt = null
        ownAt = null
        touchedAt = null
    }

    /** 끊겼다. [here] = 끊길 때 있던 곳 (모르면 null) */
    fun closed(here: Place?) {
        settle() // 로비로 옮겨지자마자 끊긴 것이면 로비를 잠수 자리로 적지 않는다
        if (state == State.HOME && here != null) home = here
    }

    /** 자동 명령어 하나를 [here] 에서 보냈다 (비밀번호 명령어는 빼고). [first]·[last] = 묶음의 처음·마지막 */
    fun sent(now: Long, here: Place?, first: Boolean, last: Boolean) {
        settle() // 앞서 옮겨진 것까지 이 명령어가 옮긴 것으로 보지 않게
        if (first) {
            origins.clear()
            carried = false
        }
        sentAt = now
        if (here != null) origins += here
        if (last) checkAt = now + CHECK_MS
    }

    /** 사용자가 무엇을 했다. [canMove] = 나를 다른 곳으로 옮길 수 있는 일 (명령어·메뉴·아이템·문·걷기) */
    fun acted(at: Long, canMove: Boolean) {
        if (canMove) ownAt = maxOf(ownAt ?: at, at)
        touchedAt = maxOf(touchedAt ?: at, at)
        outs.removeAll { it <= at }
    }

    /** 서버가 월드나 서버를 바꿔 [from] 에서 [to] 로 옮겼다. [died] = 죽어서 되살아난 것 */
    fun moved(now: Long, from: Place, to: Place, died: Boolean) {
        val sent = sentAt
        val own = ownAt?.let { now - it <= OWN_MS && (sent == null || it > sent) } == true
        val m = move
        if (m != null && now - m.at <= SETTLE_MS) { // 프록시는 RESPAWN 을 두 번 이어 보내기도 한다
            m.to = to
            m.at = now
            m.died = m.died || died
            m.own = m.own || own
            return
        }
        settle()
        move = Move(from, to, died, now, own, byCommand = sent != null && (state == State.OUT || now - sent <= LATE_MS))
    }

    /** [wakeAt] 이 되면 부른다: 지금 할 일 하나, 없으면 null. [here] = 지금 있는 곳 (옮겨지는 중이면 null) */
    fun poll(now: Long, here: Place?): Todo? {
        val m = move
        if (m != null && now >= m.at + SETTLE_MS) settle()
        due?.let { due = null; return it }
        if (move != null) return null
        if (checkAt.let { it != null && now >= it }) {
            if (here == null) {
                checkAt = now + SETTLE_MS
                return null
            }
            checkAt = null
            return arrived(now, here)
        }
        if (retryAt.let { it != null && now >= it }) {
            // 사용자가 무엇을 하는 중이면 끌고 가지 않는다
            val quiet = (touchedAt ?: (now - TOUCH_MS)) + TOUCH_MS
            retryAt = if (quiet > now) quiet else null
            return if (retryAt == null) Todo.RETRY else null
        }
        return null
    }

    /** 옮겨지던 것이 끝났다: 누가 옮긴 것인지 보고, 내보내진 것이면 [due] 를 적는다 */
    private fun settle() {
        val m = move ?: return
        move = null
        if (!differs(m.from, m.to) && (m.died || near(m.from, m.to))) return // 제자리
        when {
            m.own -> {
                arrive(m.to)
                sentAt = null
            }
            // 이 묶음이 이미 한 번 옮겨 주었으면, 명령어를 보냈던 곳으로 되돌아온 것은 명령어가 한 일이 아니다 (들어가자마자 튕김)
            m.byCommand && !(carried && origins.any { same(it, m.to) }) -> {
                arrive(m.to)
                movesMe = true
                carried = true
            }
            state == State.HOME -> thrownOut(m.from, m.at)
            state == State.OUT || state == State.STAY -> if (home?.let { same(it, m.to) } == true) arrive(m.to)
        }
    }

    private fun arrive(place: Place) {
        state = State.HOME
        home = place
        retryAt = null
    }

    private fun thrownOut(from: Place, at: Long) {
        home = from
        sentAt = null
        checkAt = null
        tries = 0
        outs.removeAll { at - it > HOUR_MS }
        outs += at
        val stay = outs.size > MAX_OUTS
        state = if (stay) State.STAY else State.OUT
        due = if (stay) Todo.KICKED_TOO_OFTEN else Todo.RETURN
    }

    /** 묶음의 마지막 명령어를 보내고 [CHECK_MS] 뒤: 잠수 자리에 왔는지 */
    private fun arrived(now: Long, here: Place): Todo? {
        val sent = sentAt
        // 월드는 그대로인데 명령어가 텔레포트해 준 것. 사용자가 그사이 무엇을 했으면 걸어간 것일 수 있어서 보지 않는다
        val teleported = sent != null && (touchedAt ?: sent) <= sent && origins.isNotEmpty() && origins.none { near(it, here) }
        when (state) {
            State.JOINING -> {
                if (movesMe && !teleported && home?.let { same(it, here) } == false) {
                    state = State.OUT
                    tries = 1
                    retryAt = now + RETRY_MS[0]
                    return Todo.WAITING
                }
                arrive(here)
                // 처음부터 잠수 자리로 들어왔다 — 이 뒤로 옮겨지는 것은 명령어가 한 일이 아니다
                if (movesMe) sentAt = null
            }
            State.OUT -> {
                if (teleported) {
                    arrive(here)
                    return null
                }
                tries++
                if (!movesMe && tries > MAX_USELESS) {
                    state = State.STAY
                    return Todo.GAVE_UP
                }
                retryAt = now + RETRY_MS[(tries - 1).coerceAtMost(RETRY_MS.size - 1)]
            }
            else -> {}
        }
        return null
    }

    private companion object {
        /** 이 안에 이어지는 것은 한 번 옮겨진 것으로 본다 */
        const val SETTLE_MS = 1_000L
        /** 마지막 명령어를 보내고 결과를 볼 때까지 */
        const val CHECK_MS = 10_000L
        /** 사용자가 한 일로 옮겨진 것이라고 볼 시간 (포탈은 들어가서 4초 걸린다) */
        const val OWN_MS = 15_000L
        /** 자동 명령어로 옮겨진 것이라고 볼 시간 (대기열이 있는 서버) */
        const val LATE_MS = 300_000L
        const val HOUR_MS = 3_600_000L
        /** 1시간에 이만큼까지는 돌아간다 */
        const val MAX_OUTS = 3
        /** 옮겨 준 적 없는 명령어를 다시 보내는 횟수 */
        const val MAX_USELESS = 3
        /** 사용자가 무엇을 하면 다시 보내기를 이만큼 미룬다 */
        const val TOUCH_MS = 30_000L
        val RETRY_MS = longArrayOf(30_000, 60_000, 120_000, 300_000)
        const val NEAR = 8.0

        /** 월드 이름이 다르거나, 둘 다 아는 시드 지문이 다름 (프록시로 묶은 서버들은 이름이 같을 때가 많다) */
        fun differs(a: Place, b: Place) = a.world != b.world || (a.seed != 0L && b.seed != 0L && a.seed != b.seed)

        fun near(a: Place, b: Place): Boolean {
            val dx = a.x - b.x
            val dy = a.y - b.y
            val dz = a.z - b.z
            return dx * dx + dy * dy + dz * dz <= NEAR * NEAR
        }

        /** 같은 곳인지: 지문을 모르면(이름도 차원 이름뿐이다) 좌표까지 본다 */
        fun same(a: Place, b: Place) = !differs(a, b) && ((a.seed != 0L && b.seed != 0L) || near(a, b))
    }
}
