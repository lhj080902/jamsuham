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
        /** 내보내졌다 (돌아가는 중에 또 다른 곳으로 옮겨진 것도) → 안내하고, 접속했을 때처럼 자동 명령어를 처음부터 */
        RETURN,
        /** 자동 명령어를 보냈는데 잠수 자리로 못 갔다 → 안내만 (다시 보내기는 [RETRY] 로 따로) */
        WAITING,
        /** 자동 명령어를 지금 다시 */
        RETRY,
        /** 자꾸 옮겨져서 그만두고 여기서 잠수한다 */
        KICKED_TOO_OFTEN,
        /** 명령어가 옮겨 주지 않아서 그만 보내고 여기서 잠수한다 */
        GAVE_UP,
    }

    /** JOINING = 접속해서 첫 자동 명령어의 결과를 보기 전, HOME = 여기서 잠수, OUT = 내보내져서 돌아가는 중 */
    private enum class State { JOINING, HOME, OUT }

    /**
     * 옮겨지는 중인 것 하나. 누가 옮겼는지는 처음 옮겨진 순간의 것으로 본다.
     * [own] = 사용자가 방금 한 일 뒤, [asked] = 사용자가 몇 분 안에 시킨 일 뒤, [quick] = 바로 그 자리에서 방금 보낸 자동 명령어 뒤, [late] = 몇 분 안에 보낸 자동 명령어 뒤
     */
    private class Move(val from: Place, var to: Place, var died: Boolean, var at: Long, var own: Boolean,
        val asked: Boolean, val quick: Boolean, val late: Boolean)

    private class Out(val at: Long, val to: Place)

    // ---- 이번 잠수 동안 (재접속해도 남는다)
    /** 잠수 자리. [away] 면 지금 있는 곳이 아니라 돌아갈 곳이다 */
    private var home: Place? = null
    /** 로비로 아는 곳: 접속해서 보낸 자동 명령어가 나를 데리고 나온 곳. 여기로 옮겨지면 언제나 내보내진 것이고, 나갈 때까지 다시 보낸다 */
    private val lobbies = ArrayList<Place>()
    /** 자동 명령어가 나를 옮겨 준 적이 있다 */
    private var moves = false

    // ---- 이번 접속 동안
    private var state = State.JOINING
    private var away = false
    /** 여기 온 때 */
    private var cameAt = 0L
    private var move: Move? = null
    private var due: Todo? = null
    /** 내보내진 때와 곳 (사용자가 무엇을 하면 처음부터 센다) */
    private val outs = ArrayList<Out>()
    /** 로비인지 모르는 곳에서 헛되이 보낸 횟수 (사용자가 무엇을 하거나 명령어가 옮겨 주면 처음부터 센다) */
    private var wasted = 0

    // 자동 명령어 묶음: 마지막으로 보낸 때, 보낸 곳들, 다 보냈는지, 여기로 옮겨 준 것이 이 묶음인지,
    // 잠수 자리에서 보내기 시작했는지, 돌아가려고 보낸 것인지, 사용자가 직접 친 것인지
    private var sentAt: Long? = null
    private val origins = ArrayList<Place>()
    private var done = false
    private var carried = false
    private var fromHome = false
    private var returning = false
    private var typed = false
    private var checkAt: Long? = null
    private var tries = 0
    private var retryAt: Long? = null
    /** 옮겨진 뒤로 아직 안 보냈다 → [retryAt] 에 다시 보내기가 아니라 처음부터 */
    private var fresh = false

    /** 사용자가 나를 옮길 수 있는 일을 (걷기 포함) / 명령어·메뉴·아이템·문으로 시킨 일을 / 무엇이든 마지막으로 한 때 */
    private var ownAt: Long? = null
    private var askedAt: Long? = null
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
        if (!moves) home = null // 명령어가 옮겨 준 적이 없으면 돌아갈 길도 없다: 들어간 곳이 자리
        state = State.JOINING
        away = home != null
        cameAt = 0L
        move = null
        due = null
        outs.clear()
        wasted = 0
        sentAt = null
        origins.clear()
        done = false
        carried = false
        fromHome = false
        returning = false
        typed = false
        checkAt = null
        tries = 0
        retryAt = null
        fresh = false
        ownAt = null
        askedAt = null
        touchedAt = null
    }

    /** 끊겼다. [here] = 끊길 때 있던 곳 (모르면 null) */
    fun closed(here: Place?) {
        settle() // 로비로 옮겨지자마자 끊긴 것이면 로비를 잠수 자리로 적지 않는다
        if (state != State.HOME || here == null) return
        learn(here)
        if (!away) home = here
    }

    /**
     * 자동 명령어 하나를 [here] 에서 보냈다 (비밀번호 명령어는 빼고). [first]·[last] = 묶음의 처음·마지막.
     * [typed] = 사용자가 직접 친 것: 어디로 가든 그곳이 사용자가 바란 곳이다 (`/잠수` 로 들어가고 나오는 서버도 있다)
     */
    fun sent(now: Long, here: Place?, first: Boolean, last: Boolean, typed: Boolean = false) {
        settle() // 앞서 옮겨진 것까지 이 명령어가 옮긴 것으로 보지 않게
        if (first) {
            if (here != null) learn(here)
            origins.clear()
            carried = false
            fromHome = here != null && isHome(here)
            returning = state == State.OUT
            this.typed = typed
            fresh = false
        }
        sentAt = now
        if (here != null) origins += here
        done = last && !typed
        if (done) checkAt = now + CHECK_MS
    }

    /** 사용자가 무엇을 했다 (걷기는 [walked]). [canMove] = 나를 다른 곳으로 옮길 수 있는 일 (명령어·메뉴·아이템·문) */
    fun acted(at: Long, canMove: Boolean) {
        if (canMove) {
            ownAt = maxOf(ownAt ?: at, at)
            askedAt = maxOf(askedAt ?: at, at)
        }
        touched(at)
    }

    /** 사용자가 걸었다 (포탈에 들어간 것일 수 있다) */
    fun walked(at: Long) {
        ownAt = maxOf(ownAt ?: at, at)
        touched(at)
    }

    private fun touched(at: Long) {
        touchedAt = maxOf(touchedAt ?: at, at)
        outs.removeAll { it.at <= at }
        wasted = 0
    }

    /** 서버가 월드나 서버를 바꿔 [from] 에서 [to] 로 옮겼다. [died] = 죽어서 되살아난 것 */
    fun moved(now: Long, from: Place, to: Place, died: Boolean) {
        val m = move
        if (m != null && now - m.at <= SETTLE_MS) { // 프록시는 RESPAWN 을 두 번 이어 보내기도 한다
            m.to = to
            m.at = now
            m.died = m.died || died
            m.own = m.own || byUser(ownAt, now, OWN_MS)
            return
        }
        settle()
        val ago = sentAt?.let { now - it }
        move = Move(from, to, died, now, own = byUser(ownAt, now, OWN_MS), asked = byUser(askedAt, now, LATE_MS),
            quick = ago != null && ago <= CHECK_MS && origins.lastOrNull()?.let { same(it, from) } == true,
            late = ago != null && ago <= LATE_MS)
    }

    /** 사용자가 [at] 에 한 일이 [within] 안이고, 그 뒤로 자동 명령어를 보내지 않았는지 */
    private fun byUser(at: Long?, now: Long, within: Long) = at != null && now - at <= within && sentAt.let { it == null || at > it }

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
            return if (retryAt != null) null else if (fresh) Todo.RETURN else Todo.RETRY
        }
        return null
    }

    /** 옮겨지던 것이 끝났다: 누가 옮긴 것인지 본다 */
    private fun settle() {
        val m = move ?: return
        move = null
        if (!differs(m.from, m.to) && (m.died || near(m.from, m.to))) return // 제자리
        // 보낸 자리에서 바로 옮겨졌으면 명령어가 한 일이다 (그 뒤에 걸었어도). 다만 묶음이 로비에서 끝날 리는 없다 (있던 잠수 자리에서 튕긴 것)
        if (m.quick && !m.asked && !(done && lobby(m.to))) return carry(m)
        learn(m.from)
        when {
            m.own || m.asked && !lobby(m.to) -> wentMyself(m)
            away && isHome(m.to) -> {
                arrive(m.at, m.to)
                sentAt = null // 닿았다 (대기열을 거쳤거나 서버가 되돌려 준 것)
            }
            // 돌아가는 중에 또 다른 곳으로 (로비 1 → 로비 2): 아직 잠수 자리가 아니다. 거기서 처음부터
            state == State.OUT -> {
                fresh = true
                if (retryAt != null) retryAt = m.at + RETRY_MS[0]
            }
            // 대기열 서버를 거치거나 로비에서 기다렸다 들어간 것. 이 묶음이 데리고 나온 곳으로 되돌아온 것은 아니다 (들어가자마자 튕김)
            m.late && !lobby(m.to) && origins.none { same(it, m.to) } -> carry(m)
            state == State.HOME -> thrownOut(m)
        }
    }

    private fun lobby(p: Place) = lobbies.any { same(it, p) }

    private fun isHome(p: Place) = home?.let { same(it, p) } == true

    /** 자동 명령어가 데려온 [here] 를 떠난다: 그 명령어를 보낸 다른 곳은 로비다 */
    private fun learn(here: Place) {
        if (!carried || fromHome) return
        // 돌아가며 들른 곳은 서버가 일부러 옮긴 곳일 수 있어서, 아는 로비가 하나도 없을 때만
        if (returning && lobbies.isNotEmpty()) return
        // 제자리로 돌아온 묶음은 보낸 곳에 잠수 자리도 들어 있을 수 있어서 알 수 없다 (들어가자마자 튕긴 것, /로비 다음에 /잠수 이동)
        if (origins.isEmpty() || same(origins.first(), here)) return
        for (o in origins) if (!same(o, here) && !lobby(o)) lobbies += o
    }

    /** [place] 에서 잠수한다. 로비만 아니면 잠수 자리 */
    private fun arrive(at: Long, place: Place) {
        stay(at)
        away = lobby(place)
        if (!away) home = place
    }

    /** 여기 있기는 하는데 잠수 자리인지는 모른다 */
    private fun stay(at: Long) {
        state = State.HOME
        cameAt = at
        retryAt = null
    }

    /** 사용자가 직접 갔다 */
    private fun wentMyself(m: Move) {
        arrive(m.at, m.to)
        carried = false
        sentAt = null
        askedAt = null // 한 번 시킨 일은 한 번 옮겨진 것까지만
    }

    /** 자동 명령어가 옮겨 주었다 */
    private fun carry(m: Move) {
        val back = isHome(m.to)
        if (typed) lobbies.removeAll { same(it, m.to) }
        // 돌아가는 길이면 아직 대기열 서버일 수 있어서, 잠수 자리는 닿을 때까지 그대로 둔다 (잠수 자리에서 데리고 나왔으면 간 곳이 새 자리)
        if (away && !back && !isHome(m.from)) stay(m.at) else arrive(m.at, m.to)
        if (back) sentAt = null // 닿았다: 이 뒤로 옮겨지는 것은 이 명령어가 한 일이 아니다
        askedAt = null
        carried = true
        moves = true
        wasted = 0
    }

    private fun thrownOut(m: Move) {
        if (!away) home = m.from
        away = true
        carried = false
        checkAt = null
        outs.removeAll { m.at - it.at > LONG_MS }
        outs += Out(m.at, m.to)
        val often = outs.count { m.at - it.at <= HOUR_MS }
        // 로비가 아닌 같은 곳으로 자꾸 옮긴다: 가만히 있는 사람을 서버가 자기 잠수 월드로 모으는 것일 수 있다
        val there = if (lobby(m.to)) 0 else outs.count { same(it.to, m.to) }
        val most = maxOf(often, there)
        if (most > MAX_OUTS) {
            arrive(m.at, m.to)
            if (most == MAX_OUTS + 1) due = Todo.KICKED_TOO_OFTEN // 그 뒤로 또 옮겨져도 다시 알리지 않는다
            return
        }
        state = State.OUT
        if (often > 1 && m.at - cameAt < SHORT_MS) { // 돌아가자마자 또 튕김: 켜지는 중인 서버일 수 있으니 천천히
            fresh = true
            tries = often - 1
            retryAt = m.at + RETRY_MS[tries - 1]
        } else {
            tries = 0
            due = Todo.RETURN
        }
    }

    /** 묶음의 마지막 명령어를 보내고 [CHECK_MS] 뒤: 잠수 자리에 왔는지 */
    private fun arrived(now: Long, here: Place): Todo? {
        val sent = sentAt
        // 월드는 그대로인데 명령어가 텔레포트해 준 것. 사용자가 그사이 무엇을 했으면 걸어간 것일 수 있어서 보지 않는다
        val teleported = !lobby(here) && sent != null && (touchedAt ?: sent) <= sent && origins.isNotEmpty() && origins.none { near(it, here) }
        val there = when (state) {
            State.HOME -> !(carried && lobby(here)) // 앞의 명령어가 로비로 데려갔는데 뒤의 것이 안 먹었으면 아직이다
            State.JOINING -> teleported || !away || isHome(here) // 처음 시작했으면 어디가 잠수 자리인지 모르므로 여기로
            State.OUT -> teleported
        }
        if (there) {
            if (state == State.HOME) return null
            if (teleported) {
                moves = true
                wasted = 0
            }
            if (away) sentAt = null // 이 뒤로 옮겨지는 것은 명령어가 한 일이 아니다
            arrive(now, here)
            return null
        }
        if (!lobby(here) && ++wasted > MAX_WASTED) {
            arrive(now, here)
            sentAt = null
            return Todo.GAVE_UP
        }
        val waiting = state != State.OUT
        state = State.OUT
        tries++
        retryAt = now + RETRY_MS[(tries - 1).coerceAtMost(RETRY_MS.size - 1)]
        return if (waiting) Todo.WAITING else null
    }

    private companion object {
        /** 이 안에 이어지는 것은 한 번 옮겨진 것으로 본다 */
        const val SETTLE_MS = 1_000L
        /** 마지막 명령어를 보내고 결과를 볼 때까지. 보낸 자리에서 이 안에 옮겨지면 명령어가 옮긴 것 */
        const val CHECK_MS = 10_000L
        /** 사용자가 한 일로 옮겨진 것이라고 볼 시간 (포탈은 들어가서 4초 걸린다) */
        const val OWN_MS = 15_000L
        /** 로비가 아닌 곳으로 옮겨졌을 때, 자동 명령어나 사용자가 시킨 일로 옮겨진 것이라고 볼 시간 (대기열·시작을 기다리는 것) */
        const val LATE_MS = 300_000L
        /** 이보다 짧게 머문 곳은 들어가자마자 튕긴 것으로 본다 */
        const val SHORT_MS = 60_000L
        const val HOUR_MS = 3_600_000L
        const val LONG_MS = 6 * HOUR_MS
        /** 1시간에, 그리고 로비가 아닌 같은 곳에서는 6시간에 이만큼까지 돌아간다 */
        const val MAX_OUTS = 3
        /** 로비인지 모르는 곳에서 헛되이 다시 보내는 횟수 (약 50분) */
        const val MAX_WASTED = 12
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
