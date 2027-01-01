import kr.jamsuham.core.AfkReturn
import kr.jamsuham.core.AfkReturn.Todo
import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CloseReason
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.Place
import kr.jamsuham.core.ResolvedTarget
import kr.jamsuham.core.SessionConfig
import kr.jamsuham.core.net.ConnectionEvents
import kr.jamsuham.core.net.McConnection
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.via.ViaSetup
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private val LOBBY = Place("minecraft:lobby", 1, 0.5, 64.0, 0.5)
private val AFK = Place("minecraft:afk", 2, 100.5, 64.0, 0.5)
private val QUEUE = Place("minecraft:queue", 3, 0.5, 64.0, 0.5)
private val FARM = Place("minecraft:farm", 4, 500.5, 70.0, 500.5)
private val LIMBO = Place("minecraft:limbo", 5, 0.5, 64.0, 0.5)

private fun Place.by(dx: Double) = copy(x = x + dx)

/**
 * 시간을 흘려 보내며 [AfkReturn] 의 할 일을 [AfkSession] 처럼 하는 가짜 세션 (첫 명령어는 접속·내보내진 뒤 3초).
 * 적어 두는 시각은 마지막 [restart] 부터 센 초. [server] = 명령어를 받은 서버가 옮겨 줄 곳 (null = 아무 일도 없음)
 */
private class Trip(var here: Place?, var server: (Place) -> Place? = { null }) {
    val r = AfkReturn()
    var now = 0.0
    /** 할 일과 그 시각, 명령어를 보낸 시각 */
    val todo = ArrayList<Pair<Todo, Int>>()
    val sends = ArrayList<Int>()
    /** 자동 명령어들 (3초 간격): 하나하나가 [server] 처럼 받은 곳 → 옮겨 줄 곳 */
    var bundle: List<(Place) -> Place?> = listOf({ p -> server(p) })
    private var sendAt: Double? = null
    private var turn = 0
    private var base = 5_000_000L

    private fun ms(sec: Double) = base + Math.round(sec * 1000)

    /** 적어 둔 것을 지우고 지금부터 0초로 센다 ([AfkReturn] 이 보는 시계는 거꾸로 가지 않는다) */
    private fun restart() { todo.clear(); sends.clear(); base = ms(now); now = 0.0 }

    fun join(place: Place): Trip { here = place; r.joined(); turn = 0; sendAt = now + 3; return this }

    /** [sec] 초를 보낸다 */
    fun wait(sec: Double): Trip {
        val end = now + sec
        var steps = 0
        while (steps++ < 100_000) {
            val wake = r.wakeAt?.let { (it - ms(0.0)) / 1000.0 }
            val send = sendAt
            val next = listOfNotNull(wake, send).minOrNull() ?: break
            if (next > end) break
            now = maxOf(now, next)
            if (send != null && send <= now) { sendAt = null; if (turn > 0 || todo.isEmpty() || r.out) sendNext() }
            when (val t = r.poll(ms(now), here)) {
                null -> {}
                Todo.RETURN -> { todo += t to Math.round(now).toInt(); turn = 0; sendAt = now + 3 }
                Todo.RETRY -> { todo += t to Math.round(now).toInt(); turn = 0; sendNext() }
                else -> todo += t to Math.round(now).toInt()
            }
        }
        check(steps < 100_000) { "시간이 흐르지 않음" }
        now = end
        return this
    }

    fun wait(sec: Int) = wait(sec.toDouble())

    /** 자동 명령어 하나를 보내고, 서버가 옮겨 주면 옮겨진다 */
    fun command(first: Boolean = true, last: Boolean = true, typed: Boolean = false, how: (Place) -> Place? = server): Trip {
        val from = here
        sends += Math.round(now).toInt()
        r.sent(ms(now), from, first, last, typed)
        if (from != null) how(from)?.let { go(it) }
        return this
    }

    /** 묶음의 다음 명령어 */
    private fun sendNext() {
        val i = turn
        turn = if (i < bundle.lastIndex) i + 1 else 0
        if (turn > 0) sendAt = now + 3
        command(i == 0, turn == 0, how = bundle[i])
    }

    /** 서버가 월드나 서버를 바꿔 옮긴다 */
    fun go(to: Place, died: Boolean = false): Trip { val from = here!!; here = to; r.moved(ms(now), from, to, died); return this }

    /** 사용자가 한 일 ([ago] 초 전) */
    fun act(canMove: Boolean, ago: Double = 0.0): Trip { r.acted(ms(now - ago), canMove); return this }

    /** 사용자가 자동 명령어를 직접 쳤다 */
    fun typed(): Trip { act(canMove = false); return command(typed = true) }

    /** 사용자가 걸었다 */
    fun walk(): Trip { r.walked(ms(now)); return this }

    /** 끊겼다가 [place] 로 다시 들어감 */
    fun rejoin(place: Place): Trip { r.closed(here); restart(); return join(place) }

    /** 명령어로 잠수 자리에 들어가 있는 상태에서 시작 */
    fun settled(hours: Int = 3): Trip { join(LOBBY); server = { AFK }; wait(20); check(here == AFK && todo.isEmpty()); wait(hours * 3600); restart(); return this }

    val kinds get() = todo.map { it.first }
}

/** 잠수 자리에서 내보내진 것을 알아내고 돌아가는 판단(`harness goback`, 서버 없이): 설계의 표와 규칙 */
fun goBackTest(): Boolean {
    val c = Checks("goback")
    fun <T> same(name: String, actual: T, expected: T) = c.check(if (actual == expected) name else "$name — 기대 $expected, 실제 $actual", actual == expected)
    val back = listOf(Todo.RETURN)

    // ---- 명령어로 간 것
    val first = Trip(LOBBY) { AFK }.join(LOBBY).wait(600)
    same("명령어로 들어감: 할 일 없음", first.todo to first.sends, emptyList<Pair<Todo, Int>>() to listOf(3))
    same("가만히 있을 때는 깨어날 일이 없음", first.r.wakeAt, null)

    val queue = Trip(LOBBY) { if (it == LOBBY) QUEUE else null }.join(LOBBY).wait(120).go(AFK).wait(7200)
    same("대기열 서버를 거쳐 2분 뒤 들어감: 할 일 없음", queue.kinds, emptyList())
    same("그 뒤 로비로 옮겨지면 돌아감", queue.apply { server = { AFK } }.go(LOBBY).wait(60).let { it.kinds to it.here }, back to AFK)
    val late = Trip(LOBBY).join(LOBBY).wait(240).go(AFK).wait(7200)
    same("로비에서 4분 기다렸다 들어감: 할 일 없음", late.kinds, emptyList())
    same("그 뒤 로비로 옮겨지면 돌아감 (기다렸다 들어간 서버)", late.apply { server = { AFK } }.go(LOBBY).wait(60).let { it.kinds to it.here }, back to AFK)
    val auth = Trip(QUEUE) { if (it == LOBBY) AFK else null }.join(QUEUE).wait(1).go(LOBBY).wait(60)
    same("명령어를 보내기 전에 서버가 옮긴 것은 그대로 (로그인 서버 → 로비)", auth.kinds to auth.here, emptyList<Todo>() to AFK)

    // ---- 내보내진 것
    val out = Trip(LOBBY).settled().go(LOBBY).wait(7200)
    same("로비로 옮겨짐: 1초 뒤 알고 3초 뒤 명령어, 돌아가면 끝", Triple(out.todo.toList(), out.sends.toList(), out.here), Triple(listOf(Todo.RETURN to 1), listOf(4), AFK))
    same("돌아온 뒤에는 나가 있지 않고 깨어날 일도 없음", out.r.out to out.r.wakeAt, false to null)
    val bounced = Trip(LOBBY) { AFK }.join(LOBBY).wait(8).go(LOBBY).wait(60)
    same("들어간 지 5초 만에 로비로 튕김", bounced.kinds to bounced.here, back to AFK)
    val chain = Trip(LOBBY) { AFK }.join(LOBBY).wait(6).command(first = false).wait(60).go(LOBBY).wait(60)
    same("명령어가 둘이어도 (뒤의 것은 잠수 자리에서 보냄) 1분 뒤 로비로 튕긴 것을 앎", chain.kinds to chain.here, back to AFK)

    // ---- 옮겨진 것이 아닌 것
    same("같은 자리로 온 RESPAWN (스킨 플러그인)", Trip(LOBBY).settled().go(AFK.by(3.0)).wait(60).kinds, emptyList())
    same("죽고 같은 월드에서 되살아남", Trip(LOBBY).settled().go(AFK.by(80.0), died = true).wait(60).kinds, emptyList())
    same("죽고 다른 월드에서 되살아나면 돌아감", Trip(LOBBY).settled().go(LOBBY, died = true).wait(60).kinds, back)
    same("1초 안에 이어진 둘은 하나로 (번지코드)", Trip(LOBBY).settled().go(QUEUE).wait(0.1).go(LOBBY).wait(60).let { it.todo to it.here }, listOf(Todo.RETURN to 1) to AFK)
    same("1초 안에 되돌아온 것은 없던 일", Trip(LOBBY).settled().go(LOBBY).wait(0.5).go(AFK).wait(60).kinds, emptyList())
    same("월드 이름·지문이 같아도 멀리 떨어지면 옮겨진 것 (베낀 서버)", Trip(LOBBY).settled().go(AFK.by(-50.0)).wait(60).kinds, back)
    val copy = AFK.by(-50.0)
    val days = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(6 * 3600)
    same("명령어로 나온 로비에서는 여섯 시간이 지나도 다시 보냄", days.r.out to days.apply { server = { AFK } }.wait(600).here, true to AFK)
    same("베낀 서버에서 두 번째로 옮겨져도 앎", Trip(copy) { AFK }.join(copy).wait(7200).go(copy).wait(600).go(copy).wait(60).kinds, List(2) { Todo.RETURN })
    val twins = Trip(copy) { AFK }.join(copy).wait(7200).apply { server = { null } }.go(copy).wait(1800)
    same("베낀 서버에서도 명령어가 옮겨 준 것을 앎 (꺼져 있는 동안 다시 보냄)", twins.r.out to (Todo.GAVE_UP in twins.kinds), true to false)

    // ---- 잠수 서버가 꺼져 있음
    val down = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(1500)
    same("다시 보내는 간격: 40·70·130·310초 뒤, 그 뒤로 310초마다", down.sends.zipWithNext { a, b -> b - a }.take(5), listOf(40, 70, 130, 310, 310))
    same("할 일은 돌아가기 한 번과 다시 보내기", down.kinds.toSet() to down.r.out, setOf(Todo.RETURN, Todo.RETRY) to true)
    val n = down.sends.size
    same("켜지면 다음 명령어로 들어가고 끝", down.apply { server = { AFK } }.wait(7200).let { (it.sends.size - n) to it.here }, 1 to AFK)
    same("다음에 또 꺼지면 간격은 처음부터", down.apply { server = { null } }.go(LOBBY).wait(250).sends.drop(n + 1).zipWithNext { a, b -> b - a }, listOf(40, 70, 130))
    val chat = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(40).act(canMove = false).wait(60)
    same("그사이 사용자가 채팅하면 30초 뒤로 미룸", chat.sends, listOf(4, 70))
    val byServer = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(20).go(AFK).wait(7200)
    same("서버가 스스로 되돌려 주면 끝", byServer.sends.size to byServer.r.out, 1 to false)
    val quick = Trip(LOBBY).settled().go(LOBBY).wait(2).go(AFK).wait(600)
    same("첫 명령어를 보내기 전에 되돌아오면 보내지 않음", quick.kinds to quick.sends, back to emptyList<Int>())

    // ---- 옮겨 준 적이 없는 명령어
    val useless = Trip(LOBBY).join(LOBBY).wait(3600).go(FARM).wait(7200)
    same("옮겨 준 적 없는 명령어는 다시 보내기 열두 번에서 멈춤 (약 50분)", useless.kinds, listOf(Todo.RETURN) + List(12) { Todo.RETRY } + Todo.GAVE_UP)
    val update = Trip(AFK).join(AFK).wait(3600).go(LOBBY).wait(1800).apply { server = { AFK } }.wait(600)
    same("잠수 자리에서 바로 시작했으면 옮겨 주는 것을 본 적이 없어도 30분 꺼진 것을 기다림", update.here to update.r.out, AFK to false)
    val second = update.wait(3600).apply { server = { null } }.go(LOBBY).wait(6 * 3600)
    same("한 번 돌아온 뒤에는 그 로비를 알아서 끝까지 다시 보냄", second.r.out, true)
    val chatted = useless.act(canMove = false).go(LOBBY).wait(1800)
    same("그만둔 뒤 사용자가 무엇이든 했으면 다시 처음부터", chatted.r.out, true)
    same("처음 시작했을 때는 한 번만 보냄", Trip(LOBBY).join(LOBBY).wait(3600).let { it.kinds to it.sends }, emptyList<Todo>() to listOf(3))

    // ---- 자꾸 내보내는 서버
    fun kicked(everyMin: Int, times: Int) = Trip(LOBBY).settled().apply { repeat(times) { go(LOBBY).wait(everyMin * 60) } }
    same("1시간 안에 네 번째면 멈춤", kicked(15, 4).let { it.kinds to it.here }, listOf(Todo.RETURN, Todo.RETURN, Todo.RETURN, Todo.KICKED_TOO_OFTEN) to LOBBY)
    same("멈춘 뒤 다른 로비로 또 옮겨져도 다시 알리지 않음", kicked(15, 4).go(LOBBY.copy(seed = 9)).wait(60).go(LIMBO).wait(60).kinds.size, 4)
    same("21분마다면 계속 돌아감", kicked(21, 8).let { it.kinds to it.here }, List(8) { Todo.RETURN } to AFK)
    val again = kicked(15, 4).typed().wait(60)
    same("멈춘 뒤 사용자가 그 명령어로 돌아가면 다시 지킴", again.here to again.go(LOBBY).wait(60).let { it.kinds.last() to it.here }, AFK to (Todo.RETURN to AFK))
    same("그사이 사용자가 무엇이든 했으면 처음부터 셈", Trip(LOBBY).settled().apply { repeat(6) { go(LOBBY).wait(300).act(canMove = false).wait(300) } }.kinds, List(6) { Todo.RETURN })

    // ---- 직접 간 것
    val own = Trip(LOBBY).settled().act(canMove = true).wait(5).go(FARM).wait(600)
    same("직접 친 명령어로 5초 뒤 옮겨짐: 할 일 없음", own.kinds, emptyList())
    same("그곳이 새 잠수 자리 (거기서 내보내지면 돌아감)", own.go(LOBBY).wait(60).kinds, back)
    same("16초 전에 한 일은 상관없음", Trip(LOBBY).settled().act(canMove = true).wait(16).go(LOBBY).wait(60).kinds, back)
    same("그냥 채팅은 옮길 수 있는 일이 아님", Trip(LOBBY).settled().act(canMove = false).wait(2).go(LOBBY).wait(60).kinds, back)
    same("옮겨진 뒤에 한 일은 상관없음", Trip(LOBBY).settled().go(LOBBY).wait(0.5).act(canMove = true).wait(60).kinds, back)
    val newer = Trip(LOBBY) { AFK }.join(LOBBY).wait(2).act(canMove = true).wait(60).apply { server = { null } }.rejoin(LOBBY).wait(20)
    same("직접 한 일보다 나중에 보낸 자동 명령어로 옮겨진 것은 명령어가 옮긴 것", newer.kinds, listOf(Todo.WAITING))
    val walking = Trip(LOBBY).join(LOBBY).wait(5).walk().go(AFK).wait(600).rejoin(LOBBY).wait(20)
    same("명령어를 보낸 뒤 걸었어도 바로 옮겨진 것은 명령어가 옮긴 것", walking.kinds, listOf(Todo.WAITING))
    val clicked = Trip(LOBBY).settled().apply { server = { null } }.rejoin(LOBBY).wait(5).act(canMove = true).go(AFK).wait(60).apply { server = { AFK } }.go(LIMBO).wait(60)
    same("그때 시킨 일로 다음에 옮겨진 것까지 직접 간 것으로 보지 않음", clicked.kinds to clicked.here, back to AFK)
    val left = Trip(LOBBY).join(LOBBY).wait(20).act(canMove = true).go(FARM).wait(60).go(LOBBY).wait(5)
    same("직접 간 뒤에는 앞서 보낸 자동 명령어로 보지 않음", left.kinds, back)
    val typed = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(20).apply { server = { AFK } }.typed().wait(7200)
    same("기다리는 동안 그 명령어를 직접 쳐서 돌아가도 끝", Triple(typed.sends.size, typed.here, typed.r.out), Triple(2, AFK, false))
    val during = Trip(LOBBY).settled().go(LOBBY).wait(0.5).apply { server = { AFK } }.typed().wait(7200)
    same("옮겨지자마자 그 명령어를 직접 쳐도 로비가 자리가 되지 않음", during.here to during.go(LOBBY).wait(60).here, AFK to AFK)
    val byHand = Trip(LOBBY).join(LOBBY).wait(60).apply { server = { AFK } }.typed().wait(60).go(LOBBY).wait(60)
    same("직접 쳐서 들어간 지 1분 만에 로비로 튕겨도 앎", byHand.kinds to byHand.here, back to AFK)
    val failed = Trip(LOBBY) { AFK }.join(LOBBY).wait(8).apply { server = { null } }.go(LOBBY).wait(0.5).typed().wait(200)
    same("들어가자마자 튕겨서 그 명령어를 직접 쳤는데 실패해도 계속 돌아감", failed.kinds.take(2) to failed.r.out, listOf(Todo.RETURN, Todo.RETRY) to true)

    // ---- 재접속
    val wait = Trip(LOBBY).settled().apply { server = { null } }.rejoin(LOBBY).wait(60)
    same("재접속했는데 안 옮겨짐: 알리고 30초 뒤부터 다시", wait.todo to wait.sends, listOf(Todo.WAITING to 13, Todo.RETRY to 43) to listOf(3, 43))
    same("켜지면 들어가고 끝", wait.apply { server = { AFK } }.wait(7200).let { it.here to it.r.out }, AFK to false)
    val direct = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK.by(20.0)).wait(60)
    same("재접속하니 바로 잠수 자리: 할 일 없음", direct.kinds, emptyList())
    val direct2 = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK).wait(60).apply { server = { AFK } }.go(LIMBO).wait(60)
    same("그러고 1분 뒤 처음 보는 곳으로 옮겨져도 돌아감", direct2.kinds to direct2.here, back to AFK)
    same("그러고 1분 뒤 로비로 옮겨지면 돌아감", direct.apply { server = { AFK } }.go(LOBBY).wait(60).let { it.kinds to it.here }, back to AFK)
    same("명령어가 옮겨 준 적이 없으면 재접속해도 한 번만", Trip(LOBBY).join(LOBBY).wait(60).rejoin(FARM).wait(3600).kinds, emptyList())
    val cut = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(0.2).rejoin(LOBBY).wait(20)
    same("로비로 옮겨지자마자 끊겨도 로비를 자리로 적지 않음", cut.kinds, listOf(Todo.WAITING))
    val unknown = Trip(LOBBY).settled().apply { server = { null }; here = null }.rejoin(LOBBY).wait(20)
    same("위치를 모른 채 끊겨도 앞의 자리를 기억", unknown.kinds, listOf(Todo.WAITING))
    val moving = Trip(LOBBY).settled().apply { server = { null } }.rejoin(LOBBY).wait(10).apply { here = null }.wait(5).apply { here = LOBBY }.wait(2)
    same("확인할 때 위치를 모르면 1초 뒤 다시 봄", moving.kinds, listOf(Todo.WAITING))
    val blind = Trip(LOBBY).settled().apply { server = { null } }.rejoin(LOBBY).apply { here = null }.wait(4).apply { here = LOBBY }.wait(16)
    same("위치를 받기 전에 보낸 명령어를 텔레포트된 것으로 보지 않음", blind.kinds, listOf(Todo.WAITING))
    val leaves = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK).wait(5).act(canMove = true).go(LOBBY).wait(600)
    same("재접속하자마자 직접 로비로 나간 것은 그대로", leaves.kinds to leaves.here, emptyList<Todo>() to LOBBY)
    same("재접속하면 내보내진 횟수를 처음부터 셈", kicked(15, 3).rejoin(LOBBY).wait(60).go(LOBBY).wait(60).kinds, back)

    // ---- 명령어가 여러 개: /로비 다음에 /잠수 이동 (잠수 자리에서 시작하면 나갔다가 돌아온다)
    val viaLobby = listOf<(Place) -> Place?>({ if (it != LOBBY) LOBBY else null }, { if (it == LOBBY) AFK else null })
    val round = Trip(AFK).apply { bundle = viaLobby }.join(AFK).wait(600)
    same("잠수 자리에서 시작해 로비를 거쳐 돌아온 묶음: 할 일 없음", Triple(round.kinds, round.here, round.sends.size), Triple(emptyList<Todo>(), AFK, 2))
    same("그 뒤 로비로 옮겨지면 돌아감 (로비를 거치는 묶음)", round.go(LOBBY).wait(60).let { it.kinds to it.here }, back to AFK)
    val round2 = Trip(LOBBY).settled().apply { bundle = viaLobby }.rejoin(AFK).wait(600)
    same("재접속해도 같음 (로비를 거치는 묶음)", round2.kinds to round2.here, emptyList<Todo>() to AFK)
    same("재접속한 뒤에도 로비로 옮겨지면 돌아감 (로비를 거치는 묶음)", round2.go(LOBBY).wait(60).let { it.kinds to it.here }, back to AFK)
    val half = Trip(LOBBY).settled().apply { bundle = listOf(viaLobby[0], { null }) }.go(LIMBO).wait(60)
    same("앞의 명령어가 로비로만 데려가고 뒤의 것이 안 먹으면 아직 돌아간 것이 아님", half.here to half.r.out, LOBBY to true)
    same("켜지면 들어감 (로비를 거치는 묶음)", half.apply { bundle = viaLobby }.wait(600).let { it.here to it.r.out }, AFK to false)
    val stuck = Trip(AFK).apply { bundle = viaLobby }.join(AFK).wait(600).apply { bundle = listOf(viaLobby[0], { null }) }.rejoin(AFK).wait(600).apply { bundle = viaLobby }.rejoin(LOBBY).wait(600).go(LOBBY).wait(600)
    same("재접속해서 로비로만 나가고 뒤의 것이 안 먹었어도 잠수 자리를 로비로 알지 않음", Triple(stuck.kinds, stuck.here, stuck.r.out), Triple(back, AFK, false))
    val stuck2 = Trip(LOBBY).settled().apply { bundle = listOf(viaLobby[0], { null }) }.rejoin(AFK).wait(600).go(LOBBY.copy(seed = 9)).wait(600).apply { bundle = viaLobby }.wait(1200).go(LOBBY).wait(600)
    same("그동안 다른 로비로 옮겨져도 같음", stuck2.here to stuck2.r.out, AFK to false)
    val tail = Trip(LOBBY).settled().apply { bundle = listOf({ if (it == LOBBY) AFK else null }, { null }) }.rejoin(LOBBY).wait(8).go(LOBBY).wait(60)
    same("잠수 자리에서 보낸 마지막 명령어 직후에 로비로 튕김", tail.kinds to tail.here, back to AFK)

    val two = listOf<(Place) -> Place?>({ if (it != AFK) AFK else null }, { null })
    val unlucky = Trip(LOBBY).apply { bundle = two }.join(LOBBY).wait(8).go(LOBBY).wait(600).rejoin(LOBBY).wait(600).go(LOBBY).wait(600)
    same("처음 시작하자마자 튕겨 로비에 머물렀어도 재접속하면 잠수 자리를 바로 앎", Triple(unlucky.kinds, unlucky.here, unlucky.r.out), Triple(back, AFK, false))
    val hasty = Trip(LOBBY).apply { bundle = two }.join(LOBBY).wait(8).act(canMove = true).go(FARM).wait(600).rejoin(LOBBY).wait(1200)
    same("들어가자마자 직접 다른 곳으로 가도 잠수 자리를 로비로 알지 않음", Triple(hasty.kinds, hasty.here, hasty.r.out), Triple(emptyList<Todo>(), AFK, false))
    val farmer = Trip(LOBBY).apply { bundle = two }.join(LOBBY).wait(600).act(canMove = true).go(FARM).wait(600).go(LOBBY).wait(600)
    same("직접 간 곳에서 로비로 옮겨져도 잠수 자리를 로비로 알지 않음", Triple(farmer.kinds, farmer.here, farmer.r.out), Triple(back, AFK, false))
    val swings = Trip(LOBBY).apply { bundle = two }.join(LOBBY).wait(600).apply { repeat(3) { go(LIMBO).wait(1.5).go(AFK).wait(60) } }.go(LIMBO).wait(60).rejoin(LOBBY).wait(600)
    same("서버가 세 번 되돌려 주고 네 번째에 그만둬도 같음", Triple(swings.kinds, swings.here, swings.r.out), Triple(emptyList<Todo>(), AFK, false))

    // ---- 잘못 안 것은 저절로 끝나고, 다음에 정말 내보내진 것을 앎
    val long = Trip(LOBBY) { if (it == LOBBY) QUEUE else null }.join(LOBBY).wait(400).go(AFK)
    same("처음부터 대기열이 5분을 넘음: 들어간 뒤 헛되이 보내는 것은 열 몇 번에서 끝", long.wait(7200).let { (it.sends.size <= 14) to it.r.out }, true to false)
    same("그 뒤 로비로 옮겨지면 돌아감 (긴 대기열)", long.apply { server = { AFK } }.go(LOBBY).wait(60).here, AFK)
    val soon = Trip(LOBBY) { if (it == LOBBY) QUEUE else null }.join(LOBBY).wait(400).go(AFK).wait(600).apply { server = { AFK } }.go(LOBBY).wait(60)
    same("헛되이 보내는 동안 로비로 옮겨져도 돌아감", soon.here to soon.r.out, AFK to false)
    val night = Trip(LOBBY).settled().apply { server = { if (it == LOBBY) QUEUE else null } }.go(LOBBY).wait(420).go(AFK).wait(3600)
    same("돌아갈 때 대기열이 5분을 넘어도 잠수 자리에 닿은 것을 앎", Triple(night.kinds, night.sends.size, night.here), Triple(back, 1, AFK))
    val other = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK.copy(seed = 22)).wait(7200)
    same("재접속하니 새로 만든 잠수 월드: 열 몇 번에서 끝", (other.sends.size <= 14) to other.r.out, true to false)
    val other2 = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK.copy(seed = 22)).wait(7200).rejoin(LIMBO).wait(1800)
    same("재접속하면 헛되이 보낸 것도 처음부터 셈", other2.r.out, true)
    same("그 뒤 로비로 옮겨지면 돌아감 (새로 만든 잠수 월드)", other.apply { server = { AFK } }.go(LOBBY).wait(60).here, AFK)
    same("명령어가 다시 옮겨 주었으면 헛되이 보낸 것은 처음부터 셈", other.wait(600).apply { server = { null } }.go(LIMBO).wait(1800).r.out, true)
    val maps = Trip(LOBBY).settled().apply { server = { null }; repeat(16) { go(FARM.copy(seed = 100L + it)).wait(25 * 60) } }
    same("월드를 25분마다 바꾸는 서버: 처음 열 몇 번 뒤로는 바뀔 때 한 번만", (maps.sends.size <= 13 + 16) to maps.r.out, true to false)
    same("그 뒤 로비로 옮겨지면 돌아감 (월드를 바꾸는 서버)", maps.apply { server = { AFK } }.go(LOBBY).wait(60).here, AFK)
    val wait6 = Trip(LOBBY).join(LOBBY).wait(400).go(AFK).wait(7200).apply { server = { AFK } }.go(LOBBY).wait(60)
    same("로비에서 6분 기다렸다 들어간 뒤에도 로비로 옮겨지면 돌아감", wait6.here, AFK)

    // ---- 돌아가는 중에는 잠수 자리에 닿아야 끝
    val lobby2 = LOBBY.copy(seed = 9)
    val hop = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(600).go(lobby2).wait(60).apply { server = { AFK } }.wait(600)
    same("잠수 서버가 꺼져 있는 동안 다른 로비로 옮겨져도 계속 돌아감", hop.here to hop.r.out, AFK to false)
    same("옮겨진 로비에서는 접속했을 때처럼 처음부터", hop.kinds.count { it == Todo.RETURN }, 2)
    val limbo = Trip(LOBBY).settled().apply { server = { null } }.go(LIMBO).wait(30).go(LOBBY).wait(60).apply { server = { AFK } }.wait(600)
    same("대기 공간에 잠시 있다가 로비로 옮겨져도 계속 돌아감", limbo.here to limbo.r.out, AFK to false)
    val hop2 = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(2).go(lobby2).wait(60)
    same("첫 명령어를 보내기 전에 다른 로비로 옮겨지면 거기서 보내고, 그다음은 다시 보내기", hop2.kinds to hop2.sends, listOf(Todo.RETURN, Todo.RETRY) to listOf(4, 44))
    val pair = Trip(LOBBY).apply { bundle = listOf({ if (it != AFK) AFK else null }, { null }) }.join(LOBBY).wait(7200).go(LIMBO).wait(2).go(LOBBY).wait(600).go(LOBBY).wait(600)
    same("명령어가 둘이고 대기 공간을 스쳐 로비로 가도 잠수 자리를 로비로 알지 않음", pair.kinds to pair.here, listOf(Todo.RETURN, Todo.RETURN) to AFK)
    val toQueue: (Place) -> Place? = { if (it == LOBBY) QUEUE else null }
    val cutInQueue = Trip(LOBBY).settled().apply { server = toQueue }.go(LOBBY).wait(60).rejoin(LOBBY).wait(420).go(AFK).wait(3600)
    same("대기열에서 끊겼다가 다시 줄을 서도 잠수 자리에 닿은 것을 앎", Triple(cutInQueue.kinds, cutInQueue.sends.size, cutInQueue.here), Triple(emptyList<Todo>(), 1, AFK))
    val queueDied = Trip(LOBBY).settled().apply { server = toQueue }.go(LOBBY).wait(60).go(LOBBY).wait(420).go(AFK).wait(3600)
    same("대기열 서버에서 튕겨 다시 줄을 서도 같음", queueDied.kinds to queueDied.sends.size, listOf(Todo.RETURN, Todo.RETURN) to 2)
    val twice = Trip(LOBBY).settled().go(LOBBY).wait(120).go(lobby2).wait(60)
    same("돌아온 지 2분 만에 다른 로비로 튕겨도 앎", twice.kinds to twice.here, listOf(Todo.RETURN, Todo.RETURN) to AFK)
    val lined = Trip(LOBBY).settled().apply { server = toQueue }.go(LOBBY).wait(60).go(AFK).wait(120).apply { server = { AFK } }.go(lobby2).wait(60)
    same("대기열을 거쳐 돌아온 지 2분 만에 다른 로비로 튕겨도 앎", lined.kinds to lined.here, listOf(Todo.RETURN, Todo.RETURN) to AFK)

    // ---- 서버가 일부러 옮긴 것
    val wild = Place("minecraft:wild", 7, 900.5, 64.0, 0.5)
    val idle = Trip(LOBBY) { wild }.join(LOBBY).wait(1800).apply { repeat(5) { if (here == wild) go(AFK); wait(1800) } }
    same("가만히 있는 사람을 서버가 자기 잠수 월드로 자꾸 모으면 네 번째부터 거기서 잠수", idle.kinds to idle.here, listOf(Todo.RETURN, Todo.RETURN, Todo.RETURN, Todo.KICKED_TOO_OFTEN) to AFK)
    same("거기서 로비로 옮겨지면 돌아감", idle.go(LOBBY).wait(60).let { it.kinds.last() to it.here }, Todo.RETURN to wild)
    same("그 잠수 월드로 또 옮겨지면 조용히 거기서", idle.go(AFK).wait(600).let { it.kinds.size to it.here }, 5 to AFK)
    val visit = Trip(LOBBY).settled().act(canMove = true).go(LOBBY).wait(600).go(AFK).wait(600)
    same("직접 로비에 가 있는데 서버가 잠수 자리로 데려가면 할 일 없음", visit.kinds to visit.here, emptyList<Todo>() to AFK)
    val rare = Trip(LOBBY) { wild }.join(LOBBY).wait(1800).apply { repeat(6) { go(AFK).wait(150 * 60) } }
    same("두 시간 반에 한 번이면 계속 돌아감", rare.kinds to rare.here, List(6) { Todo.RETURN } to wild)
    val event = Trip(LOBBY).settled().act(canMove = true).wait(60).go(FARM).wait(600)
    same("직접 신청한 것이 1분 뒤에 시작해도 직접 간 것", event.kinds to event.here, emptyList<Todo>() to FARM)
    val joinedEvent = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK).wait(5).act(canMove = true).wait(60).go(FARM).wait(60)
    same("재접속하자마자 신청한 것이 1분 뒤에 시작해도 직접 간 것", joinedEvent.kinds to joinedEvent.here, emptyList<Todo>() to FARM)
    val before = Trip(LOBBY).settled().rejoin(LOBBY).wait(1).act(canMove = true).wait(60).go(LIMBO).wait(60)
    same("자동 명령어가 옮겨 준 뒤에는 그 전에 시킨 일로 보지 않음", before.kinds to before.here, back to AFK)
    same("6분 뒤면 아님", Trip(LOBBY).settled().act(canMove = true).wait(360).go(FARM).wait(60).kinds, back)
    same("1분 전에 명령어를 쳤어도 로비로 옮겨지면 돌아감", Trip(LOBBY).settled().act(canMove = true).wait(60).go(LOBBY).wait(60).kinds, back)
    same("걸은 것은 15초까지만", Trip(LOBBY).settled().walk().wait(60).go(FARM).wait(60).kinds, back)

    // ---- 들어가자마자 튕기는 서버 (켜지는 중)
    fun boots(upAfter: Int, stay: Double) = Trip(LOBBY).settled().apply {
        val up = now + upAfter
        var out: Double? = null
        server = { p -> if (p == AFK) null else { if (now < up) out = now + stay; AFK } }
        go(LOBBY)
        repeat(1200) { wait(0.5); if (out.let { it != null && now >= it }) { out = null; if (here == AFK) go(LOBBY) } }
    }
    same("켜지는 30초 동안 들여보냈다가 2초 만에 내보내는 서버", boots(30, 2.0).let { it.here to (Todo.KICKED_TOO_OFTEN in it.kinds) }, AFK to false)
    same("1분 동안 5초 만에 내보내는 서버", boots(60, 5.0).let { it.here to (Todo.KICKED_TOO_OFTEN in it.kinds) }, AFK to false)
    val never = boots(100_000, 3.0)
    same("늘 3초 만에 내보내면 천천히 세 번 해 보고 멈춤", Triple(never.kinds, never.sends, never.here), Triple(listOf(Todo.RETURN, Todo.RETURN, Todo.RETURN, Todo.KICKED_TOO_OFTEN), listOf(4, 40, 106), LOBBY))

    // ---- 잠수 자리에서 보낸 명령어
    val there = Trip(LOBBY).settled().apply { server = { null } }.typed().wait(120).apply { server = { AFK } }.go(LOBBY).wait(60)
    same("잠수 자리에서 그 명령어를 쳐 본 지 2분 만에 로비로 옮겨져도 앎", there.kinds to there.here, back to AFK)
    val early = Trip(LOBBY).settled().apply { server = { null } }.rejoin(AFK).wait(8).apply { server = { AFK } }.go(LOBBY).wait(60)
    same("재접속하니 바로 잠수 자리인데 명령어를 보낸 지 5초 만에 로비로 옮겨짐", early.here, AFK)

    // ---- 잠수 자리에서 보내면 나가는 명령어 (/잠수 로 들어가고 /잠수 로 나옴), 직접 친 명령어
    val toggle: (Place) -> Place? = { if (it == AFK) LOBBY else AFK }
    val flip = Trip(LOBBY).settled().apply { server = toggle }.rejoin(AFK).wait(600)
    same("재접속하니 잠수 자리인데 명령어가 로비로 내보냄: 다시 보내 들어감", flip.kinds to flip.here, listOf(Todo.WAITING, Todo.RETRY) to AFK)
    val flipOut = Trip(LOBBY).settled().apply { server = toggle }.typed().wait(600)
    same("직접 쳐서 로비로 나간 것은 그대로", flipOut.kinds to flipOut.here, emptyList<Todo>() to LOBBY)
    same("직접 쳐서 다시 들어간 뒤 로비로 옮겨지면 돌아감", flipOut.typed().wait(600).go(LOBBY).wait(600).let { it.kinds to it.here }, back to AFK)
    val flipIn = Trip(AFK, toggle).join(AFK).wait(120).typed().wait(600).go(FARM).wait(600)
    same("처음에 명령어로 나가게 되어 직접 쳐서 들어간 곳은 로비가 아님", Triple(flipIn.kinds, flipIn.here, flipIn.r.out), Triple(back, AFK, false))
    val elsewhere = Trip(LOBBY).settled().apply { server = { lobby2 } }.typed().wait(600).apply { server = { AFK } }.go(LOBBY).wait(600)
    same("직접 쳐서 간 곳에서 로비로 옮겨져도 잠수 자리를 로비로 알지 않음", Triple(elsewhere.kinds, elsewhere.here, elsewhere.r.out), Triple(back, AFK, false))

    // ---- 이름도 지문도 모르는 서버 (1.14 이하: ViaVersion 이 채운 값)
    val old = Place("minecraft:overworld", 0, 0.5, 64.0, 0.5)
    val oldAfk = old.copy(x = 100.5)
    val legacy = Trip(old) { oldAfk }.join(old).wait(7200).go(old).wait(60)
    same("좌표로 앎: 로비로 옮겨지면 돌아감", legacy.kinds to legacy.here, back to oldAfk)
    same("좌표로 앎: 재접속하고 안 옮겨지면 다시", legacy.apply { server = { null } }.rejoin(old).wait(20).kinds, listOf(Todo.WAITING))
    val corner = oldAfk.by(20.0)
    fun parked() = Trip(old) { oldAfk }.join(old).wait(600).apply { here = corner; server = { null } }
    same("좌표로 앎: 걸어가 있던 자리에서 끊겼다가 그 자리로 들어가면 할 일 없음", parked().rejoin(corner).wait(60).kinds, emptyList())
    same("좌표로 앎: 걸어가 있던 자리로 서버가 되돌려 주면 끝", parked().go(old).wait(20).go(corner).wait(600).r.out, false)
    val backThenWalked = Trip(old) { oldAfk }.join(old).wait(600).go(old).wait(60).apply { here = corner; server = { null } }
    same("좌표로 앎: 내보내졌다 돌아온 뒤에 걸어간 자리도 잠수 자리", backThenWalked.rejoin(corner).wait(60).kinds, emptyList())
    // 잠수 월드로 바로 들어갔고, 명령어가 같은 월드 안에서 잠수 자리로 텔레포트해 준다 (RESPAWN 없음)
    val inside = Trip(old) { oldAfk }.join(old).wait(60).rejoin(oldAfk.by(30.0)).apply { server = { here = oldAfk; null } }.wait(600)
    same("같은 월드 안에서 텔레포트된 것도 옮겨진 것 (재접속)", inside.kinds, emptyList())

    val hopping = Trip(old).apply { server = { here = oldAfk; null } }.join(old).wait(60)
    val strayed = hopping.apply { here = oldAfk.by(20.0) }.act(canMove = true).wait(60).rejoin(old).wait(600)
    same("같은 월드 안에서만 옮겨 주는 서버: 걸어 다니다 끊겼어도 잠수 자리를 앎", strayed.kinds to strayed.here, emptyList<Todo>() to oldAfk)
    same("재접속했는데 안 옮겨 주면 다시 (같은 월드 안)", strayed.apply { server = { null } }.rejoin(old).wait(20).kinds, listOf(Todo.WAITING))

    // ---- 스폰 월드 안에 잠수 구역이 있는 서버: 농장에서 죽어 스폰으로
    val zone = LOBBY.by(60.0)
    val spawn = Trip(zone).join(zone).wait(60).act(canMove = true).go(FARM).wait(3600).apply { server = { here = zone; null } }.go(LOBBY, died = true).wait(600)
    same("명령어가 같은 월드 안에서 텔레포트해 주면 거기서 끝", spawn.kinds to spawn.here, back to zone)
    val spawn2 = Trip(zone).join(zone).wait(60).act(canMove = true).go(FARM).wait(60).go(LOBBY, died = true).wait(1000).apply { server = { here = zone; null } }.wait(600).apply { server = { null } }
    same("텔레포트해 준 뒤에는 헛되이 보낸 것을 처음부터 셈", spawn2.go(FARM).wait(1900).r.out, true)
    val strolled = Trip(LOBBY).settled().apply { server = { null } }.go(LOBBY).wait(8).apply { here = LOBBY.by(20.0) }.act(canMove = true).wait(600)
    same("사용자가 로비를 걸어 다닌 것은 텔레포트가 아님", strolled.kinds.take(2), listOf(Todo.RETURN, Todo.RETRY))
    return c.done()
}

/**
 * 접속은 그대로인데 서버가 로비로 옮기는 것(`harness lobby <포트> [버전]`, 시험 서버 장면 `lobby`).
 * 앞부분 = 엔진의 연결 하나가 옮겨진 것을 알리는지, 뒷부분 = 잠수가 자동 명령어로 돌아가는지.
 */
fun lobbyTest(port: Int, version: String): Boolean {
    val c = Checks("lobby")
    leaving(c, port, version)
    returning(c, port, version)
    return c.done()
}

/** 장면을 정하는 닉네임([role], lobby.js 머리말)으로 잠수 하나를 돌린다 */
private class Afk(port: Int, role: String, commands: List<String> = listOf("/잠수 이동"), delay: Int = 1, interval: Int = 1, walk: Boolean = false) {
    val lines = Lines()
    val session = AfkSession(File("$TMP/data"),
        SessionConfig("127.0.0.1:$port", joinCommands = commands, joinCommandDelaySec = delay, joinCommandIntervalSec = interval, walkOnJoin = walk),
        { JoinCredentials.offline(role) }, lines, log = CoreLog { _, _, _ -> }, dns = null).also { it.start() }
    /** 서버가 받은 명령어와 그때 있던 곳 */
    val sent get() = lines.got.filter { it.startsWith("CMD ") }.map { it.removePrefix("CMD ") }
    val here get() = session.liveConnection?.place?.let(::spot)
    fun count(text: String) = lines.got.count { it.contains(text) }
}

private fun returning(c: Checks, port: Int, version: String) {
    val go = "/잠수 이동 @lobby"
    fun same(name: String, actual: Any?, expected: Any?) = c.check(if (actual == expected) name else "$name — 기대 $expected, 실제 $actual", actual == expected)
    val t0 = System.currentTimeMillis()
    /** 시작하고 [sec] 초가 될 때까지 */
    fun until(sec: Int) = Thread.sleep((t0 + sec * 1000 - System.currentTimeMillis()).coerceAtLeast(0))

    val world = Afk(port, "World")
    val proxy = Afk(port, "Proxy")
    val all = arrayListOf(world, proxy)
    if (version != "1.21.4") {
        until(22)
        same("로비로 옮겨지면 명령어를 다시 보내 돌아감 (월드)", world.sent to world.here, listOf(go, go) to "afk")
        same("로비로 옮겨지면 명령어를 다시 보내 돌아감 (프록시)", proxy.sent to proxy.here, listOf(go, go) to "afk")
        all.forEach { it.session.shutdown() }
        return
    }
    val walk = Afk(port, "World2", delay = 3, walk = true)
    val down = Afk(port, "Down")
    val kick = Afk(port, "Kick")
    val quick = Afk(port, "Quick", listOf("/잠수 이동", "/afk"), interval = 3)
    val skin = Afk(port, "Skin")
    val own = Afk(port, "Own")
    val login = Afk(port, "Login", listOf("/login pw", "/잠수 이동"))
    val again = Afk(port, "Again")
    val relog = Afk(port, "Relog", listOf("/login pw", "/잠수 이동"))
    val undone = Afk(port, "Back", delay = 3)
    // 옮기기는 모두 "go lobby" 라는 그냥 채팅으로 시킨다 — 그 앞에 사용자가 한 일만 다르다
    val acts: List<Triple<String, Boolean, (AfkSession) -> Unit>> = listOf(
        Triple("걷기", true) { it.setStick(0f, 1f); Thread.sleep(200); it.setStick(0f, 0f) },
        Triple("메뉴 누르기", true) { it.clickMenu(0) },
        Triple("아이템 사용", true) { it.useItem(36) },
        Triple("문 우클릭", true) { it.useDoor() },
        Triple("NPC 누르기", true) { it.useNpc(1) {} },
        Triple("아이템 버리기", false) { it.dropItem(36, false) },
        Triple("그냥 채팅", false) {},
    )
    val hands = acts.indices.map { Afk(port, "Hand${it + 2}") }
    val none = Afk(port, "Hand9", listOf("/login pw", "안녕하세요")) // 돌아갈 명령어가 없음
    all += listOf(walk, down, kick, quick, skin, own, login, again, relog, undone, none) + hands
    until(5)
    same("직접 치기 전에는 잠수 자리", own.here, "afk")
    own.session.sendChat("/로비")
    acts.forEachIndexed { i, (_, _, act) -> act(hands[i].session); hands[i].session.sendChat("go lobby respawn") }
    none.session.sendChat("go afk respawn")
    until(30)
    same("로비로 옮겨지면 명령어를 다시 보내 돌아감 (월드)", world.sent to world.here, listOf(go, go) to "afk")
    same("그때 한 번 알림", world.count("다른 곳으로 옮겨졌습니다"), 1)
    same("로비로 옮겨지면 명령어를 다시 보내 돌아감 (프록시)", proxy.sent to proxy.here, listOf(go, go) to "afk")
    same("돌아갈 때도 명령어 전에 한두 걸음", walk.count("한두 걸음") to walk.here, 2 to "afk")
    same("앞 묶음의 남은 명령어는 보내지 않음", quick.sent to quick.here, listOf(go, go, "/afk @afk") to "afk")
    same("같은 자리 RESPAWN·죽고 같은 월드: 안 보냄", skin.sent to skin.here, listOf(go) to "afk+40")
    same("직접 친 명령어로 간 곳에서는 안 보냄", own.sent to own.here, listOf(go, "/로비 @afk") to "lobby")
    acts.forEachIndexed { i, (name, moves, _) ->
        same("$name 뒤에 옮겨짐: ${if (moves) "직접 간 것" else "내보내진 것"}", hands[i].sent to hands[i].here, if (moves) listOf(go) to "lobby" else listOf(go, go) to "afk")
    }
    same("첫 명령어를 보내기 전에 서버가 되돌려 주면 안 보냄", undone.sent to undone.here, listOf(go) to "afk")
    same("돌아갈 명령어가 없으면 아무것도 안 함", Triple(none.sent, none.here, none.count("옮겨졌습니다")), Triple(listOf("/login pw @lobby"), "afk", 0))
    same("돌아갈 때 비밀번호 명령어는 안 보냄", login.sent to login.here, listOf("/login pw @auth", go, go) to "afk")
    until(62)
    same("잠수 서버가 꺼져 있으면 켜질 때까지 다시", down.sent to down.here, listOf(go, go, go) to "afk")
    same("재접속했는데 못 갔으면 알리고 다시", Triple(again.sent, again.here, again.count("아직 돌아가지 못했습니다")), Triple(listOf(go, go, go), "afk", 1))
    same("로그인 서버를 거쳐 재접속해도 같음", Triple(relog.sent, relog.here, relog.count("아직 돌아가지 못했습니다")), Triple(listOf("/login pw @auth", go, "/login pw @auth", go, go), "afk", 1))
    same("그 뒤로는 조용함", listOf(world, proxy, login).map { it.sent.size }, listOf(2, 2, 3))
    until(125) // 들어가자마자 내보내는 서버는 30초·1분 간격으로 천천히 해 본다
    same("네 번째로 내보내지면 그만두고 알림", Triple(kick.sent, kick.here, kick.count("더 돌아가지 않습니다")), Triple(listOf(go, go, go, go), "lobby", 1))
    all.forEach { it.session.shutdown() }
}

private fun leaving(c: Checks, port: Int, version: String) {
    class Moved(val from: Place, val to: Place, val died: Boolean) {
        override fun toString() = "${spot(from)}>${spot(to)}${if (died) " 죽음" else ""}"
    }
    val seeds = version != "1.12.2" && version != "1.8.8"
    val moves = CopyOnWriteArrayList<Moved>()
    val chat = CopyOnWriteArrayList<String>()
    val events = object : ConnectionEvents {
        override fun onJoined() {}
        override fun onChat(text: ChatText, system: Boolean) { chat += text.plain }
        override fun onInfo(message: String) {}
        override fun onClosed(reason: CloseReason) { chat += "끊김"; println("        끊긴 까닭 $reason") }
        override fun onMoved(from: Place, to: Place, died: Boolean) { moves += Moved(from, to, died) }
    }
    ViaSetup.init(File("$TMP/data/via"))
    val v = ViaSetup.versionByName(version)!!
    ViaSetup.prepare(v)
    val conn = McConnection(ResolvedTarget("127.0.0.1", port, "127.0.0.1", port), v, JoinCredentials.offline("Hand"), events, CoreLog { l, m, t -> println("        [$l] $m ${t ?: ""}"); t?.printStackTrace() })
    c.check("들어가기 전에는 자리를 모름", conn.place == null)
    conn.connect()
    c.check("들어감", waitFor(10_000) { "READY" in chat })
    /** 한 일 뒤에 온 알림들 */
    fun after(cmd: String): String {
        val n = moves.size
        conn.sendChat(cmd)
        waitFor(3_000) { moves.size > n }
        Thread.sleep(400) // 두 번 알리지 않는지
        return moves.drop(n).joinToString()
    }
    fun same(name: String, actual: Any?, expected: Any?) = c.check(if (actual == expected) name else "$name — 기대 $expected, 실제 $actual", actual == expected)

    same("처음 들어간 것은 알리지 않음, 자리는 앎", moves.size to conn.place?.let(::spot), 0 to "lobby")
    same("월드가 바뀜 (RESPAWN)", after("go afk respawn"), "lobby>afk")
    same("떠난 자리와 새 자리의 시드 지문", moves.lastOrNull()?.let { it.from.seed to it.to.seed }, if (seeds) 1L to 2L else 0L to 0L)
    same("옮겨진 뒤의 자리", conn.place?.let(::spot), "afk")
    same("RESPAWN 이 두 번 이어져도 한 번 (번지코드)", after("go lobby double"), "afk>lobby")
    same("서버가 바뀜 (LOGIN 다시)", after("go afk login"), "lobby>afk")
    if (version == "1.21.4") {
        same("서버가 바뀜 (설정 단계를 거침)", after("go lobby config"), "afk>lobby")
        same("설정 단계를 거친 뒤에도 앎", after("go afk respawn"), "lobby>afk")
    }
    same("같은 자리로 온 RESPAWN 도 그대로 알림", after("skin"), "afk>afk")
    same("죽어서 되살아남", after("die lobby"), "afk>lobby 죽음")
    same("그 뒤로 옮겨진 것은 죽은 것이 아님", after("go farm respawn"), "lobby>farm")

    same("걷지 않았으면 걸은 때도 없음", conn.walkedAt, null)
    conn.movementInput = 1 // 접속 직후 한두 걸음이 쓰는 방향 비트
    Thread.sleep(300)
    conn.movementInput = 0
    Thread.sleep(200)
    same("접속 직후의 한두 걸음은 걸은 것이 아님", conn.walkedAt, null)
    val t0 = System.nanoTime() / 1_000_000
    conn.setStick(0f, 1f)
    Thread.sleep(300)
    conn.setStick(0f, 0f)
    val walked = conn.walkedAt
    c.check("조이스틱으로 걸은 때를 적음", walked != null && walked - t0 in 0..400)
    conn.movementInput = 16
    Thread.sleep(200)
    conn.movementInput = 0
    c.check("점프도", (conn.walkedAt ?: 0) > (walked ?: 0))
    c.check("끝까지 접속 유지", "끊김" !in chat)
    conn.disconnect()
    waitFor(3_000) { "끊김" in chat }
}

/** 장면 `lobby` 의 어느 곳인지 (1.12.2 는 이름을 모르므로 좌표로) */
private fun spot(p: Place): String = when (Math.round(p.x - 0.5).toInt()) { 0 -> "lobby"; 100 -> "afk"; 140 -> "afk+40"; 200 -> "queue"; 300 -> "auth"; 400 -> "farm"; else -> "(${p.x})" } +
    if (p.seed == 0L || p.world == "minecraft:" + listOf("", "lobby", "afk", "queue", "farm", "auth").getOrNull(p.seed.toInt())) "" else "?${p.world}"
