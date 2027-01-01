package kr.jamsuham.cloud.link

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.netty.channel.Channel
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.util.concurrent.DefaultThreadFactory
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.DoorReply
import kr.jamsuham.cloud.LaunchHooks
import kr.jamsuham.cloud.LaunchRequest
import kr.jamsuham.cloud.Log
import kr.jamsuham.cloud.RunHandle
import kr.jamsuham.cloud.Runner
import kr.jamsuham.cloud.Scheduler
import kr.jamsuham.cloud.doorReply
import kr.jamsuham.cloud.jsonOf
import kr.jamsuham.core.AuthException
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.Traffic
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.arr
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.int
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.npcRef
import kr.jamsuham.core.cloud.WindowPress
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.cloud.strOrNull
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.world.MoveState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 본 서버 쪽: 접속용 서버(다른 컴퓨터)의 연결을 받아 실행기([Runner])로 등록한다.
 * 접속용 서버는 시킨 잠수를 돌리기만 하고, 로그인 정보·자리는 필요할 때마다 이쪽에 되묻는다.
 *
 * [onAttached]·[onLost] 와 접속용 서버가 보낸 소식은 모두 연결 스레드(하나)에서 차례로 불린다
 * → "끊김 처리가 끝난 뒤에야 같은 이름의 새 연결이 등록된다"가 보장된다.
 */
class MasterLink(
    private val config: Config,
    private val scheduler: Scheduler,
    private val onAttached: (runnerId: String) -> Unit,
    private val onLost: (runnerId: String, graceful: Boolean) -> Unit,
) {
    private val group = NioEventLoopGroup(1, DefaultThreadFactory("jamsu-link", true))

    /** 되묻기 처리용 (로그인 정보 갱신은 네트워크를 기다릴 수 있어 연결 스레드에서 하지 않는다) */
    private val rpc = Executors.newCachedThreadPool(DefaultThreadFactory("jamsu-link-rpc", true))
    private var server: Channel? = null

    fun start() {
        val keyFile = File(config.dataDir, "worker.key")
        val key = LinkCrypto.loadOrCreateKey(keyFile)
        server = LinkNet.serve(config.workerBind, config.workerPort, key, group) { hello, peer -> accept(hello, peer) }
        Log.i("접속용 서버를 받습니다: ${config.workerBind}:${config.workerPort} (비밀키 ${keyFile.absolutePath} — 이 값을 접속용 서버 설정의 secret 에 적습니다)")
    }

    fun stop() {
        server?.close()
        group.shutdownGracefully()
        rpc.shutdownNow()
    }

    private fun accept(hello: Hello, peer: LinkPeer): LinkHandler {
        val name = hello.name
        if (name == "local" || !NAME.matches(name)) {
            throw LinkNet.Reject("name", "접속용 서버 이름은 영문·숫자·-_ 로 64자까지이고 local 은 쓸 수 없습니다")
        }
        val runner = RemoteRunner(name, hello.capacity, peer, rpc)
        if (!scheduler.add(runner)) throw LinkNet.Reject("name", "같은 이름의 접속용 서버가 이미 연결돼 있습니다")
        Log.i("[노드] 연결됨: $name (자리 ${hello.capacity}, v${hello.version}, ${peer.remoteIp})")
        runner.onGone = { graceful ->
            scheduler.remove(name)
            Log.w("[노드] 끊김: $name" + if (graceful) " (그쪽에서 종료)" else "")
            onLost(name, graceful)
        }
        try {
            onAttached(name)
        } catch (t: Throwable) {
            // 붙이다 실패하면 실행기 목록에 남기지 않는다 (남으면 그 이름으로 다시 붙지 못하고, 연결도 없는 실행기에 잠수가 배정된다)
            scheduler.remove(name)
            throw t
        }
        return runner
    }

    companion object {
        private val NAME = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}

/** 접속용 서버 하나 = 실행기 하나. 자기가 시킨 실행([runs])만 안다 */
private class RemoteRunner(
    override val id: String,
    override val capacity: Int,
    private val peer: LinkPeer,
    private val rpc: Executor,
) : Runner, LinkHandler {
    override val remote = true
    var onGone: (graceful: Boolean) -> Unit = {}
    private val runs = ConcurrentHashMap<String, RemoteHandle>()
    private val suggests = ConcurrentHashMap<Long, Pair<Long, (CommandSuggestions?) -> Unit>>()
    private val rids = AtomicLong()

    // 문 우클릭: 답(doorR)을 기다리는 요청 (rid → 보낸 시각, 답할 곳)
    private val doors = ConcurrentHashMap<Long, Pair<Long, (DoorReply?) -> Unit>>()

    // NPC 우클릭 (3.14.0): 답(npcR)을 기다리는 요청
    private val npcs = ConcurrentHashMap<Long, Pair<Long, (String?) -> Unit>>()

    // 서버 창 누르기 (3.16.0): 답(pressR)을 기다리는 요청
    private val presses = ConcurrentHashMap<Long, Pair<Long, (String?) -> Unit>>()

    // 지도 (3.4.0): 답(mapR)을 기다리는 요청
    private val maps = ConcurrentHashMap<Long, Pair<Long, (MapView?) -> Unit>>()
    @Volatile private var gotBye = false

    override fun launch(req: LaunchRequest, events: SessionListener, hooks: LaunchHooks): RunHandle {
        check(peer.alive) { "접속용 서버 연결이 끊겼습니다" }
        val h = RemoteHandle(req.runId, events, hooks)
        runs[req.runId] = h
        peer.send(jsonOf("t" to "launch", "run" to req.runId, "uuid" to req.uuid, "entry" to Wire.entry(req.entry)))
        return h
    }

    override fun onMessage(msg: JsonObject) {
        when (msg.str("t")) {
            // 자기에게 배정된 실행의 소식만 받는다 (모르는 실행은 무시).
            // 끄겠다고 알린 뒤의 소식도 받지 않는다: 꺼지면서 내는 "끊었습니다" 를 사용자가 끊은 것으로 알면 다른 곳으로 옮기지 못한다
            "ev" -> if (!gotBye) runs[msg.str("run") ?: return]?.event(msg.str("k") ?: return, msg.get("v"))
            "credsQ" -> {
                val rid = msg.long("rid") ?: return
                val h = runs[msg.str("run") ?: ""]
                    ?: return peer.send(jsonOf("t" to "creds", "rid" to rid, "error" to "이 접속용 서버에 배정되지 않은 잠수입니다", "relogin" to false))
                val force = msg.bool("force") == true
                rpc.execute {
                    val reply = try {
                        val c = h.hooks.credentials(force)
                        jsonOf("t" to "creds", "rid" to rid, "name" to c.name, "uuid" to c.uuid.toString(), "token" to c.accessToken)
                    } catch (e: AuthException) {
                        jsonOf("t" to "creds", "rid" to rid, "error" to (e.message ?: "로그인이 필요합니다"), "relogin" to e.needsRelogin)
                    } catch (t: Throwable) {
                        jsonOf("t" to "creds", "rid" to rid, "error" to (t.message ?: "로그인 정보를 가져오지 못했습니다"), "relogin" to false)
                    }
                    peer.send(reply)
                }
            }
            "claimQ" -> {
                val rid = msg.long("rid") ?: return
                val h = runs[msg.str("run") ?: ""]
                    ?: return peer.send(jsonOf("t" to "claim", "rid" to rid, "error" to "이 접속용 서버에 배정되지 않은 잠수입니다"))
                val host = (msg.str("host") ?: "").take(255)
                val port = msg.int("port") ?: 0
                rpc.execute {
                    val reply = try {
                        require(host.isNotEmpty() && port in 1..65535) { "주소가 올바르지 않습니다" }
                        h.hooks.claimTarget(host, port)
                        jsonOf("t" to "claim", "rid" to rid)
                    } catch (t: Throwable) {
                        jsonOf("t" to "claim", "rid" to rid, "error" to (t.message ?: "자리를 잡지 못했습니다"))
                    }
                    peer.send(reply)
                }
            }
            "suggestR" -> {
                val cb = suggests.remove(msg.long("rid") ?: return)?.second ?: return
                cb(if (msg.has("matches")) CommandSuggestions(msg.int("start") ?: 0, msg.int("length") ?: 0, msg.arr("matches").mapNotNull { it.strOrNull() }) else null)
            }
            "doorR" -> {
                val cb = doors.remove(msg.long("rid") ?: return)?.second ?: return
                cb(doorReply(msg))
            }
            "npcR" -> {
                val cb = npcs.remove(msg.long("rid") ?: return)?.second ?: return
                cb(msg.str("r")?.take(32))
            }
            "pressR" -> {
                val cb = presses.remove(msg.long("rid") ?: return)?.second ?: return
                cb(msg.str("r")?.take(32))
            }
            "mapR" -> {
                val cb = maps.remove(msg.long("rid") ?: return)?.second ?: return
                cb(msg.obj("v")?.let { MapView.parse(it) })
            }
            "bye" -> gotBye = true
            // "load" 는 참고용 (자리 수는 본 서버가 배정 기록으로 센다)
        }
    }

    override fun onClosed() {
        runs.clear()
        suggests.clear()
        // 기다리던 문 요청은 바로 "답 없음"으로 끝낸다 (화면이 몇 초씩 기다리지 않게)
        val waiting = doors.values.toList()
        doors.clear()
        for (w in waiting) try { w.second(null) } catch (t: Throwable) { Log.w("문 요청 정리 오류", t) }
        val waitingNpcs = npcs.values.toList()
        npcs.clear()
        for (w in waitingNpcs) try { w.second(null) } catch (t: Throwable) { Log.w("NPC 요청 정리 오류", t) }
        val waitingPresses = presses.values.toList()
        presses.clear()
        for (w in waitingPresses) try { w.second(null) } catch (t: Throwable) { Log.w("창 누르기 정리 오류", t) }
        // 기다리던 지도 요청도 바로 끝낸다 (보여 줄 것 없음)
        val waitingMaps = maps.values.toList()
        maps.clear()
        for (w in waitingMaps) try { w.second(null) } catch (t: Throwable) { Log.w("지도 요청 정리 오류", t) }
        onGone(gotBye)
    }

    private inner class RemoteHandle(private val runId: String, private val events: SessionListener, val hooks: LaunchHooks) : RunHandle {
        @Volatile private var lastPos: Wire.Pos? = null
        @Volatile private var lastDoor: String? = null
        @Volatile private var lastNpc: NpcRef? = null
        @Volatile private var lastTraffic: Traffic? = null

        /** 마지막으로 온 서버 창 (바뀐 줄만 오는 소식을 이어 붙이려고). 연결 스레드에서만 쓴다 */
        private var window: ServerWindow? = null

        /** 마지막으로 온 내 상태 (녹음을 재생하는 중인지) */
        @Volatile private var lastMe: MoveState? = null

        private fun send(t: String, vararg more: Pair<String, Any?>): Boolean {
            if (!peer.alive) return false
            peer.send(jsonOf("t" to t, "run" to runId, *more))
            return true
        }

        /** 접속용 서버가 보낸 소식을 내장 실행기와 똑같은 모양(SessionListener)으로 넘긴다 */
        fun event(kind: String, v: JsonElement?) {
            when (kind) {
                "status" -> {
                    val s = Wire.parseStatus(v as? JsonObject)
                    if (s.state != SessionState.ONLINE) lastMe = null // 끊기면 녹음도 없다 (그쪽에서 더 알려 주지 않는다)
                    events.onStatus(s)
                }
                "line" -> (v as? JsonObject)?.let { events.onLine(Wire.parseLine(it).second) }
                "players" -> events.onPlayers(Wire.parsePlayers(v as? JsonObject))
                "menu" -> events.onMenu(Wire.parseMenu(v))
                "window" -> {
                    window = Wire.readWindow(window, v)
                    events.onWindow(window)
                }
                "inventory" -> events.onInventory(Wire.parseInventory(v as? JsonObject))
                "vitals" -> events.onVitals(Wire.parseVitals(v))
                "death" -> Wire.parseDeath(v)?.let { events.onDeath(it) }
                "pack" -> (v as? JsonObject)?.let { events.onResourcePack(it.str("url") ?: return, it.str("hash") ?: "") }
                "dup" -> events.onDuplicateLogin()
                "dialogAction" -> (v as? JsonObject)?.let { events.onDialogAction(it.str("action") ?: return, it.str("value") ?: return) }
                "pos" -> lastPos = Wire.parsePos(v)
                "door" -> lastDoor = v?.takeIf { it.isJsonPrimitive }?.asString?.take(16)
                "npc" -> lastNpc = npcRef(v)
                "motion" -> (v as? JsonObject)?.let { Motion.parse(it) }?.let { m ->
                    if (m.me != null) lastMe = m.me
                    hooks.motion(m)
                }
                "traffic" -> (v as? JsonObject)?.let { lastTraffic = Traffic(it.long("rx") ?: 0, it.long("tx") ?: 0, it.long("onlineMs") ?: 0) }
            }
        }

        override fun stop() { send("stop") }

        override fun shutdown() {
            send("shutdown")
            runs.remove(runId)
        }

        override fun sendChat(text: String) = send("chat", "text" to text)
        override fun setStick(east: Float, south: Float) { send("stick", "east" to east, "south" to south) }
        override fun setMovement(mask: Int) { send("move", "mask" to mask) }
        override fun clickMenu(slot: Int) = send("click", "slot" to slot)
        override fun closeMenu() { send("closeMenu") }
        override fun openServerMenu() = send("serverMenu")

        override fun requestSuggestions(text: String, callback: (CommandSuggestions?) -> Unit): Boolean {
            val now = System.currentTimeMillis()
            // 답이 오지 않은 예전 요청은 치운다
            suggests.entries.removeIf { now - it.value.first > 10_000 }
            val rid = rids.incrementAndGet()
            suggests[rid] = now to callback
            return send("suggest", "rid" to rid, "text" to text)
        }

        override fun traffic(): Traffic? = lastTraffic
        override fun position(): Wire.Pos? = lastPos

        override fun setSneak(on: Boolean) { send("sneak", "on" to on) }
        override fun doorAim(): String? = lastDoor

        override fun steer(piece: TapePiece) = send("tape", "p" to piece.json())
        override fun steering() = lastMe?.run != null

        override fun useDoor(after: TapeSpot?, callback: (DoorReply?) -> Unit): Boolean {
            val now = System.currentTimeMillis()
            doors.entries.removeIf { now - it.value.first > 10_000 }
            val rid = rids.incrementAndGet()
            doors[rid] = now to callback
            if (send("door", "rid" to rid, "p" to after?.let { jsonOf("run" to it.run, "tick" to it.tick) })) return true
            doors.remove(rid)
            return false
        }

        override fun npcAim(): NpcRef? = lastNpc

        override fun useNpc(id: Int, after: TapeSpot?, callback: (String?) -> Unit): Boolean {
            val now = System.currentTimeMillis()
            npcs.entries.removeIf { now - it.value.first > 10_000 }
            val rid = rids.incrementAndGet()
            npcs[rid] = now to callback
            if (send("npc", "rid" to rid, "p" to jsonOf("id" to id, "run" to after?.run, "tick" to after?.tick))) return true
            npcs.remove(rid)
            return false
        }

        override fun pressWindow(id: Int, rev: Int, k: Int, callback: (String?) -> Unit): Boolean {
            val now = System.currentTimeMillis()
            presses.entries.removeIf { now - it.value.first > 10_000 }
            val rid = rids.incrementAndGet()
            presses[rid] = now to callback
            if (send("pressWindow", "rid" to rid, "p" to WindowPress(id, rev, k).json())) return true
            presses.remove(rid)
            return false
        }

        override fun useItem(slot: Int) = send("use", "slot" to slot)
        override fun dropItem(slot: Int, all: Boolean) = send("drop", "slot" to slot, "all" to all)

        override fun mapView(radius: Int, known: String?, nearKnown: String?, callback: (MapView?) -> Unit): Boolean {
            val now = System.currentTimeMillis()
            maps.entries.removeIf { now - it.value.first > 10_000 }
            val rid = rids.incrementAndGet()
            maps[rid] = now to callback
            if (send("map", "rid" to rid, "r" to radius, "k" to known, "nk" to nearKnown)) return true
            maps.remove(rid)
            return false
        }
    }
}
