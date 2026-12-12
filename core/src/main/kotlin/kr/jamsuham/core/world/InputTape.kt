package kr.jamsuham.core.world

/**
 * 한 틱(1/20초) 동안 누르고 있던 것. [east]·[south] = 동(+X)·남(+Z) 쪽 성분 (-100~100 정수),
 * [bits] 1 = 점프, 2 = 웅크리기. 화면도 똑같이 `n / 100.0` 으로 계산해야 걷는 길이 같아진다.
 */
class TapeFrame(val east: Int, val south: Int, val bits: Int) {
    val dx: Double get() = east / 100.0
    val dz: Double get() = south / 100.0
    val jump: Boolean get() = bits and 1 != 0
    val sneak: Boolean get() = bits and 2 != 0

    /** 방향이나 점프를 누르고 있었는지 (웅크리기만으로는 움직이지 않는다) */
    val pressed: Boolean get() = east != 0 || south != 0 || jump
}

/**
 * 틱 하나가 끝난 순간의 몸과 녹음 한 벌. [run] = 열려 있는 녹음(없으면 null — 이때 [tick]·[next] 는 0),
 * [tick] = 그 녹음에서 재생한 틱 수, [next] = 받은 틱 수. 속도는 칸/틱
 */
data class MoveState(
    val run: String?, val tick: Int, val next: Int,
    val x: Double, val y: Double, val z: Double,
    val vx: Double, val vy: Double, val vz: Double,
    val ground: Boolean, val sneak: Boolean, val yaw: Float,
)

/**
 * 웹 화면이 보낸 입력 녹음을 엔진의 틱마다 하나씩 꺼내 준다.
 *
 * 화면은 누르는 즉시 혼자 걷고, 같은 입력을 틱 단위로 적어 보낸다. 여기서 그것을 한 틱도 빼거나 더하지 않고 그대로 재생하면
 * 인터넷이 흔들려도 걷는 길이 화면과 같다. 밀린 틱을 몰아서 재생하지는 않는다 (서버에 빠르게 움직이는 핵처럼 보인다).
 *
 * 녹음은 한 번에 하나다. 나중에 연 것이 이기고, 닫히거나 버린 번호의 뒤늦은 조각은 무시한다.
 * 한 스레드(연결의 네티 이벤트 루프)에서만 쓴다.
 */
class InputTape {
    /** 열려 있는 녹음의 번호 (없으면 null) */
    var run: String? = null
        private set

    /** 열려 있는 녹음에서 지금까지 재생한 틱 수 */
    var tick = 0
        private set

    /** 열려 있는 녹음에서 지금까지 받은 틱 수 (= 다음에 받을 틱의 차례) */
    val next: Int get() = tick + queue.size

    /** 열려 있고, 마지막에 재생한 틱에 방향이나 점프가 눌려 있었는지 */
    var pressed = false
        private set

    private val queue = ArrayDeque<TapeFrame>()
    private val gone = ArrayDeque<String>()
    private var startAt = 0L
    private var ended = false
    /** 꺼낼 틱이 없어서 기다리기 시작한 때 (기다리는 중이 아니면 null) */
    private var dryAt: Long? = null

    sealed interface Poll {
        /** 열린 녹음이 없음 */
        object None : Poll
        /** 다음 틱이 아직 안 왔거나 시작 여유를 기다리는 중 — 이번 틱에는 몸을 움직이지 않는다 */
        object Wait : Poll
        class Play(val frame: TapeFrame) : Poll
    }

    /**
     * 조각을 받는다: [from] 번째 틱부터의 [frames]. 새 틱이나 끝 표시를 받아들였으면 true.
     * 이미 받은 틱은 건너뛰고, 중간이 빈 조각은 통째로 버린다 (화면이 확인받지 못한 틱을 전부 다시 보내므로 다음 조각이 메운다).
     * [end] = 이 뒤로는 아무것도 누르지 않음. 남은 틱을 마저 재생하고 닫는다.
     */
    fun offer(run: String, from: Int, frames: List<TapeFrame>, end: Boolean, nowMs: Long): Boolean {
        if (run in gone) return false
        if (run != this.run) {
            if (from != 0 || frames.isEmpty()) return false
            drop()
            this.run = run
            startAt = nowMs + START_MS
        }
        if (ended || from < 0 || from > next) return false
        val fresh = frames.size - (next - from)
        val added = fresh.coerceIn(0, MAX_AHEAD - queue.size)
        if (added > 0) {
            val skip = next - from
            for (i in skip until skip + added) queue.addLast(frames[i])
        }
        // 넘쳐서 잘린 조각의 끝 표시는 진짜 끝이 아니다
        if (!end || added < fresh) return added > 0
        ended = true
        if (queue.isEmpty()) drop()
        return true
    }

    /** 엔진 틱마다 한 번: 이번 틱에 재생할 입력 */
    fun poll(nowMs: Long): Poll {
        if (run == null) return Poll.None
        if (!ended && nowMs < startAt) return Poll.Wait
        val frame = queue.removeFirstOrNull()
        if (frame == null) {
            val since = dryAt ?: nowMs.also { dryAt = it }
            if (nowMs - since < GIVE_UP_MS) return Poll.Wait
            drop()
            return Poll.None
        }
        dryAt = null
        tick++
        pressed = frame.pressed
        if (ended && queue.isEmpty()) drop()
        return Poll.Play(frame)
    }

    /** 그 녹음의 [tick] 번째 틱까지 재생했는지. 이미 닫혔거나 버린 번호면 true, 아직 모르는 번호면 false */
    fun played(run: String, tick: Int): Boolean = if (run == this.run) this.tick >= tick else run in gone

    /** 열려 있던 녹음을 버린다 (번호는 기억해 둔다) */
    fun drop() {
        val old = run ?: return
        gone.addLast(old)
        if (gone.size > REMEMBER) gone.removeFirst()
        run = null
        tick = 0
        pressed = false
        queue.clear()
        ended = false
        dryAt = null
    }

    companion object {
        /** 첫 틱을 받고 재생을 시작할 때까지 — 인터넷이 흔들려도 끊기지 않을 여유 */
        const val START_MS = 100L
        /** 다음 틱이 이만큼 안 오면 버린다 */
        const val GIVE_UP_MS = 1500L
        /** 쌓아 두는 틱 수의 한도 */
        const val MAX_AHEAD = 60
        /** 기억해 두는 닫힌·버린 번호 수 */
        const val REMEMBER = 8
    }
}
