package kr.jamsuham.cloud

import com.google.gson.JsonObject
import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.Traffic
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.MapNpc
import kr.jamsuham.core.cloud.MapPlayer
import kr.jamsuham.core.cloud.MapView
import kr.jamsuham.core.cloud.Motion
import kr.jamsuham.core.cloud.NpcRef
import kr.jamsuham.core.cloud.TapePiece
import kr.jamsuham.core.cloud.TapeSpot
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.str
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.net.McConnection
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.Doors
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NearCache
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.floor

/*
 * 잠수를 "실제로 돌리는 곳"의 경계.
 *   본 서버(SessionManager)는 누가·어디에·몇 명까지 접속하는지 정하고,
 *   실행기(Runner)는 시킨 잠수를 돌리며 소식을 SessionListener 로 돌려준다.
 * 실행기는 본 서버 안에 내장된 것(LocalRunner)일 수도, 다른 컴퓨터의 접속용 서버(link/MasterLink 의 RemoteRunner)일 수도 있다.
 */

/** 엔진(core)의 경고를 서버 로그로 */
val cloudCoreLog = CoreLog { level, message, error -> if (level >= CoreLog.WARN) Log.w("[엔진] $message", error) }

/** 잠수 하나를 시작해 달라는 요청. [runId] 는 이번 실행의 고유 번호 (같은 서버를 다시 시작하면 새 번호) */
class LaunchRequest(val runId: String, val uuid: String, val entry: CloudEntry)

/** 실행기가 잠수 도중 본 서버에 되묻는 것 (로그인 정보와 자리는 본 서버만 안다) */
interface LaunchHooks {
    /** 접속에 쓸 로그인 정보. 실패하면 AuthException 을 그대로 던진다 */
    fun credentials(forceRefresh: Boolean): JoinCredentials

    /** 실제로 접속할 IP·포트의 자리를 잡는다. 자리가 없으면 IllegalArgumentException(사용자에게 보일 문구) */
    fun claimTarget(connectHost: String, connectPort: Int)

    /** 움직임 소식 (3.7.0). 지도를 보는 창이 있거나 입력 녹음을 재생하는 동안, 달라진 것이 있을 때 초당 10번까지 */
    fun motion(m: Motion) {}
}

/**
 * 문 우클릭의 결과. [result] = 엔진 DoorUse 의 이름 (본 서버가 붙이는 NOT_ONLINE·NO_ANSWER 도),
 * [check] = 보냈을(SENT) 때 1.5초 뒤 확인 — null(문이 바뀜·확인 못 함) / stash_failed / not_opened / not_closed, [iron] = 철문
 */
data class DoorReply(val result: String, val check: String? = null, val iron: Boolean = false) {
    fun json(): JsonObject = jsonOf("result" to result, "check" to check, "iron" to iron)
}

fun doorReply(o: JsonObject?): DoorReply? = o?.str("result")?.let { DoorReply(it.take(32), o.str("check")?.take(32), o.bool("iron") == true) }

/** 손이 닿는 문의 종류 → 버튼 글자: open·close(나무 문 열기·닫기), ironOpen·ironClose(철문) */
fun doorAimKind(byHand: Boolean, open: Boolean): String = when {
    byHand && !open -> "open"
    byHand -> "close"
    !open -> "ironOpen"
    else -> "ironClose"
}

/** 돌고 있는 잠수 하나를 조작하는 손잡이 */
interface RunHandle {
    /** 사용자가 끊음 (재접속하지 않는다) */
    fun stop()

    /** 이 실행을 버린다 */
    fun shutdown()
    fun sendChat(text: String): Boolean
    fun setStick(east: Float, south: Float)
    fun setMovement(mask: Int)
    fun clickMenu(slot: Int): Boolean
    fun closeMenu()

    /**
     * 서버 메뉴(1.21.6+ 빠른 동작·일시 정지 화면 다이얼로그) 열기 — 메뉴 창으로 열려 메뉴 소식이 온다 (3.9.5).
     * 있는지는 상태의 `serverMenu`. 예전 접속용 서버는 이 소식을 모르고 무시한다 (`LINK_VERSION` 4 그대로)
     */
    fun openServerMenu(): Boolean
    fun requestSuggestions(text: String, callback: (CommandSuggestions?) -> Unit): Boolean
    fun traffic(): Traffic?

    /** 지금 위치. 접속해 있고 걸을 수 있을 때만 (아니면 null) */
    fun position(): Wire.Pos?

    // ---- 조작 (3.1.0, LINK_VERSION 2)
    fun setSneak(on: Boolean)

    /** 손이 닿는 문 ([doorAimKind]), 없으면 null */
    fun doorAim(): String?

    /**
     * 문 우클릭. 답은 [callback] 으로 한 번 (보냈으면 1.5초 뒤 확인까지, 답을 못 받으면 null). false = 보내지 못함.
     * [after] 가 있으면 그 녹음을 그 틱까지 재생한 뒤에 문을 고르고 누른다 (화면이 먼저 걸으므로 — 이미 닫힌 녹음이면 바로)
     */
    fun useDoor(after: TapeSpot?, callback: (DoorReply?) -> Unit): Boolean

    /** 지금 누를 NPC (손이 닿는 것이 없거나 문이 더 먼저면 null). 3.14.0 — 예전 접속용 서버는 아래 [useNpc] 까지 모르고 무시한다 (`LINK_VERSION` 4 그대로) */
    fun npcAim(): NpcRef?

    /** NPC 우클릭. [id] = 누를 NPC 의 번호, 답은 엔진 NpcUse 의 이름으로 한 번 (답을 못 받으면 null). [after] 와 false 는 [useDoor] 와 같다 */
    fun useNpc(id: Int, after: TapeSpot?, callback: (String?) -> Unit): Boolean

    /**
     * 서버 창의 그림에서 누르기 (3.16.0): 소식에 온 창의 [id]·[rev] 와 누르는 번호 [k]. 답은 엔진의 "sent"·"changed"·"closed" 로 한 번 (답을 못 받으면 null).
     * false = 보내지 못함. 예전 접속용 서버는 창 소식을 보내지 않고 이 말도 모르고 무시한다 (`LINK_VERSION` 4 그대로)
     */
    fun pressWindow(id: Int, rev: Int, k: Int, callback: (String?) -> Unit): Boolean

    /** 창 0 의 칸 번호 (9~45). 핫바 칸이면 그 칸을 들고, 가방 칸이면 든 칸과 바꿔 쓴다 */
    fun useItem(slot: Int): Boolean

    /** 창 0 의 칸 번호 (5~45). [all] = 묶음 전체 */
    fun dropItem(slot: Int, all: Boolean): Boolean

    // ---- 지도 (3.4.0, LINK_VERSION 3)

    /**
     * 위에서 본 지도. 답은 [callback] 으로 한 번 — null = 보여 줄 것이 없음(연결 없음·발밑 지형을 아직 못 받음).
     * 만든 지도의 key 가 [known] 과 같으면 격자는 빼고 위치·플레이어·문만, 발 둘레 지형의 열쇠가 [nearKnown] 과 같으면 지형도 뺀다.
     * false = 물을 수 없음(연결이 끊김, 만드는 줄이 가득). 물은 뒤 3초 동안은 [LaunchHooks.motion] 도 온다
     */
    fun mapView(radius: Int, known: String?, nearKnown: String?, callback: (MapView?) -> Unit): Boolean

    // ---- 입력 녹음 (3.7.0, LINK_VERSION 4)

    /** 화면이 먼저 걷고 보낸 녹음 조각. 녹음이 열려 있는 동안은 [setStick]·[setMovement]·[setSneak] 을 무시한다. false = 걸을 수 없음(접속 중이 아님) */
    fun steer(piece: TapePiece): Boolean

    /** 지금 녹음을 재생하는 중인지 */
    fun steering(): Boolean
}

interface Runner {
    /** 내장 실행기는 "local", 접속용 서버는 그 서버의 이름 */
    val id: String
    val remote: Boolean

    /** 동시에 돌릴 수 있는 잠수 수 */
    val capacity: Int
    fun launch(req: LaunchRequest, events: SessionListener, hooks: LaunchHooks): RunHandle
}

/** 이 프로그램 안에서 바로 돌리는 실행기 (본 서버의 내장 실행기, 접속용 서버의 실행부가 같이 쓴다) */
class LocalRunner(
    override val id: String,
    override val capacity: Int,
    private val engineDir: File,
    private val allowPrivateTargets: Boolean,
    private val log: CoreLog,
) : Runner {
    override val remote = false

    override fun launch(req: LaunchRequest, events: SessionListener, hooks: LaunchHooks): RunHandle {
        val s = AfkSession(
            engineDir, req.entry.sessionConfig(), { forceRefresh -> hooks.credentials(forceRefresh) }, events, log,
            targetFilter = { target ->
                // 내부망·이 컴퓨터 주소 검사는 실제로 접속하는 이 컴퓨터 기준으로 한다
                val t = NetGuard.filter(target, allowPrivateTargets)
                hooks.claimTarget(t.connectHost, t.connectPort)
                t
            },
        )
        s.start()
        return LocalHandle(s, hooks)
    }

    private class LocalHandle(private val s: AfkSession, private val hooks: LaunchHooks) : RunHandle {
        companion object {
            /** 문을 누른 뒤 1.5초 확인을 기다리는 곳 (실행기 전체에 하나) */
            private val doorChecks = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "door-check").apply { isDaemon = true } }

            /** 지도를 만드는 곳 (실행기 전체에 하나, 기다리는 줄 64개 — 가득이면 [mapView] 가 false) */
            private val mapBuilder = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64)) { r ->
                Thread(r, "jamsu-map").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
            }

            /** 지도에 찍는 다른 플레이어 수 상한 */
            private const val MAP_PLAYERS = 200

            /** 마지막 조각을 받거나 재생한 뒤 이만큼은 소식을 더 본다 (녹음이 닫힌 것과 멈춘 자리까지 알리게) */
            private const val AFTER_TAPE_MS = 3000L

            /** 움직임 소식을 볼 잠수: 보고 있거나 녹음을 재생하는 것만 */
            private val moving: MutableSet<LocalHandle> = ConcurrentHashMap.newKeySet()

            init {
                // 움직임 소식을 만드는 곳 (실행기 전체에 하나, 0.1초마다)
                Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jamsu-motion").apply { isDaemon = true } }.scheduleAtFixedRate({
                    for (h in moving) try {
                        h.pumpMotion()
                    } catch (t: Throwable) {
                        // 잠수 하나의 오류가 다른 잠수의 소식을 막지 않게
                        Log.w("움직임 소식 오류", t)
                    }
                }, 100, 100, TimeUnit.MILLISECONDS)
            }

            /** 움직임 소식과 지도 답의 시계. 컴퓨터 시각을 맞춰도 뒤로 가지 않는다 */
            private fun clock() = System.nanoTime() / 1_000_000
        }

        /** 이 잠수의 지도 (창이 여럿이어도 같이 쓴다) */
        private val mapCache = MapCache()
        private val nearCache = NearCache()

        /**
         * 무엇을 알렸는지. 시계와 상태를 읽는 일도 모두 이 잠금 안에서 **시계 → 상태** 순서로 한다 —
         * 그래야 지도 답과 움직임 소식 가운데 `t` 가 큰 쪽이 늘 새 값이다
         */
        private val feed = MotionFeed()

        /** 마지막으로 녹음 조각을 받거나 재생한 때 ([feed] 잠금 안에서) */
        private var tapedAt = clock() - AFTER_TAPE_MS

        override fun stop() = s.stop()
        override fun shutdown() = s.shutdown()
        override fun sendChat(text: String) = s.sendChat(text)
        override fun setStick(east: Float, south: Float) { if (!steering()) s.setStick(east, south) }
        override fun setMovement(mask: Int) { if (!steering()) s.setMovement(mask) }
        override fun clickMenu(slot: Int) = s.clickMenu(slot)
        override fun closeMenu() = s.closeMenu()
        override fun openServerMenu() = s.openServerMenu()
        override fun requestSuggestions(text: String, callback: (CommandSuggestions?) -> Unit) = s.requestSuggestions(text, callback)
        override fun traffic(): Traffic = s.traffic

        override fun position(): Wire.Pos? {
            val c = s.liveConnection ?: return null
            if (!c.canWalk) return null
            return Wire.Pos(c.currentX, c.currentY, c.currentZ, c.worldName)
        }

        override fun setSneak(on: Boolean) { if (!steering()) s.setSneak(on) }
        override fun doorAim(): String? = s.liveConnection?.doorTarget()?.let { doorAimKind(it.door.byHand, it.door.open) }

        override fun useDoor(after: TapeSpot?, callback: (DoorReply?) -> Unit): Boolean {
            afterWalk(after, callback) { pressDoor(callback) }
            return true
        }

        /** 화면의 녹음에서 [after] 까지 걸은 뒤에 [press] (차례가 없으면 바로). 그때 오류가 나면 답은 null */
        private fun <T> afterWalk(after: TapeSpot?, callback: (T?) -> Unit, press: () -> Unit) {
            val c = s.liveConnection
            if (after == null || c == null) press() else c.afterTape(after.run, after.tick) {
                try {
                    press()
                } catch (t: Throwable) {
                    Log.w("누르지 못했습니다", t)
                    callback(null)
                }
            }
        }

        private fun pressDoor(callback: (DoorReply?) -> Unit) {
            val pressedAt = System.currentTimeMillis()
            val r = s.useDoor()
            val t = r.target
            if (r.result != DoorUse.SENT || t == null) {
                callback(DoorReply(r.result.name))
                return
            }
            // 앱의 MapPanel.checkDoorLater 와 같은 확인: 1.5초 뒤 가방 옮기기가 실패했거나 문의 열림이 그대로면 알린다
            val iron = !t.door.byHand
            doorChecks.schedule({
                val check = try {
                    val c = s.liveConnection
                    when {
                        c == null -> null
                        c.doorStashFailedAt >= pressedAt -> "stash_failed"
                        Doors.of(c.world.stateAt(t.x, t.y, t.z))?.open == t.door.open -> if (t.door.open) "not_closed" else "not_opened"
                        else -> null
                    }
                } catch (e: Throwable) {
                    null
                }
                callback(DoorReply(DoorUse.SENT.name, check, iron))
            }, 1500, TimeUnit.MILLISECONDS)
        }

        override fun npcAim(): NpcRef? = s.liveConnection?.npcTarget()?.npc?.let { NpcRef(it.id, it.name) }

        override fun pressWindow(id: Int, rev: Int, k: Int, callback: (String?) -> Unit): Boolean {
            s.pressWindow(id, rev, k, callback)
            return true
        }

        override fun useNpc(id: Int, after: TapeSpot?, callback: (String?) -> Unit): Boolean {
            afterWalk(after, callback) { s.useNpc(id) { callback(it.name) } }
            return true
        }

        override fun useItem(slot: Int) = s.useItem(slot)
        override fun dropItem(slot: Int, all: Boolean) = s.dropItem(slot, all)

        override fun mapView(radius: Int, known: String?, nearKnown: String?, callback: (MapView?) -> Unit): Boolean = try {
            mapBuilder.execute {
                val v = try {
                    buildMap(radius, known, nearKnown)
                } catch (t: Throwable) {
                    Log.w("지도를 만들지 못했습니다", t)
                    null
                }
                callback(v)
            }
            true
        } catch (e: RejectedExecutionException) {
            false
        }

        private fun buildMap(radius: Int, known: String?, nearKnown: String?): MapView? {
            val c = s.liveConnection ?: return null
            if (!c.canWalk) return null
            val x = c.currentX
            val y = c.currentY
            val z = c.currentZ
            val name = c.worldName
            val (key, grid) = mapCache.get(c.world, name, floor(x).toInt(), floor(z).toInt(), floor(y).toInt(), radius, System.currentTimeMillis(), known)
            val door = c.doorTarget()
            val npcs = c.world.npcs.near(x, y, z).map { MapNpc(it.id, it.name, it.x, it.z) }
            val npc = c.npcTarget()?.npc?.id
            return synchronized(feed) {
                val now = clock()
                feed.watch(now)
                moving += this
                val me = c.moveState
                val near = near(c, me, now)
                MapView(
                    key, x, y, z, c.currentYaw, name, playersNear(c), door?.x, door?.z, grid,
                    now, me, near?.key, near?.takeIf { it.key != nearKnown }, npcs, npc,
                )
            }
        }

        /** 내 발 높이에서 위아래 5칸 안의 다른 플레이어만 (앱 v2.5.1 과 같음) */
        private fun playersNear(c: McConnection): List<MapPlayer> {
            val y = c.currentY
            return c.world.players.values.asSequence().filter { abs(it.y - y) <= 5.0 }.take(MAP_PLAYERS)
                .map { MapPlayer(it.id, it.uuid.toString(), it.x, it.z) }.toList()
        }

        private fun near(c: McConnection, me: MoveState?, now: Long) = me?.let { nearCache.get(c.world, it.x, it.y, it.z, now) }

        override fun steer(piece: TapePiece): Boolean {
            if (s.liveConnection?.offerTape(piece.run, piece.from, piece.frames, piece.end) != true) return false
            synchronized(feed) {
                tapedAt = clock()
                moving += this
            }
            return true
        }

        override fun steering(): Boolean = s.liveConnection?.moveState?.run != null

        private fun pumpMotion() {
            val m = synchronized(feed) {
                val now = clock()
                val c = s.liveConnection
                val me = c?.moveState
                if (me?.run != null) tapedAt = now
                val watched = feed.watched(now)
                if (!watched && now - tapedAt >= AFTER_TAPE_MS) {
                    moving -= this
                    return
                }
                feed.next(now, me, if (watched && c != null) near(c, me, now)?.key else null) { c?.let { playersNear(it) } ?: emptyList() }
            }
            if (m != null) hooks.motion(m)
        }
    }
}

/**
 * 잠수를 어느 실행기에 맡길지 고른다. 실행기마다 지금 몇 개를 돌리는지, 어느 마인크래프트 서버에 몇 개가 들어가 있는지 여기서 센다.
 * (서버별 "전체" 인원 제한은 SessionManager 가 따로 센다 — 실행기를 늘려도 그 합계는 늘지 않는다)
 */
class Scheduler {
    private val runners = LinkedHashMap<String, Runner>()

    // 실행기 id → 주소 키 → 그 실행기에서 그 서버에 들어가 있는 잠수 수
    private val counts = HashMap<String, HashMap<String, Int>>()

    /** 같은 id 가 이미 있으면 넣지 않고 false */
    @Synchronized
    fun add(r: Runner): Boolean {
        if (runners.containsKey(r.id)) return false
        runners[r.id] = r
        return true
    }

    @Synchronized
    fun remove(id: String): Runner? {
        counts.remove(id)
        return runners.remove(id)
    }

    @Synchronized
    fun runners(): List<Runner> = runners.values.toList()

    @Synchronized
    fun load(runnerId: String): Int = counts[runnerId]?.values?.sum() ?: 0

    @Synchronized
    fun onTarget(runnerId: String, addressKey: String): Int = counts[runnerId]?.get(addressKey) ?: 0

    /**
     * 자리가 남은 실행기 중에서 고른다. 없으면 null.
     *  1) 같은 마인크래프트 서버에 이미 들어가 있는 잠수가 가장 적은 곳 (한 서버의 인원을 여러 컴퓨터에 고르게 나눈다)
     *  2) 남은 자리 비율이 가장 큰 곳
     *  3) 같으면 내장 실행기 (사이에 통신이 없어 반응이 빠르다)
     */
    @Synchronized
    fun pick(addressKey: String): Runner? =
        runners.values.filter { it.capacity - load(it.id) > 0 }.minWithOrNull(
            compareBy<Runner> { onTarget(it.id, addressKey) }
                .thenByDescending { (it.capacity - load(it.id)).toDouble() / it.capacity }
                .thenBy { it.remote },
        )

    @Synchronized
    fun placed(runnerId: String, addressKey: String) {
        counts.getOrPut(runnerId) { HashMap() }.merge(addressKey, 1, Int::plus)
    }

    @Synchronized
    fun released(runnerId: String, addressKey: String) {
        val m = counts[runnerId] ?: return
        val n = m[addressKey] ?: return
        if (n <= 1) m.remove(addressKey) else m[addressKey] = n - 1
        if (m.isEmpty()) counts.remove(runnerId)
    }
}

/**
 * 잠수 하나를 "다른 실행기로 다시 배정"한 횟수 제한 ([windowMs] 안에 [max] 번까지).
 * 다시 배정하면 엔진의 재접속 보호 카운터가 처음부터 시작하므로, 접속용 서버가 계속 끊겼다 붙었다 할 때 로그인이 끝없이 반복되지 않게 한다.
 */
class ReplaceBudget(private val max: Int = 3, private val windowMs: Long = 600_000L) {
    private val used = ArrayDeque<Long>()

    /** 쓸 수 있으면 한 번 쓰고 true. 이미 다 썼으면 false (쓰지 않는다) */
    @Synchronized
    fun tryUse(now: Long): Boolean {
        while (used.isNotEmpty() && now - used.first() > windowMs) used.removeFirst()
        if (used.size >= max) return false
        used.addLast(now)
        return true
    }
}
