import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.jamsuham.cloud.ChatLogs
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.DataStore
import kr.jamsuham.cloud.DoorReply
import kr.jamsuham.cloud.Keys
import kr.jamsuham.cloud.LaunchHooks
import kr.jamsuham.cloud.LaunchRequest
import kr.jamsuham.cloud.Ledger
import kr.jamsuham.cloud.License
import kr.jamsuham.cloud.LinkResult
import kr.jamsuham.cloud.MapReply
import kr.jamsuham.cloud.MemberRec
import kr.jamsuham.cloud.Members
import kr.jamsuham.cloud.MotionFeed
import kr.jamsuham.cloud.MsAuth
import kr.jamsuham.cloud.Premium
import kr.jamsuham.cloud.PutResult
import kr.jamsuham.cloud.RunHandle
import kr.jamsuham.cloud.Runner
import kr.jamsuham.cloud.Scheduler
import kr.jamsuham.cloud.SessionBox
import kr.jamsuham.cloud.SessionManager
import kr.jamsuham.cloud.StartResult
import kr.jamsuham.cloud.Subscriber
import kr.jamsuham.cloud.Vault
import kr.jamsuham.cloud.isActive
import kr.jamsuham.cloud.link.Hello
import kr.jamsuham.cloud.link.LinkCrypto
import kr.jamsuham.cloud.link.LinkHandler
import kr.jamsuham.cloud.link.LinkNet
import kr.jamsuham.cloud.link.LinkPeer
import kr.jamsuham.cloud.link.MasterLink
import kr.jamsuham.cloud.link.Worker
import kr.jamsuham.cloud.link.WorkerConfig
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.MenuItem
import kr.jamsuham.core.PlayerInfo
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.Traffic
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.MapGrid
import kr.jamsuham.core.cloud.MapPlayer
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.Moved
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.json
import kr.jamsuham.core.cloud.tapePiece
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.TapeFrame
import java.io.File
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

// 클라우드 멀티 노드: 프로세스를 띄우지 않고 본 서버(SessionManager)·접속용 서버(Worker)의 판단만 빠르게 확인한다.
// 실행: harness nodeunit   (마인크래프트 서버·클라우드 서버 불필요, 약 30초)

/** 시키는 대로 기록만 하는 가짜 실행기. 엔진처럼, 접속 전인 잠수를 끊으면 그 자리에서 "끊었습니다" 를 알린다 */
class FakeRunner(override val id: String, override val capacity: Int = 100, override val remote: Boolean = true) : Runner {
    inner class Run(val req: LaunchRequest, val events: SessionListener, val hooks: LaunchHooks) : RunHandle {
        @Volatile var stops = 0
        @Volatile var shutdowns = 0

        /** false = 끊으라는 말이 닿지 않는 상황 (연결이 죽은 접속용 서버) */
        @Volatile var delivers = true

        private fun stopped() {
            if (delivers) events.onStatus(SessionStatus(SessionState.STOPPED, "연결을 끊었습니다"))
        }

        override fun stop() {
            stops++
            stopped()
        }

        override fun shutdown() {
            shutdowns++
            stopped()
        }
        val sent = CopyOnWriteArrayList<String>()
        override fun sendChat(text: String): Boolean { sent += text; return true }
        override fun setStick(east: Float, south: Float) {}
        override fun setMovement(mask: Int) {}
        override fun clickMenu(slot: Int) = true
        override fun closeMenu() {}
        override fun openServerMenu() = true
        override fun requestSuggestions(text: String, callback: (CommandSuggestions?) -> Unit) = false

        // 조작 (3.1.0): 받은 것을 기록한다
        val sneaks = CopyOnWriteArrayList<Boolean>()
        val uses = CopyOnWriteArrayList<Int>()
        val drops = CopyOnWriteArrayList<Pair<Int, Boolean>>()
        @Volatile var aim: String? = null
        @Volatile var reply: DoorReply? = DoorReply("SENT")
        @Volatile var doorCalls = 0
        override fun setSneak(on: Boolean) { sneaks += on }
        @Volatile var aimCalls = 0
        override fun doorAim(): String? { aimCalls++; return aim }
        val doorSpots = CopyOnWriteArrayList<TapeSpot?>()
        override fun useDoor(after: TapeSpot?, callback: (DoorReply?) -> Unit): Boolean {
            doorCalls++
            doorSpots += after
            callback(reply)
            return true
        }
        override fun useItem(slot: Int): Boolean { uses += slot; return true }

        // NPC (3.14.0): 누를 것과, 받은 누르기(번호·차례)에 정해 둔 답 ([npcSilent] 면 답하지 않음 — 이 소식을 모르는 예전 접속용 서버)
        @Volatile var npc: NpcRef? = null
        @Volatile var npcReply: String? = "SENT"
        @Volatile var npcSilent = false
        val npcPresses = CopyOnWriteArrayList<Pair<Int, TapeSpot?>>()
        override fun npcAim(): NpcRef? = npc
        override fun useNpc(id: Int, after: TapeSpot?, callback: (String?) -> Unit): Boolean {
            npcPresses += id to after
            if (!npcSilent) callback(npcReply)
            return true
        }
        // 서버 창의 그림 (3.16.0): 받은 누르기(창·차례·번호)에 정해 둔 답
        @Volatile var windowReply: String? = "sent"
        @Volatile var windowSilent = false
        val windowPresses = CopyOnWriteArrayList<Triple<Int, Int, Int>>()
        override fun pressWindow(id: Int, rev: Int, k: Int, callback: (String?) -> Unit): Boolean {
            windowPresses += Triple(id, rev, k)
            if (!windowSilent) callback(windowReply)
            return true
        }
        override fun dropItem(slot: Int, all: Boolean): Boolean { drops += slot to all; return true }
        override fun traffic(): Traffic? = null
        @Volatile var pos: Wire.Pos? = null
        override fun position(): Wire.Pos? = pos

        // 입력 녹음 (3.7.0): 받은 조각을 기록한다
        val pieces = CopyOnWriteArrayList<TapePiece>()
        @Volatile var tapeOpen = false
        override fun steer(piece: TapePiece): Boolean { pieces += piece; return true }
        override fun steering() = tapeOpen

        // 지도 (3.4.0): 받은 반경·key·지형 열쇠를 기록하고 정해 둔 답을 준다 ([mapSilent] 면 답하지 않음)
        val mapAsks = CopyOnWriteArrayList<Triple<Int, String?, String?>>()
        @Volatile var mapAnswer: MapView? = null
        @Volatile var mapSilent = false
        override fun mapView(radius: Int, known: String?, nearKnown: String?, callback: (MapView?) -> Unit): Boolean {
            mapAsks += Triple(radius, known, nearKnown)
            if (!mapSilent) callback(mapAnswer)
            return true
        }
        fun online() = events.onStatus(SessionStatus(SessionState.ONLINE, "접속 중", onlineSinceMs = System.currentTimeMillis()))
    }

    val runs = CopyOnWriteArrayList<Run>()

    override fun launch(req: LaunchRequest, events: SessionListener, hooks: LaunchHooks): RunHandle = Run(req, events, hooks).also { runs += it }
}

/** 모두 거절해야 하는 녹음 조각 (3.7.0). [WebApiTest] 도 같은 것을 보내 본다 */
val BAD_TAPES = listOf(
    """{"run":"a b","from":0,"f":[]}""", """{"run":"a","from":-1,"f":[]}""", """{"run":"a","from":0.5,"f":[]}""", """{"run":"a","from":0,"f":[[1,101,0,0]]}""",
    """{"run":"a","from":0,"f":[[61,0,0,0]]}""", """{"run":"a","from":0,"f":[[0,0,0,0]]}""", """{"run":"a","from":0,"f":[[1,0,0,4]]}""", """{"run":"a","from":0,"f":[[1.5,0,0,0]]}""",
    """{"run":"a","from":0,"f":5}""", """{"from":0,"f":[]}""",
    """{"run":"","from":0,"f":[]}""", """{"run":"${"a".repeat(33)}","from":0,"f":[]}""", """{"run":7,"from":0,"f":[]}""", """{"run":"a","f":[]}""", """{"run":"a","from":1e12,"f":[]}""",
    """{"run":"a","from":"0","f":[]}""", """{"run":"a","from":0}""", """{"run":"a","from":0,"f":[[1,0,0]]}""", """{"run":"a","from":0,"f":[[1,0,0,0,0]]}""", """{"run":"a","from":0,"f":[[1,"0",0,0]]}""",
    """{"run":"a","from":0,"f":[{"0":1}]}""", """{"run":"a","from":0,"f":[[1,0,0,-1]]}""", """{"run":"a","from":0,"f":[[-3,0,0,0],[4,0,0,0]]}""", """{"run":"a","from":0,"f":[[1,0,-100.5,0]]}""",
    """{"run":"a","from":0,"f":[[1,1e400,0,0]]}""", """{"run":"a","from":0,"f":[[40,0,0,0],[21,100,0,0]]}""", """{"run":"a","from":0,"f":[],"end":1}""",
    """{"run":"a","from":0,"f":[${List(61) { "[1,0,0,0]" }.joinToString(",")}]}""",
)

/** 녹음 조각·움직임 소식의 모양과, 무엇을 언제 보낼지 (3.7.0) */
private fun motionUnit(c: Checks) {
    fun obj(s: String) = JsonParser.parseString(s).asJsonObject
    val accepted = BAD_TAPES.filter { tapePiece(obj(it)) != null }
    c.check("망가진 녹음 조각은 모두 거절 $accepted", accepted.isEmpty())
    val piece = tapePiece(obj("""{"run":"w-1","from":3,"f":[[3,100,-50,1],[2,0,0,2]],"end":true}"""))
    val back = piece?.let { tapePiece(obj(it.json().toString())) }
    c.check("조각 왕복: 묶은 틱을 풀고 다시 묶음", piece != null && back != null && back.run == "w-1" && back.from == 3 && back.end && back.frames.size == 5 &&
        back.frames[2].let { it.east == 100 && it.south == -50 && it.bits == 1 } && back.frames[3].bits == 2 && piece.json() == back.json())
    val limit = tapePiece(obj("""{"run":"${"a".repeat(32)}","from":0,"f":[${List(60) { "[1,${if (it % 2 == 0) 100 else -100},0,3]" }.joinToString(",")}]}"""))
    c.check("60틱·60묶음·32글자까지는 받음, 끝 표시만 있는 조각도", limit?.frames?.size == 60 && !limit.end &&
        tapePiece(obj("""{"run":"a","from":9,"f":[],"end":true}"""))?.let { it.end && it.frames.isEmpty() } == true)

    val me = MoveState("a-1", 7, 9, 10.123456789012345, 63.99999999999999, -3.5000000000000004, 0.1 + 0.2, -0.0784, -1e-17, true, false, 123.4f)
    val m = Motion(1234, me, "k1", listOf(Moved(5, 1.25, -2.0)), listOf(8, 9))
    val mb = Motion.parse(obj(m.json().toString()))
    c.check("motion 왕복: 좌표가 한 비트도 안 바뀜", mb != null && mb.me == me && mb.nk == "k1" && mb.t == 1234L && mb.others.single().let { it.id == 5 && it.x == 1.25 && it.z == -2.0 } && mb.gone == listOf(8, 9))
    val small = Motion(5, null, null, emptyList(), emptyList()).json()
    c.check("motion: 없는 것은 JSON 에서도 뺌", small.keySet() == setOf("t"))
    c.check("motion: 숫자가 아닌 자리는 싣지 않음", !Motion(5, me.copy(x = Double.NaN), "k", emptyList(), emptyList()).json().has("me") &&
        !Motion(5, me.copy(vy = Double.POSITIVE_INFINITY), "k", emptyList(), emptyList()).json().has("me"))
    c.check("motion: 엉뚱한 모양은 null", listOf("""{}""", """{"t":"x"}""", """{"t":1,"o":[[1,2]]}""", """{"t":1,"o":[${List(501) { "[$it,0,0]" }.joinToString(",")}]}""", """{"t":1,"me":{"x":1}}""")
        .all { Motion.parse(obj(it)) == null })

    // ---- 무엇을 언제 보낼지
    fun at(id: Int, x: Double) = MapPlayer(id, "u$id", x, 0.0)
    var ps = listOf(at(1, 1.0), at(2, 2.0))
    var asked = 0
    val players = { asked++; ps }
    val feed = MotionFeed()
    c.check("보는 창이 없으면 다른 사람은 찾지도 않고 me 만", !feed.watched(0) && feed.next(0, me, null, players)?.let { it.me == me && it.others.isEmpty() } == true && asked == 0)
    feed.watch(100)
    val first = feed.next(100, me, "k", players)
    val same = feed.next(200, me, "k", players)
    c.check("달라진 것이 없으면 안 보냄", first != null && same == null && feed.next(300, me, "k", players) == null)
    ps = listOf(at(1, 1.0), at(2, 2.5))
    val second = feed.next(400, me.copy(tick = 8), "k", players) // 다른 사람은 300 에 보았다
    val third = feed.next(500, me.copy(tick = 8), "k", players)
    c.check("다른 사람은 0.2초에 한 번, 달라진 사람만", first?.others?.map { it.id } == listOf(1, 2) && second?.others?.isEmpty() == true && second.me?.tick == 8 &&
        third?.others?.map { it.id to it.x } == listOf(2 to 2.5) && third.me == null)
    val jittery = MotionFeed().apply { watch(0) }
    var walked = 0.0
    val looked = (1..20).map { it * 100L - it % 3 }.filter { now -> jittery.next(now, null, null) { listOf(at(1, walked++)) } != null }
    c.check("차례(0.1초)가 몇 ms 일찍 와도 0.2초마다 봄 (0.3초로 늘어지지 않음)", looked.size == 10 && looked.zipWithNext { a, b -> b - a }.all { it in 195..205 })
    c.check("지형 열쇠만 바뀌어도 me 를 보냄", feed.next(600, me.copy(tick = 8), "k2", players)?.let { it.me?.tick == 8 && it.nk == "k2" } == true)
    ps = listOf(at(2, 2.5))
    c.check("범위 밖으로 간 사람은 g 에", feed.next(700, me.copy(tick = 8), "k2", players)?.let { it.gone == listOf(1) && it.others.isEmpty() } == true)
    ps = listOf(MapPlayer(2, "u2", 2.504, -0.004), MapPlayer(3, "u3", 7.126, Double.NaN))
    val fine = feed.next(900, null, null, players)
    c.check("좌표는 소수 2자리, 그보다 작은 움직임은 안 보냄", fine?.others?.map { Triple(it.id, it.x, it.z) } == listOf(Triple(3, 7.13, 0.0)))
    ps = emptyList()
    val late = feed.next(3100, me, "k2", players)
    c.check("지도를 물은 지 3초가 지나면 me 만", feed.watched(3099) && !feed.watched(3100) && late?.me == me && late.others.isEmpty() && late.gone.isEmpty())
    c.check("LINK_VERSION 4", LinkCrypto.LINK_VERSION == 4)
}

/** 임시 폴더에 꾸린 본 서버의 잠수 관리부 (웹·접속용 서버 연결 없이) */
class Rig(name: String, extra: String = "") {
    private val dir = File(TMP, "nodeunit-$name").also { it.deleteRecursively(); it.mkdirs() }
    val config: Config
    val store: DataStore
    val scheduler = Scheduler()
    val sessions: SessionManager
    val chatLogs: ChatLogs
    private val auth: MsAuth
    val members: Members
    val license: License

    init {
        File(dir, "cloud.properties").writeText("premiumMode=open\nallowPrivateTargets=true\nmaxAccountsPerTarget=0\nmaxSessionsPerAccount=5\n$extra")
        config = Config(File(dir, "cloud.properties"))
        store = DataStore(config.dataDir)
        auth = MsAuth(config, store, Vault(config.dataDir))
        license = License(config, store, Premium(config), Ledger(File(config.dataDir, "ledger.jsonl")), Keys(File(config.dataDir, "keys.json")))
        chatLogs = ChatLogs(File(config.dataDir, "chatlogs"))
        sessions = SessionManager(config, store, license, auth, scheduler, chatLogs)
        members = Members(config, store, auth, sessions)
    }

    /** 같은 데이터 폴더로 본 서버의 잠수 관리부를 새로 만든다 (서버를 다시 켠 것처럼). 다 쓰면 shutdown() */
    fun reopen(): SessionManager {
        val store2 = DataStore(config.dataDir)
        val auth2 = MsAuth(config, store2, Vault(config.dataDir))
        val license2 = License(config, store2, Premium(config), Ledger(File(config.dataDir, "ledger.jsonl")), Keys(File(config.dataDir, "keys.json")))
        return SessionManager(config, store2, license2, auth2, Scheduler(), ChatLogs(File(config.dataDir, "chatlogs")))
    }

    /** 시험 회원(시험 계정 하나)을 만들고 서버 항목 하나(h1)를 넣는다 */
    fun user(name: String): MemberRec {
        val m = members.signin(auth.devProfile(name), null, true)
        sessions.putEntry(m.id, CloudEntry(id = "h1", name = "시험", address = "mc.example.org"), null)
        return m
    }

    /** 회원 [m] 에 시험 계정 [name] 을 연결한다 (다른 회원의 계정이면 옮겨 온다) */
    fun link(m: MemberRec, name: String): LinkResult = members.link(m, auth.devProfile(name), null, true)

    fun box(m: MemberRec): SessionBox = sessions.hub(m.id).boxes["h1"]!!
    fun state(m: MemberRec): SessionState = box(m).status.state

    /** "잠수 중이어야 하는 서버" 표시가 있는지 */
    fun marked(m: MemberRec): Boolean = store.servers(m.id).let { sf -> synchronized(sf) { "h1" in sf.running } }

    /** 이 회원의 서버 목록 저장이 실패하게 만든다 (임시 파일 자리에 폴더를 둔다) */
    fun breakSaving(m: MemberRec) {
        File(config.dataDir, "servers/${m.id}.json.tmp").mkdirs()
    }

    /** 접속용 서버 연결이 끊긴 것처럼 (MasterLink 가 하는 순서대로) */
    fun lose(runnerId: String, graceful: Boolean) {
        scheduler.remove(runnerId)
        sessions.runnerLost(runnerId, graceful)
    }

    fun close() = sessions.shutdown()
}

private fun throws(block: () -> Unit): Boolean = try {
    block()
    false
} catch (_: Exception) {
    true
}

fun nodeUnitTest(): Boolean {
    // 시간 값은 SessionManager 가 처음 쓰이기 전에 정해야 한다
    System.setProperty("jamsu.devLogin", "true")
    System.setProperty("jamsu.replaceDelayMs", "300")
    System.setProperty("jamsu.queueRetryMs", "500")
    System.setProperty("jamsu.queueMaxMs", "3000")
    val c = Checks("nodeunit")
    motionUnit(c)

    // ---------------- 본 서버: 끊기 요청이 닿지 않은 채 접속용 서버가 끊겼을 때 ----------------
    Rig("stop").let { r ->
        val w1 = FakeRunner("w1")
        val w2 = FakeRunner("w2")
        r.scheduler.add(w1)
        val a = r.user("Tester")
        val b = r.user("Tester_B")
        r.sessions.start(a, "h1", false)
        r.sessions.start(b, "h1", false)
        val uuidA = r.box(a).account
        val uuidB = r.box(b).account
        val runA = w1.runs.first { it.req.uuid == uuidA }
        val runB = w1.runs.first { it.req.uuid == uuidB }
        runA.online()
        runB.online()
        r.scheduler.add(w2)
        // Tester 가 끊기를 눌렀지만 접속용 서버와의 연결이 이미 죽어 있어 전달되지 않는다
        runA.delivers = false
        r.sessions.stop(a.id, "h1")
        val before = r.state(a) == SessionState.ONLINE && runA.stops == 1
        r.lose("w1", graceful = false)
        c.check("전달되지 않은 끊기: 접속용 서버가 끊기면 그대로 멈춤", before && r.state(a) == SessionState.STOPPED && !r.marked(a))
        c.check("끊지 않은 잠수는 다른 곳에서 다시 접속", waitFor(5000) { w2.runs.any { it.req.uuid == uuidB } } && r.marked(b))
        Thread.sleep(2500)
        c.check("끊은 잠수는 되살아나지 않음", w2.runs.none { it.req.uuid == uuidA } && r.state(a) == SessionState.STOPPED)
        r.close()
    }

    // ---------------- 본 서버: 한 계정을 처리하다 오류가 나도 나머지는 계속 ----------------
    Rig("isolate").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val users = listOf("Iso_A", "Iso_B", "Iso_C").map { r.user(it) }
        for (u in users) r.sessions.start(u, "h1", false)
        for (run in w1.runs) {
            run.online()
            run.delivers = false
        }
        for (u in users) {
            r.sessions.stop(u.id, "h1")
            r.breakSaving(u)
        }
        try {
            r.lose("w1", graceful = false)
        } catch (_: Throwable) {
        }
        println("        → " + users.joinToString { r.state(it).name })
        c.check("한 계정 처리에서 오류가 나도 나머지 계정을 계속 처리", users.all { r.state(it) == SessionState.STOPPED })
        r.close()
    }

    // ---------------- 본 서버: 같은 서버 자리 수는 회원마다, targetLimits 는 클라우드 전체 (3.6.4) ----------------
    // 예전에는 maxAccountsPerTarget 를 회원 구분 없이 클라우드 전체로 세어, A 가 같은 서버에 둘을 넣으면 B 도 못 들어갔다
    fun runOf(w: FakeRunner, r: Rig, m: MemberRec, sid: String) =
        w.runs.lastOrNull { it.req.entry.id == sid && it.req.uuid == r.sessions.hub(m.id).boxes[sid]!!.account }
    fun claimErr(run: FakeRunner.Run?, host: String, port: Int): String? = if (run == null) "실행 없음" else try {
        run.hooks.claimTarget(host, port)
        null
    } catch (e: Exception) {
        e.message ?: "?"
    }
    Rig("seats", "maxAccountsPerTarget=2\n").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Seat_A")
        val a2 = (r.link(a, "Seat_A2") as LinkResult.Linked).account.uuid
        val a3 = (r.link(a, "Seat_A3") as LinkResult.Linked).account.uuid
        r.sessions.putEntry(a.id, CloudEntry(id = "h2", name = "같은 서버 2", address = "mc.example.org"), a2)
        // 대소문자·":25565" 만 다른 같은 주소
        r.sessions.putEntry(a.id, CloudEntry(id = "h3", name = "같은 서버 3", address = "MC.example.org:25565"), a3)
        val b = r.user("Seat_B")
        val okA = listOf("h1", "h2").map { r.sessions.start(a, it, false) }
        val third = r.sessions.start(a, "h3", false)
        val startB = r.sessions.start(b, "h1", false)
        println("        → A 셋째: ${(third as? StartResult.Limit)?.message} / B: ${(startB as? StartResult.Limit)?.message ?: startB.javaClass.simpleName}")
        c.check(
            "같은 서버 자리 수는 회원마다: A 의 셋째 계정은 거절 (기다려도 안 풀리는 문구)",
            okA.all { it == StartResult.Ok } && third is StartResult.Limit && third.message.contains("계정은 2개까지") && !third.message.contains("모두 찼습니다"),
        )
        c.check("다른 회원(B)은 A 가 같은 서버에 둘을 넣어도 시작", startB == StartResult.Ok)
        // 접속할 때(실제 IP:포트)도 회원마다: B 는 들어가고, A 가 다른 이름으로 적은 셋째는 거절
        val ip = "127.0.0.1"
        val port = 25599
        val claimedA = listOf("h1", "h2").all { claimErr(runOf(w1, r, a, it), ip, port) == null }
        val claimB = claimErr(runOf(w1, r, b, "h1"), ip, port)
        r.sessions.putEntry(a.id, CloudEntry(id = "h3", name = "다른 이름", address = "alias.example.org"), a3)
        val aliasStart = r.sessions.start(a, "h3", false)
        val aliasErr = if (aliasStart == StartResult.Ok) claimErr(runOf(w1, r, a, "h3"), ip, port) else "시작 거절"
        println("        → B 접속: $claimB / A 다른 이름: $aliasErr")
        c.check("접속하는 IP:포트도 회원마다: B 는 들어감", claimedA && claimB == null)
        c.check("A 가 같은 서버를 다른 이름으로 적은 셋째는 접속할 때 거절", aliasStart == StartResult.Ok && aliasErr?.contains("계정은 2개까지") == true)
        // 끊으면 자리가 난다
        r.sessions.stop(a.id, "h1")
        val again = claimErr(runOf(w1, r, a, "h3"), ip, port)
        c.check("A 가 하나를 끊으면 다른 이름의 셋째도 접속", r.box(a).status.state == SessionState.STOPPED && again == null)
        r.close()
    }
    Rig("seattotal", "maxAccountsPerTarget=2\ntargetLimits=127.0.0.1:25599=3\n").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val listed = "127.0.0.1:25599"
        val p = r.user("Tot_P")
        val q = r.user("Tot_Q")
        val s = r.user("Tot_S")
        val p2 = (r.link(p, "Tot_P2") as LinkResult.Linked).account.uuid
        for (m in listOf(p, q, s)) r.sessions.putEntry(m.id, CloudEntry(id = "h1", name = "엄한 서버", address = listed), r.box(m).account)
        r.sessions.putEntry(p.id, CloudEntry(id = "h2", name = "엄한 서버 2", address = listed), p2)
        val ok = listOf(p to "h1", p to "h2", q to "h1").map { (m, sid) -> r.sessions.start(m, sid, false) }
        val claimed = listOf(p to "h1", p to "h2", q to "h1").all { (m, sid) -> claimErr(runOf(w1, r, m, sid), "127.0.0.1", 25599) == null }
        // 시작할 때(주소 키): 적은 이름 그대로 3개가 차면 넷째는 시작부터 자리 없음
        val startS = r.sessions.start(s, "h1", false)
        println("        → S: ${(startS as? StartResult.Limit)?.message ?: startS.javaClass.simpleName}")
        c.check(
            "targetLimits 에 적은 서버는 클라우드 전체 상한: 회원 둘이 3개를 채우면 다른 회원의 넷째는 자리 없음",
            ok.all { it == StartResult.Ok } && claimed && startS is StartResult.Limit && startS.message.contains("자리(3개)가 모두 찼습니다"),
        )
        // 접속할 때(IP:포트): 같은 서버를 다른 이름(localhost)으로 적어도 적어 둔 서버의 IP:포트면 그 전체 상한
        r.sessions.putEntry(s.id, CloudEntry(id = "h2", name = "다른 이름", address = "localhost:25599"), r.box(s).account)
        val aliasStart = r.sessions.start(s, "h2", false)
        val aliasErr = if (aliasStart == StartResult.Ok) claimErr(runOf(w1, r, s, "h2"), "127.0.0.1", 25599) else "시작 거절"
        println("        → S 다른 이름: $aliasErr")
        c.check("targetLimits: 다른 이름으로 적어도 같은 IP:포트면 접속할 때 자리 없음", aliasStart == StartResult.Ok && aliasErr?.contains("자리(3개)가 모두 찼습니다") == true)
        r.sessions.stop(q.id, "h1")
        val again = claimErr(runOf(w1, r, s, "h2"), "127.0.0.1", 25599)
        c.check("targetLimits: 하나가 끊기면 다른 이름으로 적은 것도 접속", again == null)
        r.close()
    }

    // 시작하자마자 끊으면 엔진은 그 뒤에야 자리를 물을 수 있다 (접속 전에 끊으면 "끊었습니다" 가 먼저 온다) — 늦게 온 물음이 자리를 남기면
    // 그 회원은 그 서버에 계정 하나를 덜 쓰고, 지운 서버면 본 서버를 다시 켤 때까지 남는다 (3.6.4 마지막 검토)
    Rig("seatleak", "maxAccountsPerTarget=2\n").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Leak_A")
        val a2 = (r.link(a, "Leak_A2") as LinkResult.Linked).account.uuid
        val a3 = (r.link(a, "Leak_A3") as LinkResult.Linked).account.uuid
        r.sessions.putEntry(a.id, CloudEntry(id = "h2", name = "같은 서버 2", address = "mc.example.org"), a2)
        r.sessions.putEntry(a.id, CloudEntry(id = "h3", name = "같은 서버 3", address = "mc.example.org"), a3)
        r.sessions.start(a, "h1", false)
        val late = runOf(w1, r, a, "h1")
        r.sessions.stop(a.id, "h1")
        val lateErr = claimErr(late, "127.0.0.1", 25599)
        r.sessions.start(a, "h2", false)
        r.sessions.start(a, "h3", false)
        val e2 = claimErr(runOf(w1, r, a, "h2"), "127.0.0.1", 25599)
        val e3 = claimErr(runOf(w1, r, a, "h3"), "127.0.0.1", 25599)
        println("        → 늦은 물음: $lateErr / 둘째: $e2 / 셋째: $e3")
        c.check("끊은 뒤에 늦게 온 자리 물음은 자리를 남기지 않음 (같은 서버에 계정 둘이 그대로 들어감)", r.state(a) == SessionState.STOPPED && lateErr == null && e2 == null && e3 == null)
        r.close()
    }

    // ---------------- 조작 (3.1.0): 웅크리기 유지·사용·버리기·잠금·문 ----------------
    Rig("controls").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        val run = w1.runs.last()
        run.online()
        run.pos = Wire.Pos(0.5, 64.0, 0.5, "overworld")
        val sword = "minecraft:diamond_sword"
        val dirt = "minecraft:dirt"
        fun item(slot: Int, id: String, name: String, count: Int = 1) = MenuItem(slot, id, count, ChatText.of(name), emptyList())
        run.events.onInventory(Inventory(listOf(item(36, sword, "전설의 검"), item(37, sword, "전설의 검"), item(38, sword, "전설의 검"), item(9, dirt, "흙", 32)), 0))
        val sub = Subscriber("t")
        r.sessions.attach(a, sub, null)
        val seen = ArrayList<kr.jamsuham.cloud.Event>()
        fun ofType(t: String): List<JsonObject> {
            sub.queue.drainTo(seen)
            return seen.filter { it.type == t }.map { JsonParser.parseString(it.data).asJsonObject }
        }

        val m1 = r.sessions.move(a.id, "h1", 0f, 0f, false, sneak = true)
        val on = run.sneaks.toList()
        Thread.sleep(2000)
        c.check("웅크리기: 다시 보내지 않으면 1.5초 뒤 풀림", m1 == null && on == listOf(true) && run.sneaks.lastOrNull() == false)
        run.sneaks.clear()
        r.sessions.move(a.id, "h1", 0f, 0f, false, sneak = true)
        Thread.sleep(1000)
        r.sessions.move(a.id, "h1", 0f, 0f, false, sneak = true)
        Thread.sleep(1000)
        c.check("웅크리기만 켜도 이동 중으로 침 (다시 보내면 유지)", run.sneaks.lastOrNull() == true && run.sneaks.none { !it })
        r.sessions.move(a.id, "h1", 0f, 0f, false, sneak = false)
        c.check("웅크리기 끄기는 바로", run.sneaks.lastOrNull() == false)

        val lockRes = r.sessions.setLock(a.id, "h1", 36, sword, true)
        val dropLocked = r.sessions.dropItem(a.id, "h1", 37, sword, false)
        val dropDirt = r.sessions.dropItem(a.id, "h1", 9, dirt, true)
        c.check("잠근 아이템은 다른 칸이어도 버리지 않음, 다른 아이템은 버림", lockRes == null && dropLocked == "locked" && dropDirt == null && run.drops == listOf(9 to true))
        c.check("그린 뒤 바뀐 칸·없는 칸은 거절", r.sessions.dropItem(a.id, "h1", 9, "minecraft:stone", false) == "changed" &&
            r.sessions.useItem(a.id, "h1", 9, "minecraft:stone") == "changed" && r.sessions.useItem(a.id, "h1", 50, dirt) == "bad_slot")
        run.events.onMenu(Menu(3, ChatText.of("상점"), 27, emptyList()))
        val dropMenu = r.sessions.dropItem(a.id, "h1", 9, dirt, false)
        val useMenu = r.sessions.useItem(a.id, "h1", 9, dirt)
        run.events.onMenu(null)
        c.check("메뉴가 열려 있으면 버리기 거절, 사용은 됨", dropMenu == "menu_open" && useMenu == null && run.uses == listOf(9))
        val lockedSlots = ofType("inventory").lastOrNull()?.getAsJsonArray("locked")?.map { it.asInt }?.sorted()
        val saved = File(r.config.dataDir, "servers/${a.id}.json").readText()
        c.check("잠금은 인벤토리 소식에 칸 번호로, 파일에도 남음", lockedSlots == listOf(36, 37, 38) && saved.contains("\"locks\"") && saved.contains("전설의 검"))
        r.sessions.setLock(a.id, "h1", 37, sword, false)
        val unlocked = ofType("inventory").lastOrNull()?.getAsJsonArray("locked")?.size()
        c.check("잠금 해제는 같은 종류·이름 모두", unlocked == 0 && r.sessions.dropItem(a.id, "h1", 37, sword, false) == null)
        // 서버가 보낸 아주 긴 이름: 열쇠 길이를 묶어 저장하고, 다시 읽어도 같은 열쇠 (묶지 않으면 파일이 커지고, 읽을 때 잘려서 다시 켜면 풀렸다)
        val longName = "긴이름".repeat(250)
        run.events.onInventory(Inventory(listOf(item(36, sword, "전설의 검"), item(37, sword, "전설의 검"), item(38, sword, "전설의 검"), item(9, dirt, "흙", 32), item(10, sword, longName)), 0))
        val longLock = r.sessions.setLock(a.id, "h1", 10, sword, true)
        val keysNow = r.store.servers(a.id).let { sf -> synchronized(sf) { sf.locks["h1"]?.toSet() } }
        val keysReread = kr.jamsuham.cloud.DataStore(r.config.dataDir).servers(a.id).let { sf -> synchronized(sf) { sf.locks["h1"]?.toSet() } }
        c.check("긴 이름의 잠금: 열쇠 길이를 묶고, 다시 읽어도 같은 열쇠 (${keysNow?.maxOfOrNull { it.length }}자)",
            longLock == null && keysNow != null && keysNow == keysReread && keysNow.all { it.length <= 256 } && r.sessions.dropItem(a.id, "h1", 10, sword, false) == "locked")
        r.sessions.setLock(a.id, "h1", 10, sword, false)

        // 손을 뗀 뒤에도 몸이 미끄러지는(관성·공중) 동안은 0.25초마다 위치를 알리고, 몸이 멈추면 이동 목록에서 뺀다
        r.sessions.move(a.id, "h1", 1f, 0f, false)
        r.sessions.move(a.id, "h1", 0f, 0f, false)
        val posBefore = ofType("pos").size
        repeat(6) { i -> run.pos = Wire.Pos(1.0 + i * 0.3, 64.0, 0.5, "overworld"); Thread.sleep(200) }
        val glidePos = ofType("pos").size - posBefore
        Thread.sleep(700)
        val aim0 = run.aimCalls
        Thread.sleep(1000)
        val aimPerSec = run.aimCalls - aim0
        c.check("멈춘 뒤 미끄러지는 동안 위치를 0.25초마다, 몸이 멈추면 그만 (위치 소식 ${glidePos}번, 멈춘 뒤 1초 동안 문 확인 ${aimPerSec}번)", glidePos >= 4 && aimPerSec <= 2)

        run.reply = DoorReply("SENT", "not_closed", false)
        c.check("문: 실행기 답을 그대로", r.sessions.door(a.id, "h1") == DoorReply("SENT", "not_closed", false))
        val doorsBefore = ofType("door").size
        fun npcNews() = ofType("npc").map { it.get("sid").asString to it.get("npc") }
        run.aim = "open"
        run.npc = NpcRef(7, "상점 주인")
        Thread.sleep(1300)
        val doors = ofType("door")
        c.check("손이 닿는 문이 바뀌면 door 소식 한 번", doors.size - doorsBefore == 1 && doors.last().get("door")?.asString == "open")

        // NPC (3.14.0): 번호와 차례를 실행기에, 답은 그대로
        run.npcReply = "MOVED"
        val npcAnswers = listOf(r.sessions.npc(a.id, "h1", 7, TapeSpot("a-1", 9)), r.sessions.npc(a.id, "nope", 7))
        run.npcReply = null
        c.check("NPC 누르기: 번호와 차례를 실행기에 넘기고 답을 그대로, 답이 비면 NO_ANSWER, 없는 서버는 NOT_FOUND $npcAnswers",
            npcAnswers == listOf("MOVED", "NOT_FOUND") && r.sessions.npc(a.id, "h1", -3) == "NO_ANSWER" && run.npcPresses.map { it.first } == listOf(7, -3) &&
                run.npcPresses[0].second?.let { it.run == "a-1" && it.tick == 9 } == true && run.npcPresses[1].second == null)
        run.npcSilent = true
        val unheard = CompletableFuture.supplyAsync { r.sessions.npc(a.id, "h1", 7) }

        // 서버 창 (3.16.0): 바뀐 줄만 0.25초에 한 번까지, 나중에 붙은 화면은 처음 소식에서 받고 다음 조각이 이어짐
        fun windows(q: Collection<kr.jamsuham.cloud.Event>) = q.filter { it.type == "window" }.map { JsonParser.parseString(it.data).asJsonObject }
        run.events.onWindow(sampleWindow())
        val firstNews = ofType("window").lastOrNull()
        c.check("서버 창이 열리면 바로 window 소식", firstNews?.get("sid")?.asString == "h1" && Wire.parseWindow(firstNews.get("window")) == sampleWindow())
        run.events.onWindow(sampleWindow(rev = 2, time = "2초"))
        val later = Subscriber("later")
        r.sessions.attach(a, later, null)
        val inHello = JsonParser.parseString(later.queue.first { it.type == "hello" }.data).asJsonObject.getAsJsonArray("sessions").map { it.asJsonObject }
            .first { it.getAsJsonObject("entry").get("id").asString == "h1" }.get("window")
        run.events.onWindow(sampleWindow(rev = 3, time = "1초"))
        waitFor(2000) { windows(later.queue).isNotEmpty() }
        val joined = windows(later.queue).fold(Wire.parseWindow(inHello)) { w, e -> Wire.readWindow(w, e.get("window")) }
        c.check("나중에 붙은 화면: 처음 소식에 마지막으로 보낸 창, 다음 조각이 이어짐", Wire.parseWindow(inHello) == sampleWindow() && windows(later.queue).all { it.getAsJsonObject("window").has("from") } &&
            joined == sampleWindow(rev = 3, time = "1초"))
        r.sessions.detach(a.id, later)
        run.windowReply = "changed"
        val pressed = listOf(r.sessions.pressWindow(a.id, "h1", 5, 3, 1), r.sessions.pressWindow(a.id, "nope", 5, 3, 1))
        run.windowReply = null
        c.check("창 누르기: 창·차례·번호를 실행기에 넘기고 답을 그대로, 답이 비면 no_answer, 없는 서버는 not_found $pressed",
            pressed == listOf("changed", "not_found") && r.sessions.pressWindow(a.id, "h1", 5, 2, 0) == "no_answer" && run.windowPresses == listOf(Triple(5, 3, 1), Triple(5, 2, 0)))
        run.events.onWindow(null)
        c.check("창이 닫히면 바로 null", ofType("window").last().get("window").isJsonNull)
        run.events.onWindow(sampleWindow(id = 9))
        waitFor(2000) { ofType("window").last().get("window").isJsonObject }

        // 입력 녹음 (3.7.0): 조각은 실행기에 그대로, 움직임 소식은 보는 창마다
        fun piece(tape: String) = TapePiece(tape, 0, listOf(TapeFrame(100, 0, 2)), false)
        val steered = r.sessions.steer(a.id, "h1", piece("a-1"))
        val noServer = r.sessions.steer(a.id, "nope", piece("a-1"))
        c.check("녹음: 실행기에 그대로 넘기고, 없는 서버는 거절", steered == null && run.pieces.singleOrNull()?.run == "a-1" && noServer != null)
        run.tapeOpen = true
        run.sneaks.clear()
        Thread.sleep(2300)
        val keptOpen = run.sneaks.isEmpty()
        run.tapeOpen = false
        Thread.sleep(900)
        val keptClosed = run.sneaks.isEmpty()
        c.check("녹음이 열린 동안은 1.5초가 지나도 안 풀고, 닫히면 1.5초 뒤 웅크리기를 풂", keptOpen && keptClosed && waitFor(1500) { run.sneaks.lastOrNull() == false })
        r.sessions.door(a.id, "h1", TapeSpot("a-1", 7))
        val spot = run.doorSpots.last()
        r.sessions.door(a.id, "h1")
        c.check("문: 차례를 실행기에 넘김", spot?.run == "a-1" && spot.tick == 7 && run.doorSpots.last() == null)
        val slow = Subscriber("slow")
        r.sessions.attach(a, slow, null)
        slow.queue.clear()
        repeat(50) { slow.offer(kr.jamsuham.cloud.Event("line", "{}")) }
        val motion = Motion(5, null, null, listOf(Moved(1, 1.0, 2.0)), emptyList())
        run.hooks.motion(motion)
        val fast = ofType("motion")
        val skipped = slow.queue.none { it.type == "motion" }
        slow.queue.clear()
        run.hooks.motion(motion)
        c.check("움직임 소식은 보는 창마다, 줄이 50개 밀린 창은 건너뜀", fast.size == 1 && fast[0].get("sid")?.asString == "h1" && fast[0].get("t")?.asLong == 5L &&
            fast[0].getAsJsonArray("o").size() == 1 && skipped && slow.queue.count { it.type == "motion" } == 1)
        r.sessions.detach(a.id, slow)
        // 위에서 5초 넘게 지났다 — 그동안 그대로였다
        val npcHeard = npcNews()
        run.npc = null
        c.check("누를 NPC 가 바뀔 때만 npc 소식, 없어지면 null", npcHeard == listOf("h1" to NpcRef(7, "상점 주인").json()) && waitFor(2000) { npcNews().size == 2 } && npcNews().last() == ("h1" to JsonNull.INSTANCE))

        // 지도 (3.4.0): 본 서버가 반경을 자르고 실행기의 답을 그대로, 답이 없으면 3초 뒤 NoAnswer
        run.mapAnswer = MapView("k1", 0.5, 64.0, 0.5, 0f, "overworld", emptyList(), null, null, null)
        val bigMap = r.sessions.map(a.id, "h1", 10000, "old")
        val smallMap = r.sessions.map(a.id, "h1", 0, null, "nk1")
        c.check("지도: 본 서버가 반경을 4~162 로 잘라 실행기에 묻고 답을 그대로",
            run.mapAsks.toList() == listOf(Triple(162, "old", null), Triple(4, null, "nk1")) && (bigMap as? MapReply.View)?.view?.key == "k1" && smallMap is MapReply.View)
        run.mapSilent = true
        val mapT0 = System.currentTimeMillis()
        val silentMap = r.sessions.map(a.id, "h1", 20, null)
        val mapTook = System.currentTimeMillis() - mapT0
        c.check("지도: 실행기가 답하지 않으면 3초 뒤 NoAnswer (${mapTook}ms)", silentMap == MapReply.NoAnswer && mapTook in 2800..4500)
        c.check("NPC 누르기: 실행기가 답하지 않으면 6초 뒤 NO_ANSWER", unheard.get(7, TimeUnit.SECONDS) == "NO_ANSWER")
        run.mapSilent = false
        run.mapAnswer = null
        c.check("지도: 실행기가 null 이면 NoView, 없는 서버는 NotFound",
            r.sessions.map(a.id, "h1", 20, null) == MapReply.NoView && r.sessions.map(a.id, "nope", 20, null) == MapReply.NotFound)

        r.sessions.setLock(a.id, "h1", 36, sword, true)
        run.events.onStatus(SessionStatus(SessionState.STOPPED, "연결을 끊었습니다"))
        val asksBefore = run.mapAsks.size
        c.check("지도: 접속 안 했으면 실행기에 묻지 않고 NoView", r.sessions.map(a.id, "h1", 20, null) == MapReply.NoView && run.mapAsks.size == asksBefore)
        val d2 = r.sessions.door(a.id, "h1")
        val pressesBefore = run.npcPresses.size
        c.check("NPC 누르기: 접속 중이 아니면 묻지 않고 NOT_ONLINE", r.sessions.npc(a.id, "h1", 7) == "NOT_ONLINE" && run.npcPresses.size == pressesBefore)
        val u2 = r.sessions.useItem(a.id, "h1", 9, dirt)
        val offline = r.sessions.steer(a.id, "h1", piece("a-2"))
        val motionsBefore = ofType("motion").size
        r.sessions.start(a, "h1", false)
        run.hooks.motion(motion)
        val stale = ofType("motion").size - motionsBefore
        w1.runs.last().hooks.motion(motion)
        c.check("녹음: 접속 중이 아니면 거절, 앞 실행의 늦은 움직임 소식은 버림", offline != null && run.pieces.size == 1 && w1.runs.last() !== run && stale == 0 &&
            ofType("motion").size - motionsBefore == 1)
        r.sessions.deleteEntry(a.id, "h1")
        c.check("접속 안 했으면 NOT_ONLINE·not_online, 서버를 지우면 잠금도 지움", d2.result == "NOT_ONLINE" && u2 == "not_online" &&
            r.store.servers(a.id).let { sf -> synchronized(sf) { sf.locks["h1"] } } == null)
        r.close()
    }

    // ---------------- 본 서버: 다시 배정 횟수 제한 ----------------
    Rig("budget").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        w1.runs.last().online()

        /** w1 이 끊겼다가 바로 다시 붙는다. 그 잠수가 다시 맡겨지면 true */
        fun bounce(graceful: Boolean): Boolean {
            val n = w1.runs.size
            r.lose("w1", graceful)
            r.scheduler.add(w1)
            r.sessions.runnerAttached("w1")
            if (!waitFor(6000) { w1.runs.size == n + 1 }) return false
            w1.runs.last().online()
            return true
        }
        val graceful = (1..4).map { bounce(graceful = true) }
        c.check("정상 종료로 옮겨진 것은 횟수 제한에 세지 않음", graceful.all { it } && r.state(a) == SessionState.ONLINE)
        val hard = (1..4).map { bounce(graceful = false) }
        println("        → 갑자기 끊김 4번: $hard, ${r.box(a).status.message}")
        c.check("갑자기 끊긴 것은 10분에 3번까지, 넘으면 멈춤", hard == listOf(true, true, true, false) &&
            r.state(a) == SessionState.STOPPED && r.box(a).status.message.contains("자주 끊겨") && !r.marked(a))
        r.close()
    }

    // ---------------- 본 서버: 로그인 정보는 지금 돌고 있는 실행에만 ----------------
    Rig("creds").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        val run1 = w1.runs.last()
        c.check("잠수 중인 실행에는 로그인 정보를 줌", run1.hooks.credentials(false).name == "Tester")
        run1.online()
        r.sessions.stop(a.id, "h1")
        c.check("끊은 실행에는 로그인 정보를 주지 않음", r.state(a) == SessionState.STOPPED && throws { run1.hooks.credentials(false) })
        r.sessions.start(a, "h1", false)
        val run2 = w1.runs.last()
        c.check("다시 시작하면 새 실행에만 줌", run2 !== run1 && throws { run1.hooks.credentials(true) } && run2.hooks.credentials(false).name == "Tester")
        r.close()
    }

    // ---------------- 본 서버: 잠수 중인 계정을 다른 회원이 연결해 가져감 (Review Focus 1) ----------------
    Rig("moved").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Owner_A")
        val b = r.user("Taker_B")
        val x = r.box(a).account!!
        r.sessions.start(a, "h1", false)
        val run = w1.runs.first { it.req.uuid == x }
        run.online()
        val online = r.state(a) == SessionState.ONLINE && r.marked(a)
        val res = r.link(b, "Owner_A")
        println("        → ${r.state(a).name}, ${r.box(a).status.message}")
        c.check(
            "잠수 중인 계정을 다른 회원이 가져감: 옛 잠수 끝, 표시 지움",
            online && res is LinkResult.Linked && res.movedFrom == a.id &&
                run.shutdowns > 0 && !r.box(a).status.state.isActive() && r.box(a).account == null && !r.marked(a),
        )
        c.check("잠수 중인 계정을 다른 회원이 가져감: 옛 실행은 로그인 정보를 못 받음", throws { run.hooks.credentials(false) })
        c.check("잠수 중인 계정을 다른 회원이 가져감: 계정은 B 의 것", r.store.account(x)!!.memberId == b.id)
        r.close()
    }

    // ---------------- 본 서버: 계정을 가져갈 때 옛 회원의 서버 목록 저장이 실패해도 그 계정의 잠수는 모두 끝 ----------------
    Rig("movefail").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Two_A")
        val x = r.box(a).account!!
        r.sessions.putEntry(a.id, CloudEntry(id = "h2", name = "시험 2", address = "mc2.example.org"), x)
        val b = r.user("Two_B")
        r.sessions.start(a, "h1", false)
        r.sessions.start(a, "h2", false)
        val runs = w1.runs.filter { it.req.uuid == x }
        for (run in runs) run.online()
        val boxes = listOf("h1", "h2").map { r.sessions.hub(a.id).boxes[it]!! }
        val bothOnline = runs.size == 2 && boxes.all { it.status.state == SessionState.ONLINE }
        r.breakSaving(a)
        val res = try {
            r.link(b, "Two_A")
        } catch (e: Throwable) {
            println("        → link 오류: ${e.javaClass.simpleName}")
            null
        }
        println("        → " + boxes.joinToString { "${it.entry.id} ${it.status.state.name} account=${it.account}" })
        c.check(
            "계정을 가져갈 때 저장이 실패해도: 그 계정을 쓰던 서버 둘 다 끝",
            bothOnline && res is LinkResult.Linked && runs.all { it.shutdowns > 0 } &&
                boxes.none { it.status.state.isActive() } && boxes.all { it.account == null },
        )
        r.close()
    }

    // ---------------- 본 서버: 계정을 옮긴 뒤 가져간 회원의 파일 저장(마지막 로그인·7일 시계)이 실패해도 연결은 끝나고 옛 잠수도 끝 ----------------
    Rig("movemember").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Mem_A")
        val b = r.user("Mem_B")
        val x = r.box(a).account!!
        r.sessions.start(a, "h1", false)
        val run = w1.runs.first { it.req.uuid == x }
        run.online()
        val online = r.state(a) == SessionState.ONLINE
        // B 의 회원 파일 저장이 실패하게 (임시 파일 자리에 폴더를 둔다)
        File(r.config.dataDir, "members/${b.id}.json.tmp").mkdirs()
        val res = try {
            r.link(b, "Mem_A")
        } catch (e: Throwable) {
            println("        → link 오류: ${e.javaClass.simpleName}")
            null
        }
        println("        → ${r.state(a).name}, account=${r.box(a).account}")
        c.check(
            "계정을 옮긴 뒤 회원 파일 저장이 실패해도: 연결은 성공, 옛 잠수 끝",
            online && res is LinkResult.Linked && run.shutdowns > 0 && !r.box(a).status.state.isActive() && r.box(a).account == null,
        )
        r.close()
    }

    // ---------------- 본 서버: 계정 파일 저장이 실패해도 주인이 바뀌었으면(메모리) 옛 잠수는 끝 ----------------
    Rig("moveaccount").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Acc_A")
        val b = r.user("Acc_B")
        val x = r.box(a).account!!
        r.sessions.start(a, "h1", false)
        val run = w1.runs.first { it.req.uuid == x }
        run.online()
        val online = r.state(a) == SessionState.ONLINE
        // 계정 파일 저장이 실패하게. DataStore.saveAccount 는 메모리를 먼저 바꾸므로 주인은 이미 B 다
        File(r.config.dataDir, "accounts/$x.json.tmp").mkdirs()
        val err = try {
            r.link(b, "Acc_A")
            null
        } catch (e: Throwable) {
            e
        }
        println("        → link: ${err?.javaClass?.simpleName ?: "성공"}, ${r.state(a).name}, account=${r.box(a).account}")
        c.check(
            "계정 파일 저장이 실패해도 주인이 바뀌었으면: 옛 잠수 끝 (연결은 오류여도 됨)",
            online && r.store.account(x)?.memberId == b.id && run.shutdowns > 0 && !r.box(a).status.state.isActive() && r.box(a).account == null,
        )
        r.close()
    }

    // ---------------- 본 서버: 잠수 중인 서버의 계정은 바꾸지 않음 ----------------
    Rig("busy").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Busy_A")
        r.link(a, "Busy_A2")
        val x = r.box(a).account!!
        val other = r.store.accountsOf(a.id).first { it.uuid != x }.uuid
        r.sessions.start(a, "h1", false)
        w1.runs.last().online()
        val res = r.sessions.putEntry(a.id, CloudEntry(id = "h1", name = "시험", address = "mc.example.org"), other)
        c.check(
            "잠수 중 계정 바꾸기 → busy, 계정 그대로",
            r.state(a) == SessionState.ONLINE && res == PutResult.Busy && r.box(a).account == x && r.store.servers(a.id).accounts["h1"] == x,
        )
        r.close()
    }

    // ---------------- 본 서버: 자리가 없어 멈춰 둔(parked) 서버는 계정을 바꿀 수 있음 (실행이 없고, 다시 맡길 때 새 계정으로 시작) ----------------
    Rig("parked").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Park_A")
        r.link(a, "Park_A2")
        val x = r.box(a).account!!
        val other = r.store.accountsOf(a.id).first { it.uuid != x }.uuid
        r.sessions.start(a, "h1", false)
        w1.runs.last().online()
        // 하나뿐인 접속용 서버가 끊김 → 자리를 기다리다(queueMaxMs 3초) 멈춰 둔다
        r.lose("w1", graceful = false)
        val parked = waitFor(10000) { r.box(a).parked }
        val res = r.sessions.putEntry(a.id, CloudEntry(id = "h1", name = "시험", address = "mc.example.org"), other)
        println("        → parked=$parked ${r.state(a).name}, ${res.javaClass.simpleName}")
        // 접속용 서버가 다시 붙으면 멈춰 둔 잠수를 이어서 맡긴다: 바꾼 계정으로 접속해야 한다
        val w2 = FakeRunner("w2")
        r.scheduler.add(w2)
        r.sessions.runnerAttached("w2")
        val relaunched = waitFor(5000) { w2.runs.isNotEmpty() }
        c.check(
            "멈춰 둔(parked) 서버는 계정을 바꿀 수 있음 (다시 맡기면 새 계정으로 접속)",
            parked && res == PutResult.Ok && r.box(a).account == other && r.store.servers(a.id).accounts["h1"] == other &&
                relaunched && w2.runs.all { it.req.uuid == other },
        )
        r.close()
    }

    // ---------------- 본 서버: 붙는 도중 오류가 난 접속용 서버 ----------------
    Rig("attach", "workerPort=18793\nworkerBind=127.0.0.1\nlocalWorker=false\n").let { r ->
        var boom = true
        val link = MasterLink(r.config, r.scheduler, { if (boom) throw IllegalStateException("시험용 오류") }, { _, _ -> })
        link.start()
        val key = LinkCrypto.loadOrCreateKey(File(r.config.dataDir, "worker.key"))
        val group = io.netty.channel.nio.NioEventLoopGroup(1)

        /** 붙어 본다: 붙었으면 그 연결, 아니면 null */
        fun dial(): LinkPeer? {
            var peer: LinkPeer? = null
            var failed: String? = null
            LinkNet.dial("127.0.0.1", 18793, key, Hello("z1", 5, "test"), group, { p ->
                peer = p
                object : LinkHandler {
                    override fun onMessage(msg: JsonObject) {}
                    override fun onClosed() {}
                }
            }, { reason, _ -> failed = reason })
            waitFor(5000) { peer != null || failed != null }
            return peer
        }
        val first = dial()
        c.check("붙는 도중 오류가 나면 실행기 목록에 남지 않음", first == null && waitFor(2000) { r.scheduler.runners().none { it.id == "z1" } })
        boom = false
        val second = dial()
        c.check("그 뒤 같은 이름으로 다시 붙을 수 있음", second != null && r.scheduler.runners().any { it.id == "z1" })
        second?.close()
        link.stop()
        group.shutdownGracefully()
        r.close()
    }

    // ---------------- 본 서버: 끄겠다고 알린 접속용 서버가 뒤따라 보낸 소식 ----------------
    Rig("bye", "workerPort=18794\nworkerBind=127.0.0.1\nlocalWorker=false\n").let { r ->
        val link = MasterLink(r.config, r.scheduler, { r.sessions.runnerAttached(it) }, { id, graceful -> r.sessions.runnerLost(id, graceful) })
        link.start()
        val key = LinkCrypto.loadOrCreateKey(File(r.config.dataDir, "worker.key"))
        val group = io.netty.channel.nio.NioEventLoopGroup(1)
        val launched = CopyOnWriteArrayList<String>()
        var peer: LinkPeer? = null
        LinkNet.dial("127.0.0.1", 18794, key, Hello("z2", 5, "test"), group, { p ->
            peer = p
            object : LinkHandler {
                override fun onMessage(msg: JsonObject) {
                    if (msg.get("t")?.asString == "launch") launched += msg.get("run").asString
                }
                override fun onClosed() {}
            }
        }, { _, _ -> })
        waitFor(5000) { r.scheduler.runners().any { it.id == "z2" } }
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        waitFor(3000) { launched.isNotEmpty() }
        fun status(state: SessionState, message: String) = peer?.send(JsonObject().apply {
            addProperty("t", "ev"); addProperty("run", launched.firstOrNull()); addProperty("k", "status")
            add("v", Wire.status(SessionStatus(state, message)))
        })
        status(SessionState.ONLINE, "접속 중")
        val online = waitFor(3000) { r.state(a) == SessionState.ONLINE }
        // 끄겠다고 알린 뒤에 "끊었습니다" 가 뒤따라 온 경우 (끄는 순간과 엇갈려 나간 소식)
        peer?.send(JsonObject().apply { addProperty("t", "bye") })
        status(SessionState.STOPPED, "연결을 끊었습니다")
        Thread.sleep(500)
        peer?.close()
        val moved = waitFor(5000) { r.box(a).queued }
        println("        → ${r.state(a).name}, ${r.box(a).status.message}")
        c.check("끄겠다고 알린 뒤의 '끊었습니다' 는 사용자가 끊은 것으로 치지 않음", online && moved && r.marked(a))
        link.stop()
        group.shutdownGracefully()
        r.close()
    }

    // 조작 (3.1.0): 본 서버 → 접속용 서버로 웅크리기·사용·버리기·문, 문 답과 손이 닿는 문 소식
    Rig("ctl", "workerPort=18795\nworkerBind=127.0.0.1\nlocalWorker=false\n").let { r ->
        val link = MasterLink(r.config, r.scheduler, { r.sessions.runnerAttached(it) }, { id, graceful -> r.sessions.runnerLost(id, graceful) })
        link.start()
        val key = LinkCrypto.loadOrCreateKey(File(r.config.dataDir, "worker.key"))
        val group = io.netty.channel.nio.NioEventLoopGroup(1)
        val got = CopyOnWriteArrayList<JsonObject>()
        var answerDoor = true
        var answerMap = true
        var answerNpc = true
        var answerPress = true
        var peer: LinkPeer? = null
        val linkGrid = MapGrid(0, 0, 3, 64, "overworld", ByteArray(36) { it.toByte() })
        LinkNet.dial("127.0.0.1", 18795, key, Hello("z3", 5, "test"), group, { p ->
            peer = p
            object : LinkHandler {
                override fun onMessage(msg: JsonObject) {
                    got += msg
                    if (msg.get("t")?.asString == "door" && answerDoor) p.send(JsonObject().apply {
                        addProperty("t", "doorR"); add("rid", msg.get("rid")); addProperty("result", "SENT"); addProperty("check", "not_opened"); addProperty("iron", true)
                    })
                    if (msg.get("t")?.asString == "npc" && answerNpc) p.send(JsonObject().apply { addProperty("t", "npcR"); add("rid", msg.get("rid")); addProperty("r", "MOVED") })
                    if (msg.get("t")?.asString == "pressWindow" && answerPress) p.send(JsonObject().apply { addProperty("t", "pressR"); add("rid", msg.get("rid")); addProperty("r", "changed") })
                    if (msg.get("t")?.asString == "map" && answerMap) p.send(JsonObject().apply {
                        addProperty("t", "mapR"); add("rid", msg.get("rid"))
                        add("v", MapView("wk", 1.0, 64.0, 2.0, 45f, "overworld", listOf(MapPlayer(9, "u1", 3.0, 4.0)), 5, 6, linkGrid).json())
                    })
                }
                override fun onClosed() {}
            }
        }, { _, _ -> })
        waitFor(5000) { r.scheduler.runners().any { it.id == "z3" } }
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        waitFor(3000) { got.any { it.get("t")?.asString == "launch" } }
        val runId = got.first { it.get("t")?.asString == "launch" }.get("run").asString
        fun ev(k: String, v: com.google.gson.JsonElement) = peer?.send(JsonObject().apply { addProperty("t", "ev"); addProperty("run", runId); addProperty("k", k); add("v", v) })
        ev("status", Wire.status(SessionStatus(SessionState.ONLINE, "접속 중")))
        waitFor(3000) { r.state(a) == SessionState.ONLINE }
        val h = r.box(a).run!!
        h.setSneak(true); h.useItem(37); h.dropItem(36, true)
        var answer: DoorReply? = null
        val doorAsked = h.useDoor(null) { answer = it }
        val answered = waitFor(3000) { answer != null }
        fun sent(t: String) = got.firstOrNull { it.get("t")?.asString == t && it.get("run")?.asString == runId }
        c.check("link: 웅크리기·사용·버리기를 접속용 서버에 보냄", sent("sneak")?.get("on")?.asBoolean == true && sent("use")?.get("slot")?.asInt == 37 &&
            sent("drop")?.let { it.get("slot")?.asInt == 36 && it.get("all")?.asBoolean == true } == true)
        c.check("link: 문은 rid 로 묻고 답을 그대로 돌려줌", doorAsked && answered && answer == DoorReply("SENT", "not_opened", true) && sent("door")?.get("rid") != null)
        ev("door", com.google.gson.JsonPrimitive("ironOpen"))
        c.check("link: 손이 닿는 문 소식을 기억함", waitFor(2000) { h.doorAim() == "ironOpen" })
        var npcAnswer: String? = null
        val npcAsked = h.useNpc(-5, TapeSpot("a-1", 7)) { npcAnswer = it }
        waitFor(3000) { npcAnswer != null }
        c.check("link: NPC 누르기는 번호와 차례를 rid 로 묻고 답을 그대로", npcAsked && npcAnswer == "MOVED" && sent("npc")?.get("rid") != null &&
            sent("npc")?.getAsJsonObject("p") == JsonParser.parseString("""{"id":-5,"run":"a-1","tick":7}"""))
        ev("npc", NpcRef(-5, "상점 주인").json())
        val npcKnown = waitFor(2000) { h.npcAim() == NpcRef(-5, "상점 주인") }
        ev("npc", JsonNull.INSTANCE)
        val npcGone = waitFor(2000) { h.npcAim() == null }
        ev("npc", NpcRef(6, "가").json())
        waitFor(2000) { h.npcAim() != null }
        ev("npc", JsonPrimitive("?"))
        c.check("link: 누를 NPC 소식을 기억함, 모양이 이상하면 없는 것으로", npcKnown && npcGone && waitFor(2000) { h.npcAim() == null })
        var pressAnswer: String? = null
        val pressAsked = h.pressWindow(5, 3, 1) { pressAnswer = it }
        waitFor(3000) { pressAnswer != null }
        c.check("link: 창 누르기는 창·차례·번호를 rid 로 묻고 답을 그대로", pressAsked && pressAnswer == "changed" && sent("pressWindow")?.get("rid") != null &&
            sent("pressWindow")?.getAsJsonObject("p") == JsonParser.parseString("""{"id":5,"rev":3,"k":1}"""))
        fun screenWindow() = Subscriber("w").let { s -> r.sessions.attach(a, s, null); r.sessions.detach(a.id, s); s }.queue.first { it.type == "hello" }
            .let { Wire.parseWindow(JsonParser.parseString(it.data).asJsonObject.getAsJsonArray("sessions")[0].asJsonObject.get("window")) }
        ev("window", Wire.window(sampleWindow()))
        val windowKnown = waitFor(2000) { screenWindow() == sampleWindow() }
        ev("window", Wire.windowPatch(sampleWindow(), sampleWindow(rev = 2, time = "2초"))!!)
        val windowNext = waitFor(2000) { screenWindow() == sampleWindow(rev = 2, time = "2초") }
        ev("window", Wire.windowPatch(sampleWindow(), sampleWindow(rev = 3, time = "1초"))!!.also { it.addProperty("from", 1) })
        c.check("link: 창 소식은 통째로도 바뀐 줄로도, 이어지지 않는 조각이 오면 창이 없는 것으로", windowKnown && windowNext && waitFor(2000) { screenWindow() == null })
        answerNpc = false
        answerPress = false
        var pressLost = 0
        h.pressWindow(5, 3, 1) { if (it == null) pressLost++ }
        var npcLost = 0
        h.useNpc(6, null) { if (it == null) npcLost++ }
        answer = null
        h.useDoor(null) { answer = it }
        c.check("link: NPC 를 모르는 예전 접속용 서버는 답이 없고 문은 그대로", waitFor(3000) { answer?.result == "SENT" } && npcLost == 0)
        var mapGot: MapView? = null
        val mapAsked = h.mapView(20, "k0", null) { mapGot = it }
        val mapAnswered = waitFor(3000) { mapGot != null }
        val mapSent = sent("map")
        val mg = mapGot
        c.check("link: 지도는 rid·반경·key 로 묻고 mapR 의 답을 그대로 (격자·플레이어·문)",
            mapAsked && mapAnswered && mapSent?.get("r")?.asInt == 20 && mapSent.get("k")?.asString == "k0" && mapSent.get("rid") != null &&
                mg != null && mg.key == "wk" && mg.grid?.cells?.contentEquals(linkGrid.cells) == true && mg.players.singleOrNull()?.uuid == "u1" && mg.doorX == 5)

        // 입력 녹음 (3.7.0): 조각·문 차례·지형 열쇠를 접속용 서버로, 움직임 소식은 그 실행의 hooks 로
        val piece = tapePiece(JsonParser.parseString("""{"run":"a-1","from":2,"f":[[3,100,-50,1],[1,0,0,0]],"end":true}""").asJsonObject)!!
        val motions = CopyOnWriteArrayList<Motion>()
        val tr = r.scheduler.runners().first { it.id == "z3" }.launch(
            LaunchRequest("tape-run", "u", CloudEntry(id = "h9", name = "녹음", address = "mc.example.org")), object : SessionListener {},
            object : LaunchHooks {
                override fun credentials(forceRefresh: Boolean) = error("묻지 않는다")
                override fun claimTarget(connectHost: String, connectPort: Int) {}
                override fun motion(m: Motion) { motions += m }
            },
        )
        fun asked(t: String) = got.lastOrNull { it.get("t")?.asString == t && it.get("run")?.asString == "tape-run" }
        val steered = tr.steer(piece)
        tr.useDoor(TapeSpot("a-1", 7)) {}
        tr.mapView(20, null, "nk1") {}
        waitFor(3000) { asked("map") != null }
        val doorP = asked("door")?.getAsJsonObject("p")
        c.check("link: 녹음 조각·문 차례·지형 열쇠를 접속용 서버에 보냄", steered && asked("tape")?.getAsJsonObject("p") == piece.json() &&
            doorP?.get("run")?.asString == "a-1" && doorP.get("tick")?.asInt == 7 && asked("map")?.get("nk")?.asString == "nk1")
        val state = MoveState("a-1", 3, 5, 10.123456789012345, 64.0, -3.5, 0.11, 0.0, -0.2, true, false, 90f)
        fun tapeEv(k: String, v: JsonObject) = peer?.send(JsonObject().apply { addProperty("t", "ev"); addProperty("run", "tape-run"); addProperty("k", k); add("v", v) })
        val before = tr.steering()
        tapeEv("motion", Motion(50, state, "nk1", listOf(Moved(9, 1.25, -2.0)), listOf(4)).json())
        waitFor(3000) { motions.isNotEmpty() }
        val m1 = motions.singleOrNull()
        c.check("link: 움직임 소식이 본 서버의 hooks 로, 재생 중인지도 앎", !before && tr.steering() && m1?.me == state && m1.nk == "nk1" && m1.t == 50L &&
            m1.others.single().let { it.id == 9 && it.x == 1.25 && it.z == -2.0 } && m1.gone == listOf(4))
        tapeEv("motion", Motion(60, null, null, listOf(Moved(9, 1.5, -2.0)), emptyList()).json())
        waitFor(3000) { motions.size == 2 }
        val stillOpen = tr.steering()
        tapeEv("status", Wire.status(SessionStatus(SessionState.WAITING_RECONNECT, "다시 붙는 중")))
        c.check("link: 다른 사람만 온 소식으로는 안 바뀌고, 접속이 끊기면 재생 중이 아님", stillOpen && waitFor(3000) { !tr.steering() })

        answerDoor = false
        answerMap = false
        var lost = false
        var mapLost = false
        h.useDoor(null) { if (it == null) lost = true }
        h.mapView(20, null, null) { if (it == null) mapLost = true }
        Thread.sleep(300)
        peer?.close()
        c.check("link: 끊기면 기다리던 문·지도·NPC·창 누르기는 바로 null", pressLost == 0 && waitFor(5000) { lost && mapLost && npcLost == 1 && pressLost == 1 } && !h.useNpc(6, null) {} && !h.pressWindow(5, 3, 1) {})
        link.stop()
        group.shutdownGracefully()
        r.close()
    }

    // ---------------- 접속용 서버 (가짜 본 서버에 붙여서) ----------------
    run {
        val psk = LinkCrypto.randomNonce()
        val group = io.netty.channel.nio.NioEventLoopGroup(2)
        val got = CopyOnWriteArrayList<JsonObject>()
        var master: LinkPeer? = null
        val server = LinkNet.serve("127.0.0.1", 0, psk, group) { _, peer ->
            master = peer
            object : LinkHandler {
                override fun onMessage(msg: JsonObject) {
                    got += msg
                    // 자리·로그인 정보를 물으면 그대로 내준다
                    val reply = when (msg.get("t")?.asString) {
                        "claimQ" -> "claim"
                        "credsQ" -> "creds"
                        else -> return
                    }
                    peer.send(JsonObject().apply { addProperty("t", reply); add("rid", msg.get("rid")); addProperty("name", "Tester"); addProperty("uuid", java.util.UUID.randomUUID().toString()) })
                }
                override fun onClosed() {}
            }
        }
        val port = (server.localAddress() as java.net.InetSocketAddress).port
        val dir = File(TMP, "nodeunit-worker").also { it.deleteRecursively(); it.mkdirs() }
        val bom = 0xFEFF.toChar()
        File(dir, "worker.properties").writeText("${bom}master=127.0.0.1:$port\nsecret=${Base64.getEncoder().encodeToString(psk)}\nname=wt\ncapacity=5\n")
        val cfg = WorkerConfig(File(dir, "worker.properties"))
        c.check("메모장이 붙인 표시(BOM)가 있어도 설정을 읽음", cfg.masterHost == "127.0.0.1" && cfg.masterPort == port)

        val fake = FakeRunner("wt", remote = false)
        val worker = Worker(cfg, psk, fake)
        worker.start()
        fun kinds() = got.filter { it.get("t")?.asString == "ev" }.map { it.get("k").asString }
        fun launch(runId: String) {
            val n = fake.runs.size
            master?.send(JsonObject().apply {
                addProperty("t", "launch"); addProperty("run", runId); addProperty("uuid", "u-$runId")
                add("entry", Wire.entry(CloudEntry(id = "h1", name = "시험", address = "mc.example.org")))
            })
            waitFor(3000) { fake.runs.size == n + 1 }
        }
        val attached = waitFor(5000) { master != null }
        launch("r1")
        c.check("본 서버가 시킨 잠수를 실행기에 맡김", attached && fake.runs.size == 1)
        val run = fake.runs.first()

        val refused = try {
            run.hooks.claimTarget("127.0.0.1", port)
            false
        } catch (e: IllegalArgumentException) {
            true
        }
        c.check("본 서버의 접속용 서버 포트로는 접속하지 않음", refused && got.none { it.get("t")?.asString == "claimQ" })
        val asked = !throws { run.hooks.claimTarget("203.0.113.5", 25565) }
        c.check("다른 주소는 본 서버에 자리를 물어봄", asked && got.any { it.get("t")?.asString == "claimQ" && it.get("host")?.asString == "203.0.113.5" })

        // 본 서버가 보낸 조작을 실행기로 (3.1.0)
        got.clear()
        fun ctl(t: String, vararg kv: Pair<String, Any>) = master?.send(JsonObject().apply {
            addProperty("t", t); addProperty("run", "r1")
            for ((k, v) in kv) when (v) { is Boolean -> addProperty(k, v); is Number -> addProperty(k, v); else -> addProperty(k, v.toString()) }
        })
        run.reply = DoorReply("SENT", "not_opened", true)
        ctl("sneak", "on" to true); ctl("use", "slot" to 37); ctl("drop", "slot" to 36, "all" to true); ctl("door", "rid" to 7)
        val doorR = waitFor(3000) { got.any { it.get("t")?.asString == "doorR" } }
        val r7 = got.firstOrNull { it.get("t")?.asString == "doorR" }
        c.check("접속용 서버: 받은 웅크리기·사용·버리기·문을 실행기로, 문 답은 같은 rid 로", doorR && run.sneaks == listOf(true) && run.uses == listOf(37) &&
            run.drops == listOf(36 to true) && run.doorCalls == 1 && r7?.get("rid")?.asLong == 7L && r7.get("result")?.asString == "SENT" &&
            r7.get("check")?.asString == "not_opened" && r7.get("iron")?.asBoolean == true)
        got.clear()
        run.mapAnswer = MapView("k1", 0.5, 64.0, 0.5, 0f, "w", emptyList(), null, null, MapGrid(-1, -1, 3, 64, "w", ByteArray(36)))
        ctl("map", "rid" to 9, "r" to 30, "k" to "k0")
        val mapR9 = waitFor(3000) { got.any { it.get("t")?.asString == "mapR" } }
        val r9 = got.firstOrNull { it.get("t")?.asString == "mapR" }
        run.mapAnswer = null
        ctl("map", "rid" to 10, "r" to 30)
        val mapR10 = waitFor(3000) { got.any { it.get("t")?.asString == "mapR" && it.get("rid")?.asLong == 10L } }
        val r10 = got.firstOrNull { it.get("t")?.asString == "mapR" && it.get("rid")?.asLong == 10L }
        c.check("접속용 서버: map 을 실행기에 묻고 같은 rid 의 mapR 로 답함 (답이 없으면 v 없이)",
            mapR9 && mapR10 && run.mapAsks.toList() == listOf(Triple(30, "k0", null), Triple(30, null, null)) && r9?.get("rid")?.asLong == 9L &&
                r9.getAsJsonObject("v")?.let { MapView.parse(it) }?.grid?.size == 3 && r10?.has("v") == false)

        // 입력 녹음 (3.7.0): 조각은 p 안에 (링크의 run 은 실행 번호라서), 망가진 조각은 버림, 움직임 소식은 그대로 본 서버로
        fun obj(s: String) = JsonParser.parseString(s).asJsonObject
        fun ctlP(t: String, p: JsonObject, vararg kv: Pair<String, Any>) = master?.send(JsonObject().apply {
            addProperty("t", t); addProperty("run", "r1"); add("p", p)
            for ((k, v) in kv) if (v is Number) addProperty(k, v) else addProperty(k, v.toString())
        })
        for (b in BAD_TAPES) ctlP("tape", obj(b))
        ctlP("tape", obj("""{"run":"a-1","from":0,"f":[[2,100,0,0]]}"""))
        ctlP("door", obj("""{"run":"a-1","tick":7}"""), "rid" to 11)
        ctl("map", "rid" to 12, "r" to 30, "nk" to "nk1")
        waitFor(3000) { run.mapAsks.size == 3 }
        c.check("접속용 서버: 녹음 조각·문 차례·지형 열쇠를 실행기로 (망가진 조각은 버림)",
            run.pieces.singleOrNull()?.let { it.run == "a-1" && it.from == 0 && it.frames.size == 2 && !it.end } == true &&
                run.doorSpots.last()?.let { it.run == "a-1" && it.tick == 7 } == true && run.mapAsks.last().third == "nk1")
        got.clear()
        val sentMotion = Motion(70, MoveState("a-1", 1, 2, 1.0, 64.0, 2.0, 0.0, 0.0, 0.0, true, false, 0f), null, emptyList(), emptyList())
        run.hooks.motion(sentMotion)
        waitFor(3000) { "motion" in kinds() }
        c.check("접속용 서버: 실행기의 움직임 소식을 본 서버로",
            got.singleOrNull { it.get("k")?.asString == "motion" }?.let { it.get("run")?.asString == "r1" && it.getAsJsonObject("v") == sentMotion.json() } == true)

        got.clear()
        run.npcReply = "NO_NPC"
        ctlP("npc", obj("""{"id":-5,"run":"a-1","tick":7}"""), "rid" to 13)
        ctlP("npc", obj("""{"id":6}"""), "rid" to 14)
        ctlP("npc", obj("""{"run":"a-1","tick":7}"""), "rid" to 15)
        fun npcR(rid: Long) = got.firstOrNull { it.get("t")?.asString == "npcR" && it.get("rid")?.asLong == rid }
        val npcsBack = waitFor(3000) { listOf(13L, 14L, 15L).all { npcR(it) != null } }
        c.check("접속용 서버: NPC 누르기를 번호·차례대로 실행기로, 같은 rid 로 답함 (번호가 없으면 누르지 않고 r 없이)", npcsBack && npcR(13)?.get("r")?.asString == "NO_NPC" && npcR(14)?.has("r") == true && npcR(15)?.has("r") == false &&
            run.npcPresses.map { it.first to it.second?.tick } == listOf(-5 to 7, 6 to null))

        run.windowReply = "changed"
        ctlP("pressWindow", obj("""{"id":5,"rev":3,"k":1}"""), "rid" to 16)
        ctlP("pressWindow", obj("""{"id":5,"k":1}"""), "rid" to 17)
        fun pressR(rid: Long) = got.firstOrNull { it.get("t")?.asString == "pressR" && it.get("rid")?.asLong == rid }
        val pressBack = waitFor(3000) { pressR(16) != null && pressR(17) != null }
        c.check("접속용 서버: 창 누르기를 실행기로, 같은 rid 로 답함 (번호가 없으면 누르지 않고 r 없이)", pressBack && pressR(16)?.get("r")?.asString == "changed" && pressR(17)?.has("r") == false &&
            run.windowPresses == listOf(Triple(5, 3, 1)))
        val windowEvs = { got.filter { it.get("t")?.asString == "ev" && it.get("k")?.asString == "window" }.map { it.get("v") } }
        run.events.onWindow(sampleWindow())
        for (i in 2..9) run.events.onWindow(sampleWindow(rev = i, time = "${10 - i}초"))
        waitFor(2000) { windowEvs().size == 2 }
        Thread.sleep(600)
        val windowTold = windowEvs()
        run.events.onWindow(null)
        c.check("접속용 서버: 창은 바뀐 줄만 0.25초에 한 번까지 본 서버로, 닫히면 바로", windowTold.size == 2 && windowTold[1].asJsonObject.has("from") &&
            windowTold.fold(null as kr.jamsuham.core.window.ServerWindow?) { w, e -> Wire.readWindow(w, e) } == sampleWindow(rev = 9, time = "1초") &&
            waitFor(2000) { windowEvs().size == 3 } && windowEvs()[2].let { it == null || it.isJsonNull })

        got.clear()
        run.aim = "open"
        run.npc = NpcRef(7, "상점 주인")
        val aimSent = waitFor(2000) { got.any { it.get("t")?.asString == "ev" && it.get("k")?.asString == "door" } }
        Thread.sleep(700)
        val aims = got.filter { it.get("t")?.asString == "ev" && it.get("k")?.asString == "door" }
        c.check("접속용 서버: 손이 닿는 문이 바뀌면 한 번만 알림", aimSent && aims.size == 1 && aims[0].get("v")?.asString == "open")
        val npcEvs = { got.filter { it.get("t")?.asString == "ev" && it.get("k")?.asString == "npc" }.map { it.get("v") } }
        val npcOnce = npcEvs()
        run.npc = null
        c.check("접속용 서버: 누를 NPC 가 바뀌면 한 번만 알림, 없어지면 비워서", npcOnce == listOf(NpcRef(7, "상점 주인").json()) && waitFor(2000) { npcEvs().size == 2 } && npcEvs()[1].let { it == null || it.isJsonNull })

        got.clear()
        repeat(100) { i -> run.events.onPlayers(PlayerList(emptyList(), ChatText.of("머리말 $i"), ChatText.of(""))) }
        Thread.sleep(3500)
        val frames = got.filter { it.get("t")?.asString == "ev" && it.get("k")?.asString == "players" }
        println("        → 접속자 목록 100번 → 보낸 것 ${frames.size}번")
        c.check("접속자 목록은 가장 최근 것만 모아서 보냄", frames.size in 1..2 &&
            Wire.parsePlayers(frames.last().getAsJsonObject("v")).header.plain == "머리말 99")

        got.clear()
        run.events.onPlayers(PlayerList(emptyList(), ChatText.of("마지막"), ChatText.of("")))
        run.events.onStatus(SessionStatus(SessionState.STOPPED, "연결을 끊었습니다"))
        waitFor(3000) { "status" in kinds() }
        c.check("상태 소식 앞에, 모아 둔 것을 먼저 보냄", kinds().indexOf("players").let { it >= 0 && it < kinds().indexOf("status") })

        launch("r2")
        got.clear()
        // 접속용 서버를 끈다: 가짜 실행기는 엔진처럼 "끊었습니다" 를 알리지만, 그것이 본 서버로 가면 본 서버가 사용자가 끊은 것으로 안다
        worker.shutdown()
        val bye = waitFor(3000) { got.any { it.get("t")?.asString == "bye" } }
        Thread.sleep(500)
        println("        → 끌 때 보낸 것: " + got.map { it.get("t").asString + (it.get("k")?.let { k -> "/" + k.asString } ?: "") })
        c.check("끌 때는 '끊었습니다' 를 본 서버에 보내지 않음 (다른 곳으로 옮겨지게)", bye && "status" !in kinds())
        server.close()
        group.shutdownGracefully()
    }

    // ---------------- 채팅 (3.3.0): 차단·채팅 기록·'나: …' 줄·접속자 순서 ----------------
    Rig("chat33").let { r ->
        val w1 = FakeRunner("w1")
        r.scheduler.add(w1)
        val a = r.user("Tester")
        r.sessions.start(a, "h1", false)
        val run = w1.runs.last()
        run.online()
        val today = LocalDate.now(ChatLogs.SEOUL).toString()
        val sub = Subscriber("t")
        r.sessions.attach(a, sub, null)
        val seen = ArrayList<kr.jamsuham.cloud.Event>()
        fun events(t: String): List<JsonObject> {
            sub.queue.drainTo(seen)
            return seen.filter { it.type == t }.map { JsonParser.parseString(it.data).asJsonObject }
        }
        fun plainOf(o: JsonObject) = Wire.parseLine(o).second.text.plain
        fun sentLines(): List<String> = events("line").map { plainOf(it) }
        fun buffered(m: MemberRec = a, id: String = "h1"): List<String> =
            r.sessions.hub(m.id).boxes[id]!!.lines.map { plainOf(JsonParser.parseString(it.json).asJsonObject) }
        fun logged(m: MemberRec = a, id: String = "h1"): String = r.chatLogs.read(m.id, id, today) ?: ""
        fun say(kind: LogLine.Kind, text: String) = run.events.onLine(LogLine(System.currentTimeMillis(), kind, ChatText.of(text)))

        val offBefore = r.sessions.chatLogOn(a.id, "h1")
        say(LogLine.Kind.CHAT, "<Alex> 기록 전")
        val onRes = r.sessions.setChatLog(a.id, "h1", true)
        say(LogLine.Kind.CHAT, "<Alex> 기록 후")
        c.check("채팅 기록은 켠 서버만 (켜기 전 줄은 남지 않음, 없는 서버는 null·false)",
            offBefore == false && onRes && r.sessions.chatLogOn(a.id, "h1") == true && logged().contains("] <Alex> 기록 후") && !logged().contains("기록 전") &&
                r.sessions.chatLogOn(a.id, "nope") == null && !r.sessions.setChatLog(a.id, "nope", true))

        say(LogLine.Kind.CHAT, "<Steve> 차단 전")
        val hadSteve = buffered().contains("<Steve> 차단 전")
        val added = r.sessions.addBlock(a.id, "Steve", "069a79f4-44e9-4726-a5be-fca90e38aaf5")
        val blocksEv = events("blocks").lastOrNull()?.getAsJsonArray("blocks")?.map { it.asJsonObject }
        c.check("차단하면 버퍼에서도 빠지고 blocks 소식",
            hadSteve && added == null && buffered().none { it.contains("Steve") } && blocksEv?.size == 1 &&
                blocksEv[0].get("name")?.asString == "Steve" && blocksEv[0].get("uuid")?.asString == "069a79f4-44e9-4726-a5be-fca90e38aaf5")

        val linesBefore = events("line").size
        say(LogLine.Kind.CHAT, "<Steve> 안녕")
        say(LogLine.Kind.CHAT, "<Alex> 안녕")
        val newLines = events("line").drop(linesBefore).map { plainOf(it) }
        c.check("차단한 사람의 채팅 줄은 보내지도 남기지도 않음",
            newLines == listOf("<Alex> 안녕") && "<Steve> 안녕" !in buffered() && "<Alex> 안녕" in buffered() &&
                !logged().contains("<Steve> 안녕") && logged().contains("] <Alex> 안녕"))

        say(LogLine.Kind.CHAT, "<Alex> " + "가".repeat(30_000))
        val keptChat = r.sessions.hub(a.id).boxes["h1"]!!.lines.last().chat?.length ?: -1
        c.check("아주 긴 채팅 줄은 버퍼에 쓴 사람 판단용 앞 256자만 (${keptChat}자)", keptChat in 1..256)

        say(LogLine.Kind.SYSTEM, "Steve 님이 접속했습니다")
        c.check("안내 줄은 거르지 않음", sentLines().lastOrNull() == "Steve 님이 접속했습니다" && buffered().lastOrNull() == "Steve 님이 접속했습니다")

        val again = r.sessions.addBlock(a.id, "steve", null)
        val countAgain = r.sessions.blocks(a.id).size
        val bad = listOf("", "  ", "x".repeat(33), "a\u0001b").map { r.sessions.addBlock(a.id, it, null) }
        val b = r.user("Other")
        for (i in 0 until 500) r.sessions.addBlock(b.id, "N$i", null)
        val over = r.sessions.addBlock(b.id, "N500", null)
        r.sessions.removeBlock(a.id, "STEVE")
        c.check("대소문자 무시로 하나만, 500개 한도, 잘못된 이름, 빼기도 대소문자 무시",
            again == null && countAgain == 1 && bad.all { it == "bad_name" } && over == "limit" && r.sessions.blocks(b.id).size == 500 && r.sessions.blocks(a.id).isEmpty())
        r.sessions.addBlock(a.id, "Steve", null)

        // 검토 C1 (3.3.0): 차단이 500명이어도 악의적으로 긴 줄이 네트워크 스레드를 붙잡지 않는다 — 쓴 사람 판단은 앞 256자만
        val fl = r.user("Flood")
        r.sessions.start(fl, "h1", false)
        val frun = w1.runs.last()
        frun.online()
        r.sessions.addBlock(fl.id, "Steve", null)
        for (i in 1 until 500) r.sessions.addBlock(fl.id, "N$i", null)
        fun flood(text: String) = frun.events.onLine(LogLine(System.currentTimeMillis(), LogLine.Kind.CHAT, ChatText.of(text)))
        flood("<Alex> 데우기")
        val evil = listOf("[".repeat(59_990) + ": x", "(".repeat(59_990) + ": x", "<Steve> " + "가".repeat(59_000))
        val floodT0 = System.nanoTime()
        repeat(6) { for (e in evil) flood(e) }
        val floodMs = (System.nanoTime() - floodT0) / 1_000_000
        flood("x".repeat(300) + " Steve: 멀리")
        val flBuf = buffered(fl)
        println("        → 차단 ${r.sessions.blocks(fl.id).size}명, 긴 줄 18개 ${floodMs}ms, 버퍼 ${flBuf.size}줄")
        c.check("차단 500명 + 악의적으로 긴 줄 18개를 1초 안에 (${floodMs}ms), 차단한 사람의 긴 줄은 그대로 거름",
            r.sessions.blocks(fl.id).size == 500 && floodMs < 1000 && flBuf.none { it.startsWith("<Steve>") } && flBuf.count { it.startsWith("[[[") } == 6)
        c.check("쓴 사람 자리가 앞 256자 밖이면 차단으로 보지 않음 (화면 author.js 와 같은 기준)", flBuf.lastOrNull()?.endsWith(" Steve: 멀리") == true)
        r.sessions.stop(fl.id, "h1")

        val sent1 = r.sessions.chat(a.id, "h1", "/login secret pw")
        val sent2 = r.sessions.chat(a.id, "h1", "hello")
        r.sessions.putEntry(a.id, CloudEntry(id = "h2", name = "둘째", address = "mc.example.net"), null)
        val sent3 = r.sessions.chat(a.id, "h2", "hello")
        val bufJson = r.sessions.hub(a.id).boxes["h1"]!!.lines.joinToString("\n") { it.json }
        c.check("보낸 명령어는 '나: …' 줄로(비밀번호는 가려서, 서버에는 그대로), 일반 채팅은 줄 없음(서버가 돌려줌), 못 보냈으면 줄 없음",
            sent1 == null && sent2 == null && sent3 != null && buffered().contains("나: /login ****") && buffered().none { it.contains("hello") } && !bufJson.contains("secret") &&
                logged().contains("] * 나: /login ****") && !logged().contains("hello") && !logged().contains("secret") &&
                buffered(a, "h2").isEmpty() && run.sent == listOf("/login secret pw", "hello"))

        val many = (600 downTo 1).map { i -> PlayerInfo(UUID(0L, i.toLong()), "P$i", null, 0, 0, null, i) }
        run.events.onPlayers(PlayerList(many, ChatText.of(""), ChatText.of("")))
        val sub2 = Subscriber("t2")
        r.sessions.attach(a, sub2, null)
        val hello2 = sub2.queue.firstOrNull { it.type == "hello" }?.let { JsonParser.parseString(it.data).asJsonObject }
        val ps = hello2?.getAsJsonArray("sessions")?.map { it.asJsonObject }?.firstOrNull { it.getAsJsonObject("entry")?.get("id")?.asString == "h1" }
            ?.getAsJsonObject("players")?.getAsJsonArray("players")?.map { it.asJsonObject.get("o").asInt }
        println("        → 접속자 ${ps?.size}명, 첫 순서 값 ${ps?.firstOrNull()}, 마지막 ${ps?.lastOrNull()}")
        c.check("접속자 500명 자르기는 엔진 순서 그대로", ps?.size == 500 && ps.first() == 600 && ps.last() == 101)
        c.check("hello 에 blocks", hello2?.getAsJsonArray("blocks")?.map { it.asJsonObject.get("name").asString } == listOf("Steve"))

        // 같은 데이터 폴더로 다시 켠 것처럼 (본 서버 재시작) — 차단·기록 켜기는 서버 파일에 남는다
        r.chatLogs.append(b.id, "h1", System.currentTimeMillis(), LogLine.Kind.CHAT, "<B> 남은 기록")
        r.chatLogs.flush()
        val r2 = r.reopen()
        val persisted = r2.blocks(a.id).map { it.name } == listOf("Steve") && r2.blocks(b.id).map { it.name } == (0 until 500).map { "N$it" } &&
            r2.chatLogOn(a.id, "h1") == true && r2.chatLogOn(a.id, "h2") == false
        // 이 서버에서는 b 의 화면(hub)을 연 적이 없다 — 그래도 채팅 기록은 지운다
        r2.dropMember(b.id)
        val bGone = !File(r.config.dataDir, "chatlogs/${b.id}").exists()
        r2.shutdown()
        c.check("다시 켜도 차단·기록 켜기 그대로, 화면을 연 적 없는 회원도 기록을 지움", persisted && bGone)

        val hadLog = r.chatLogs.days(a.id, "h1").isNotEmpty()
        r.sessions.deleteEntry(a.id, "h1")
        val serverGone = r.chatLogs.days(a.id, "h1").isEmpty() && File(r.config.dataDir, "servers/${a.id}.json").readText().let { !it.contains("\"h1\"") }
        r.chatLogs.append(a.id, "h2", System.currentTimeMillis(), LogLine.Kind.CHAT, "<A> 둘째 서버")
        r.chatLogs.flush()
        r.sessions.dropMember(a.id)
        c.check("서버를 지우면 그 서버의 기록, 회원이 사라지면 회원의 기록", hadLog && serverGone && !File(r.config.dataDir, "chatlogs/${a.id}").exists())
        r.close()
    }

    // ---------------- 허락받은 서버만 (3.11.1): 다시 켰을 때 들어갈 수 없는 서버의 잠수는 까닭을 남기고 멈춘다 ----------------
    Rig("targets", "allowedTargets=mc.example.org\n").let { r ->
        r.scheduler.add(FakeRunner("w1"))
        val a = r.user("Tester_A")
        val b = r.user("Tester_B")
        val started = r.sessions.start(a, "h1", false) is StartResult.Ok && r.sessions.start(b, "h1", false) is StartResult.Ok
        // 잠수 중에 주소를 고쳐도 지금 실행은 그대로, 다음에 켤 때 막힌다
        r.sessions.putEntry(a.id, CloudEntry(id = "h1", name = "시험", address = "mc.example.net"), null)
        val r2 = r.reopen()
        r2.resumeAtBoot()
        fun box2(m: MemberRec) = r2.hub(m.id).boxes["h1"]!!
        val stopped = waitFor(6000) { box2(a).lines.isNotEmpty() && box2(b).queued }
        val line = box2(a).lines.lastOrNull()?.json.orEmpty()
        println("        → ${box2(a).status.message} · 허락받은 서버는 ${box2(b).status.message}")
        c.check("다시 켜면 막힌 서버만 까닭을 남기고 멈춤 (허락받은 서버는 이어서)", started && stopped && line.contains("mc.example.org") && !box2(a).status.state.isActive() &&
            box2(a).status.message.contains("mc.example.org") && box2(b).status.state.isActive())
        r2.shutdown()
        r.close()
    }
    return c.done()
}
