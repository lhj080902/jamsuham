package kr.jamsuham.core.cloud

import kr.jamsuham.core.tr

/**
 * 폰이 자리를 물은 답 ([CloudClient.seat]). [leave] = 다른 쪽([holder] cloud/app/game, [label] 그 이름)이 있으니 들어가지 말거나 나올 것,
 * [rest] = 게임이 있으니 쉬며 기다릴 것, [gone] = 웹 목록에 없는 서버이거나 연결이 풀림. 닿지 않았으면 답 대신 null 을 쓴다
 */
class SeatAnswer(val leave: Boolean = false, val rest: Boolean = false, val holder: String? = null, val label: String? = null, val gone: Boolean = false)

/** [PhoneSeat] 이 시키는 일. 차례대로 한다 */
sealed interface SeatDo {
    /** 마인크래프트 서버에 들어간다. [back] = 쉬다가 돌아가는 것 */
    data class Enter(val back: Boolean) : SeatDo

    /** 나가고 끝낸다 (들어가기 전이면 시작을 그만둔다). [message] 는 까닭 — 비었으면 사람이 그만둔 것 */
    data class Leave(val message: String) : SeatDo

    /** 나가되 잠수는 켜 둔 채 기다린다 */
    data class Rest(val message: String) : SeatDo

    /** 그 자리에 다른 쪽이 있다: 내보낼지 사람에게 묻고 [PhoneSeat.choose] */
    data class Ask(val holder: String, val label: String) : SeatDo

    /** 클라우드에 알리고 답을 [PhoneSeat.answer] 로. [n] 은 그대로 돌려준다 */
    data class Report(val n: Int, val take: Boolean, val rest: Boolean) : SeatDo

    /** 나왔다고 알린다 (답은 보지 않는다) */
    data object Release : SeatDo
}

/**
 * 폰 잠수 하나의 자리. 자리 = 같은 마인크래프트 계정 + 같은 서버, 클라우드·게임·폰 가운데 하나만 앉는다.
 * 나중에 켠 쪽이 이기고, 게임은 늘 이긴다. 게임에 비켜 준 폰은 쉬다가 게임이 끝나면 돌아간다.
 *
 * 화면·네트워크·시계를 모르는 순수 판단 — 일어난 일을 알려 주면 할 일을 돌려준다. 한 스레드에서만 쓴다. [now] 는 멈추지 않는 시계의 ms.
 * [auto] = 앱·폰이 다시 켜져 저절로 잇는 것 (사람에게 묻지 않고, 다른 쪽을 내보내지도 않는다), [noAsk] = '다음부터 묻지 않기' (게임일 때는 그래도 묻는다)
 */
class PhoneSeat(private val auto: Boolean, private val noAsk: Boolean) {
    /** 물어보는 중 · 사람이 고르는 중 · 내보내는 중 · 잠수 중 · 쉬는 중 · 튕겨서 확인하는 중 · 자리와 상관없는 폰 잠수가 됨 · 끝 */
    private enum class At { ASKING, CHOOSING, TAKING, IN, RESTING, KICKED, FREE, DONE }

    private var at = At.ASKING
    private var asked = 0
    private var reportedAt = 0L
    private var checkAt = 0L

    /** 사람이 켰는데 클라우드에 닿지 않아 그냥 들어갔다: 닿는 대로 이어받는다 */
    private var owed = false

    val done: Boolean get() = at == At.DONE || at == At.FREE
    val resting: Boolean get() = at == At.RESTING || at == At.KICKED

    private fun report(now: Long, take: Boolean = false, rest: Boolean = false): SeatDo {
        reportedAt = now
        return SeatDo.Report(++asked, take, rest)
    }

    private fun enter(to: At = At.IN): List<SeatDo> {
        val back = resting
        at = to
        return listOf(SeatDo.Enter(back))
    }

    private fun leave(message: String): List<SeatDo> {
        at = At.DONE
        return listOf(SeatDo.Leave(message), SeatDo.Release)
    }

    private fun rest(now: Long): List<SeatDo> {
        at = At.RESTING
        owed = false
        return listOf(SeatDo.Rest(tr("게임에서 플레이 중 — 끝나면 다시 잠수합니다", "Playing in the game — AFK resumes when you're done")), report(now, rest = true))
    }

    /** 다른 쪽이 있다는 답: 들어가 있었거나 저절로 잇던 것이면 게임에는 쉬고, 그 밖에는 그만둔다 */
    private fun yieldTo(a: SeatAnswer, now: Long): List<SeatDo> = when (a.holder) {
        "game" -> rest(now)
        "cloud" -> leave(tr("클라우드에서 잠수 중이라 폰 잠수는 끊었습니다", "Already AFK in the cloud, so this phone stopped"))
        "app" -> leave(tr("다른 폰(${shortLabel(a.label)})에서 잠수 중이라 이 폰은 끊었습니다", "Already AFK on another phone (${shortLabel(a.label)}), so this phone stopped"))
        else -> leave(tr("다른 곳에서 이어받아 폰 잠수를 끊었습니다", "AFK continued somewhere else, so this phone stopped"))
    }

    fun start(now: Long): List<SeatDo> = listOf(report(now))

    /** [SeatDo.Report] 의 답 (닿지 않았으면 [a] = null). 그 뒤에 새로 물은 것이 있으면 버린다 */
    fun answer(n: Int, a: SeatAnswer?, now: Long): List<SeatDo> {
        if (n != asked) return emptyList()
        val clear = a != null && !a.leave && !a.rest
        return when (at) {
            At.ASKING -> when {
                a == null -> enter().also { owed = !auto }
                a.gone -> enter(At.FREE)
                clear -> enter()
                a.rest -> rest(now)
                auto -> yieldTo(a, now)
                noAsk && a.holder != "game" -> take(now)
                else -> {
                    at = At.CHOOSING
                    listOf(SeatDo.Ask(a.holder ?: "", a.label ?: ""))
                }
            }
            At.TAKING -> when {
                a == null -> enter().also { owed = true }
                a.gone -> enter(At.FREE)
                clear -> enter()
                else -> yieldTo(a, now)
            }
            At.IN -> when {
                a == null -> emptyList()
                a.gone -> {
                    at = At.FREE
                    emptyList()
                }
                clear -> {
                    owed = false
                    emptyList()
                }
                a.rest -> rest(now)
                else -> yieldTo(a, now)
            }
            At.RESTING -> when {
                a == null || a.rest -> emptyList()
                a.gone -> leave(tr("웹과 함께 쓰지 않는 서버가 되어 기다리기를 그만뒀습니다", "This server is no longer shared with the web, so waiting stopped"))
                clear -> enter()
                else -> yieldTo(a, now)
            }
            At.KICKED -> when {
                a != null && (a.rest || a.holder == "game") -> rest(now)
                else -> leave(tr("다른 곳에서 같은 계정으로 접속해 잠수를 끊었습니다", "AFK stopped because this account joined from somewhere else"))
            }
            At.CHOOSING, At.FREE, At.DONE -> emptyList()
        }
    }

    private fun take(now: Long): List<SeatDo> {
        at = At.TAKING
        return listOf(report(now, take = true))
    }

    /** [SeatDo.Ask] 에 고른 것 */
    fun choose(take: Boolean, now: Long): List<SeatDo> = when {
        at != At.CHOOSING -> emptyList()
        take -> take(now)
        else -> leave("")
    }

    /** 비켜 달라는 소식 (takeover 의 by) */
    fun told(by: String, now: Long): List<SeatDo> = when {
        at != At.IN && !resting -> emptyList()
        by == "game" -> if (at == At.RESTING) emptyList() else rest(now)
        by == "stop" -> leave(tr("웹이나 게임에서 폰 잠수를 껐습니다", "This phone's AFK was turned off from the web or the game"))
        by == "end" -> leave(tr("게임에서 나간 뒤 다시 잠수하지 않도록 해 두어 폰 잠수도 끝냈습니다", "The game is set not to resume AFK after leaving, so this phone stopped too"))
        else -> leave(tr("다른 곳에서 이어받아 폰 잠수를 끊었습니다", "AFK continued somewhere else, so this phone stopped"))
    }

    /** 게임이 끝났다: 돌아가도 된다 */
    fun resume(now: Long): List<SeatDo> = if (resting) enter() + report(now) else emptyList()

    /** 같은 계정이 다른 곳에서 들어와 마인크래프트 서버가 폰을 내보냈다: 게임이면 쉰다. 게임이 알려 올 틈을 두고 물어본다 */
    fun kicked(now: Long): List<SeatDo> {
        if (at != At.IN) return emptyList()
        at = At.KICKED
        owed = false
        checkAt = now + KICK_CHECK_MS
        return listOf(SeatDo.Rest(tr("다른 곳에서 접속했습니다. 게임인지 확인하는 중…", "Joined from somewhere else. Checking if it's your game…")))
    }

    /** 1초쯤마다 부른다: 1분마다 다시 알린다 */
    fun tick(now: Long): List<SeatDo> = when {
        at == At.KICKED && now >= checkAt -> {
            checkAt = Long.MAX_VALUE
            listOf(report(now))
        }
        (at == At.IN || at == At.RESTING) && now - reportedAt >= REPORT_MS -> again(now)
        else -> emptyList()
    }

    /** 소식 연결이 다시 붙었다: 그 사이 놓친 말이 있을 수 있으니 바로 물어본다 */
    fun again(now: Long): List<SeatDo> = when (at) {
        At.IN -> listOf(report(now, take = owed))
        At.RESTING -> listOf(report(now, rest = true))
        else -> emptyList()
    }

    /** 사람이 [끊기] 를 눌렀거나 잠수가 스스로 끝났다 (나가는 것은 부르는 쪽이 한다) */
    fun stop(): List<SeatDo> {
        val was = at
        at = At.DONE
        return if (was == At.FREE || was == At.DONE) emptyList() else listOf(SeatDo.Release)
    }

    /** 웹 연결이 풀렸다: 잠수 중이면 그대로 두고, 쉬는 중이면 게임이 끝난 것을 알 수 없으니 끝낸다. 아직 고르지 않은 것은 시작하지 않는다 (남의 자리를 말없이 뺏지 않게) */
    fun unlinked(): List<SeatDo> = when (at) {
        At.IN -> {
            at = At.FREE
            emptyList()
        }
        At.ASKING, At.TAKING -> enter(At.FREE)
        At.CHOOSING -> {
            at = At.DONE
            listOf(SeatDo.Leave(tr("웹 연결이 끊겨 시작하지 않았습니다. 다시 시작해 주세요", "The web link was removed, so AFK wasn't started. Start again")))
        }
        At.RESTING, At.KICKED -> {
            at = At.DONE
            listOf(SeatDo.Leave(tr("웹 연결이 끊겨 게임이 끝나기를 기다릴 수 없습니다. 다시 시작해 주세요", "The web link was removed, so this phone can't wait for the game. Start again")))
        }
        At.FREE, At.DONE -> emptyList()
    }

    companion object {
        /** 클라우드는 2분 30초 동안 소식이 없으면 끝난 것으로 본다 */
        const val REPORT_MS = 60_000L
        const val KICK_CHECK_MS = 3_000L

        /** 기기 이름표의 앞 글("앱 · "·"게임 · ")을 뗀 것 */
        fun shortLabel(label: String?): String = label.orEmpty().substringAfter(" · ")
    }
}
