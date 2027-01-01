package kr.jamsuham.cloud

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.Wire
import kr.jamsuham.core.cloud.arr
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 계정 하나 = 마인크래프트 계정 하나. [auth] 는 암호화한 마이크로소프트 로그인 정보 */
data class AccountRec(
    val uuid: String,
    val name: String,
    val createdAt: Long,
    val lastLoginAt: Long,
    val auth: String?,
    /** 시험용 닉네임 로그인 계정 */
    val dev: Boolean = false,
    /** v2 에서 프리미엄이 아닌 것을 처음 본 시각. 옮기기가 회원의 lapsedAt 으로 옮기고, v3 에서는 회원 것을 쓴다 */
    val lapsedAt: Long? = null,
    /** 이 계정이 속한 회원 (v2 에서 옮기기 전에는 null) */
    val memberId: String? = null,
)

/** 회원 하나 = 마이크로소프트 로그인 한 사람. 마인크래프트 계정 여러 개를 가진다 */
data class MemberRec(
    val id: String,
    val createdAt: Long,
    val lastLoginAt: Long,
    val name: String,
    val termsVersion: Int = 0,
    val termsAt: Long? = null,
    /** "over14" (3.11.2~, 나이를 고르지 않는다) | "adult" | "minor_consent" */
    val ageGroup: String? = null,
    val ageAt: Long? = null,
    val licenseUntil: Long? = null,
    val sessions: Int = 0,
    val suspended: Boolean = false,
    val suspendReason: String? = null,
    val lapsedAt: Long? = null,
    val ledgerSeq: Long = 0,
    /** 화면 설정 (3.6.0, [WebSettings]) — 회원이 바꾼 키만. 내보낼 때는 [WebSettings.clean] 을 거친다 */
    val settings: JsonObject? = null,
    /** 주인이 화면에서 관리자로 추가한 때와 추가한 사람("admin:<uuid>") — null 이면 관리자가 아니다 (3.9.0, 권한은 [Roles] 가 정한다) */
    val staffSince: Long? = null,
    val staffBy: String? = null,
) {
    companion object {
        const val FOREVER = Long.MAX_VALUE
    }
}

/** 로그인한 기기(브라우저·앱) 하나. 토큰 자체는 저장하지 않고 해시만 둔다 */
data class TokenRec(
    val hash: String,
    val uuid: String,
    /** web / app / game (마인크래프트 모드, 3.10.0 — 할 수 있는 것은 HttpLink.kt 의 gameMay) */
    val kind: String,
    /** "웹 · Chrome", "앱 · SM-S911N", "게임 · 26.4.1 (Windows)" 같은 표시 이름 */
    val label: String,
    val createdAt: Long,
    @Volatile var lastSeenAt: Long,
    val memberId: String? = null,
    /** 이 게임 기기에서 운영 기능을 쓰게 했는지 (3.10.0, 웹에서만 켠다). 실제로 쓸 수 있는지는 권한([Roles])도 함께 본다 */
    val ops: Boolean = false,
    /** 이 게임을 이은 코드를 만든 앱의 토큰 해시 (3.11.2, 웹에서 만든 코드로 이었으면 null) — 그 앱을 웹에서 로그아웃시키면 이 게임도 함께 ([DataStore.revokeDevice]) */
    val by: String? = null,
    /** 이 폰의 푸시 등록 (3.15.0, 앱만) */
    val push: PushRec? = null,
)

/** 한 회원(v2 에서는 계정)의 서버 목록과 "잠수 중이어야 하는 서버" (서버 컴퓨터가 다시 켜지면 이어서 접속). [accounts] = 서버 id → 마인크래프트 uuid */
class ServerFile(
    val entries: LinkedHashMap<String, CloudEntry> = LinkedHashMap(),
    val running: LinkedHashSet<String> = LinkedHashSet(),
    val accounts: HashMap<String, String> = HashMap(),
    /** 서버 id → 버리기 잠금 열쇠 (ItemNames.lockKey, 3.1.0) */
    val locks: HashMap<String, LinkedHashSet<String>> = HashMap(),
    /** 채팅 기록을 켠 서버 id (3.3.0, 기본은 꺼짐 — 개인정보처리방침: 이용자가 켠 서버에 한해) */
    val chatLog: LinkedHashSet<String> = LinkedHashSet(),
    /** 차단한 사람들 (3.3.0, 회원 단위 — 서버를 지워도 남고, 탈퇴하면 이 파일과 함께 지운다) */
    val blocks: ArrayList<BlockRec> = ArrayList(),
    /** 서버 id → 웨이포인트 (3.4.0, 서버를 지우면 함께 지운다) */
    val waypoints: HashMap<String, ArrayList<WaypointRec>> = HashMap(),
    /** 리소스팩 그림 글자를 끈 서버 id (3.5.0, 기본은 켜짐 — 서버를 지우면 함께 지운다) */
    val packOff: LinkedHashSet<String> = LinkedHashSet(),
    /** 서버 id → 그 클라우드 잠수에 들어와 있는 폰들의 토큰 해시 (3.12.0, 들어온 순서. 꺼진 뒤에도 다음에 켤 때까지 남는다 — 서버를 지우면 함께 지운다) */
    val phones: HashMap<String, LinkedHashSet<String>> = HashMap(),
)

/** 웨이포인트 하나 (3.4.0). [world] 가 비면 어느 월드에서나 보인다(앱의 "월드 미지정"), [color] = 0xRRGGBB */
data class WaypointRec(val id: String, val name: String, val world: String, val x: Int, val y: Int, val z: Int, val color: Int)

/** 서버 하나에 둘 수 있는 웨이포인트 수 */
const val MAX_WAYPOINTS_PER_SERVER = 100

private const val MAX_WAYPOINT_NAME = 30
private const val MAX_WAYPOINT_WORLD = 64
private const val WAYPOINT_XZ = 30_000_000
private const val WAYPOINT_Y = 2048
private val WAYPOINT_ID = Regex("^[A-Za-z0-9_-]{1,32}$")

/** 웨이포인트 id 모양인지 (서버가 만든 12자, 손으로 고친 파일도 32자까지) */
fun isWaypointId(id: String?): Boolean = id != null && WAYPOINT_ID.matches(id)

/** [n] 글자로 자른다 — 둘로 된 글자(이모지 등)를 반으로 자르지 않게 */
private fun cut(s: String, n: Int): String = if (s.length <= n) s else s.substring(0, if (s[n - 1].isHighSurrogate()) n - 1 else n)

/** 웨이포인트 이름: 제어 글자를 빼고 앞뒤 빈칸을 지운 뒤 30자로. 비면 null */
fun cleanWaypointName(name: String): String? = name.filterNot { it.isISOControl() }.trim().let { cut(it, MAX_WAYPOINT_NAME).trimEnd() }.ifEmpty { null }

/** 웨이포인트 월드: 제어 글자를 빼고 64자까지 (비어도 된다) */
fun cleanWaypointWorld(world: String): String = cut(world.filterNot { it.isISOControl() }.trim(), MAX_WAYPOINT_WORLD).trimEnd()

/** 좌표(x·z ±30,000,000, y ±2048)와 색(0~0xFFFFFF)이 맞는 범위인지 */
fun waypointInRange(x: Int, y: Int, z: Int, color: Int): Boolean =
    x in -WAYPOINT_XZ..WAYPOINT_XZ && z in -WAYPOINT_XZ..WAYPOINT_XZ && y in -WAYPOINT_Y..WAYPOINT_Y && color in 0..0xFFFFFF

fun waypointJson(w: WaypointRec): JsonObject = JsonObject().apply {
    addProperty("id", w.id); addProperty("name", w.name); addProperty("world", w.world)
    addProperty("x", w.x); addProperty("y", w.y); addProperty("z", w.z); addProperty("color", w.color)
}

/** [waypointJson] 의 반대. 이 프로그램이 만들지 않는 것(이상한 id·빈 이름·범위 밖·소수)은 null */
private fun parseWaypoint(el: JsonElement): WaypointRec? {
    val o = el as? JsonObject ?: return null
    fun int(k: String): Int? = o.get(k)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asDouble
        ?.takeIf { it == Math.floor(it) && Math.abs(it) <= Int.MAX_VALUE }?.toInt()
    val id = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { isWaypointId(it) } ?: return null
    val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.let { cleanWaypointName(it) } ?: return null
    val world = o.get("world")?.takeIf { it.isJsonPrimitive }?.asString?.let { cleanWaypointWorld(it) } ?: ""
    val x = int("x") ?: return null
    val y = int("y") ?: return null
    val z = int("z") ?: return null
    val color = int("color") ?: return null
    return if (waypointInRange(x, y, z, color)) WaypointRec(id, name, world, x, y, z, color) else null
}

/** 차단한 사람 한 명. 판단은 이름으로 한다 (uuid 는 접속자 목록에서 알 수 있었을 때만 — 확인용) */
data class BlockRec(val name: String, val uuid: String?, val at: Long)

/** 회원 한 명이 차단할 수 있는 사람 수 */
const val MAX_BLOCKS = 500

/** 차단할 이름의 최대 길이 (마인크래프트 닉네임은 16자지만 별명·접두사를 붙이는 서버가 있다) */
const val MAX_BLOCK_NAME = 32

private val BLOCK_UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/** 차단할 이름을 다듬는다: 앞뒤 빈칸을 빼고 1~[MAX_BLOCK_NAME]자, 제어 글자·§ 가 없어야 한다 (아니면 null) */
fun cleanBlockName(name: String): String? {
    val n = name.trim()
    if (n.isEmpty() || n.length > MAX_BLOCK_NAME || n.any { it < ' ' || it == '\u007f' || it == '§' }) return null
    return n
}

/** 차단에 같이 적을 uuid (모양이 맞을 때만) */
fun cleanBlockUuid(uuid: String?): String? = uuid?.trim()?.takeIf { BLOCK_UUID.matches(it) }?.lowercase()

/** 서버 하나에 둘 수 있는 버리기 잠금 수 */
const val MAX_LOCKS_PER_SERVER = 200

/** 버리기 잠금 열쇠의 최대 길이. 아이템 이름은 마인크래프트 서버가 정하므로(수만 자도 됨) 넘으면 해시로 바꾼다 */
const val MAX_LOCK_KEY = 256

/** 저장·비교에 쓰는 잠금 열쇠 (ItemNames.lockKey 가 길면 "#" + SHA-256) — 만들 때 한 번 묶어서, 다시 읽어도 같은 열쇠 */
fun boundedLockKey(key: String): String = if (key.length <= MAX_LOCK_KEY) key else "#" + sha256Hex(key)

/**
 * 디스크 저장소. JSON 파일 몇 개로 충분한 규모다 (회원 수백 명).
 *   members/<id>.json     회원
 *   accounts/<uuid>.json  마인크래프트 계정 + 암호화한 로그인 정보
 *   servers/<회원 id>.json 서버 목록 + 서버별 계정 + 잠수 중 표시
 *   tokens.json           로그인한 기기들 (토큰 해시, 회원 것)
 */
class DataStore(private val dir: File) {
    private val gson = Gson()
    private val accountsDir = File(dir, "accounts").apply { mkdirs() }
    private val serversDir = File(dir, "servers").apply { mkdirs() }
    private val tokensFile = File(dir, "tokens.json")
    private val membersDir = File(dir, "members").apply { mkdirs() }

    private val members = ConcurrentHashMap<String, MemberRec>()
    private val accounts = ConcurrentHashMap<String, AccountRec>()
    private val tokens = ConcurrentHashMap<String, TokenRec>()
    private val servers = ConcurrentHashMap<String, ServerFile>()
    @Volatile private var tokensDirty = false

    init {
        accountsDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            try {
                val a = gson.fromJson(f.readText(), AccountRec::class.java)
                if (a?.uuid != null) accounts[a.uuid] = a
            } catch (t: Throwable) {
                Log.w("계정 파일을 읽지 못했습니다: ${f.name}", t)
            }
        }
        membersDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            try {
                val m = gson.fromJson(f.readText(), MemberRec::class.java)
                if (m?.id != null) members[m.id] = m
            } catch (t: Throwable) {
                Log.w("회원 파일을 읽지 못했습니다: ${f.name}", t)
            }
        }
        if (tokensFile.exists()) {
            try {
                for (el in JsonParser.parseString(tokensFile.readText()).asJsonArray) {
                    val t = gson.fromJson(el, TokenRec::class.java)
                    if (t?.hash == null) continue
                    // 회원의 기기는 그 회원이 있을 때만. 회원이 없는 v2 기기는 계정이 있으면 남긴다 (켤 때 옮기기가 회원에 붙이거나 지운다)
                    val keep = if (t.memberId != null) members.containsKey(t.memberId) else accounts.containsKey(t.uuid)
                    if (keep) tokens[t.hash] = t
                }
            } catch (t: Throwable) {
                Log.w("tokens.json 을 읽지 못했습니다", t)
            }
        }
    }

    // ------------------------------------------------------------ 회원

    fun member(id: String): MemberRec? = members[id]

    fun allMembers(): List<MemberRec> = members.values.toList()

    /** 회원 파일을 쓰고 지우는 일을 한 번에 하나씩 (밖에서 읽어 둔 옛 값으로 덮어쓰거나, 지운 회원을 되살리지 않게) */
    private val memberLock = Any()

    /** 새 회원을 저장한다. 있는 회원을 고칠 때는 [updateMember] */
    fun saveMember(m: MemberRec) {
        synchronized(memberLock) {
            members[m.id] = m
            File(membersDir, "${m.id}.json").writeAtomic(gson.toJson(m))
        }
    }

    /** 회원을 잠금 안에서 다시 읽어 [change] 를 적용하고 저장한다. 그 사이 지워졌으면 아무것도 쓰지 않고 null */
    fun updateMember(id: String, change: (MemberRec) -> MemberRec): MemberRec? {
        synchronized(memberLock) {
            val cur = members[id] ?: return null
            val next = change(cur)
            members[id] = next
            File(membersDir, "$id.json").writeAtomic(gson.toJson(next))
            return next
        }
    }

    /** 그 회원의 마인크래프트 계정들, 만든 순서 */
    fun accountsOf(memberId: String): List<AccountRec> = accounts.values.filter { it.memberId == memberId }.sortedBy { it.createdAt }

    /** 회원과 그 회원의 서버 목록·기기를 지운다 (계정 파일은 MsAuth.deleteAccount 로 먼저 지운다) */
    fun deleteMember(id: String) {
        synchronized(memberLock) {
            members.remove(id)
            File(membersDir, "$id.json").delete()
        }
        servers.remove(id)
        File(serversDir, "$id.json").delete()
        if (tokens.values.removeIf { it.memberId == id }) saveTokensNow()
    }

    // ------------------------------------------------------------ 계정

    fun account(uuid: String): AccountRec? = accounts[uuid]

    fun accountCount(): Int = accounts.size

    fun allAccounts(): List<AccountRec> = accounts.values.toList()

    fun saveAccount(a: AccountRec) {
        accounts[a.uuid] = a
        File(accountsDir, "${a.uuid}.json").writeAtomic(gson.toJson(a))
    }

    /** 계정 파일(로그인 정보)만 지운다. 서버 목록·기기는 회원 것이라 그대로 둔다 */
    fun deleteAccount(uuid: String) {
        accounts.remove(uuid)
        File(accountsDir, "$uuid.json").delete()
    }

    // ------------------------------------------------------------ 기기(토큰)

    /**
     * 새 토큰을 만들어 돌려준다 (원문은 이때 한 번만 알 수 있다). [uuid] 는 이 기기가 로그인할 때 쓴 마인크래프트 계정.
     * 기기를 너무 많이 쌓아 두지 않으므로(회원당 가장 최근 10개) 밀려난 기기들의 해시도 같이 돌려준다 → 그 기기의 실시간 연결을 끊는다.
     */
    fun issueToken(memberId: String, uuid: String, kind: String, label: String, by: String? = null): Pair<String, List<String>> {
        val token = randomToken()
        val now = System.currentTimeMillis()
        tokens[sha256Hex(token)] = TokenRec(sha256Hex(token), uuid, kind, label.take(60), now, now, memberId, by = by)
        val mine = tokens.values.filter { it.memberId == memberId }.sortedByDescending { it.lastSeenAt }
        val evicted = mine.drop(10).map { it.hash }
        for (h in evicted) tokens.remove(h)
        saveTokensNow()
        return token to evicted
    }

    /** 이 기기(토큰 해시)가 아직 로그인돼 있는지 */
    fun tokenAlive(hash: String): Boolean = tokens.containsKey(hash)

    /** 토큰 해시로 지금 저장된 기기를 찾는다 */
    fun tokenOf(hash: String): TokenRec? = tokens[hash]

    /** 회원의 기기 하나 ([id] = 해시 앞 12자) */
    private fun device(memberId: String, id: String): TokenRec? =
        if (id.length < 12) null else tokens.values.firstOrNull { it.memberId == memberId && it.hash.startsWith(id) }

    /**
     * 회원의 기기 하나를 로그아웃시킨다 ([id] = 해시 앞 12자). 폰 앱이면 그 폰에서 만든 코드로 이은 게임도 함께 —
     * 잃어버린 폰을 주운 사람이 자기 게임을 이어 두었을 수 있다. 로그아웃시킨 해시들(그 기기가 맨 앞), 없으면 null
     */
    fun revokeDevice(memberId: String, id: String): List<String>? {
        val t = device(memberId, id) ?: return null
        tokens.remove(t.hash) // 먼저 — 이 뒤로는 그 폰의 코드로 이을 수 없다 (HttpLink.kt 의 link/claim)
        val games = tokens.values.filter { it.memberId == memberId && it.by == t.hash }.map { it.hash }
        for (h in games) tokens.remove(h)
        saveTokensNow()
        return listOf(t.hash) + games
    }

    /** 게임 기기 하나에서 운영 기능을 쓰게 할지 ([id] = 해시 앞 12자). 게임 기기가 아니거나 없으면 null */
    fun setOps(memberId: String, id: String, on: Boolean): TokenRec? {
        val t = device(memberId, id)?.takeIf { it.kind == "game" } ?: return null
        val saved = tokens.computeIfPresent(t.hash) { _, cur -> cur.copy(ops = on) } ?: return null
        saveTokensNow()
        return saved
    }

    /** 이 회원의 모든 기기에서 운영 허용을 끈다 (관리자에서 빠졌을 때) */
    fun clearOps(memberId: String) {
        if (tokens.values.any { it.memberId == memberId && it.ops }) rewriteTokens { if (it.memberId == memberId && it.ops) it.copy(ops = false) else it }
    }

    /** 이 기기의 푸시 등록을 바꾼다 (null = 지움, [only] 가 있으면 지금 그 번호로 등록돼 있을 때만). 한 폰은 한 기기에만 — 다른 회원으로 다시 연결한 폰의 앞 등록은 지운다 */
    fun setPush(hash: String, rec: PushRec?, only: String? = null) {
        var changed = false
        tokens.computeIfPresent(hash) { _, t ->
            if (t.push == rec || only != null && t.push?.fid != only) t else t.copy(push = rec).also { changed = true }
        }
        if (rec != null) for (t in tokens.values) if (t.hash != hash && t.push?.fid == rec.fid) {
            tokens.computeIfPresent(t.hash) { _, cur -> cur.copy(push = null) }
            changed = true
        }
        if (changed) saveTokensNow()
    }

    fun findToken(token: String): TokenRec? {
        val t = tokens[sha256Hex(token)] ?: return null
        val now = System.currentTimeMillis()
        // 90일 동안 안 쓴 기기는 로그아웃 처리
        if (now - t.lastSeenAt > 90L * 86_400_000) {
            tokens.remove(t.hash)
            tokensDirty = true
            return null
        }
        if (now - t.lastSeenAt > 600_000) {
            t.lastSeenAt = now
            tokensDirty = true
        }
        return t
    }

    fun revokeToken(hash: String) {
        if (tokens.remove(hash) != null) saveTokensNow()
    }

    fun tokensOf(memberId: String): List<TokenRec> = tokens.values.filter { it.memberId == memberId }

    fun allTokens(): List<TokenRec> = tokens.values.toList()

    /** 기기마다 [f] 로 고치거나(새 값) 지운다(null). 지운 수를 돌려주고 한 번만 저장한다 */
    fun rewriteTokens(f: (TokenRec) -> TokenRec?): Int {
        var dropped = 0
        for (t in tokens.values.toList()) {
            val n = f(t)
            if (n == null) {
                tokens.remove(t.hash)
                dropped++
            } else if (n !== t) {
                tokens[t.hash] = n
            }
        }
        saveTokensNow()
        return dropped
    }

    @Synchronized
    private fun saveTokensNow() {
        tokensDirty = false
        tokensFile.writeAtomic(gson.toJson(tokens.values.toList()))
    }

    /** 마지막 사용 시각 같은 자잘한 변경은 가끔 모아서 저장한다 */
    fun flush() {
        if (tokensDirty) saveTokensNow()
    }

    // ------------------------------------------------------------ 서버 목록

    /** 서버 목록 ([key] = 회원 id, 옮기기 전의 v2 파일은 계정 uuid) */
    fun servers(key: String): ServerFile = servers.getOrPut(key) {
        val f = File(serversDir, "$key.json")
        val sf = ServerFile()
        if (f.exists()) {
            try {
                val o = JsonParser.parseString(f.readText()).asJsonObject
                for (el in o.arr("entries")) {
                    val e = (el as? JsonObject)?.let { Wire.parseEntry(it) } ?: continue
                    sf.entries[e.id] = e
                    (el as JsonObject).get("account")?.takeIf { it.isJsonPrimitive }?.asString?.let { sf.accounts[e.id] = it }
                }
                for (el in o.arr("running")) if (el.isJsonPrimitive) sf.running.add(el.asString)
                (o.get("locks") as? JsonObject)?.entrySet()?.forEach { (id, v) ->
                    if (id !in sf.entries || !v.isJsonArray) return@forEach
                    val set = LinkedHashSet<String>()
                    // 이 프로그램은 MAX_LOCK_KEY 를 넘는 열쇠를 만들지 않는다 — 넘는 것은 손으로 고친 파일이니 버린다 (잘라서 두면 맞지 않는 열쇠가 남음)
                    for (k in v.asJsonArray) if (k.isJsonPrimitive && set.size < MAX_LOCKS_PER_SERVER && k.asString.length <= MAX_LOCK_KEY) set.add(k.asString)
                    if (set.isNotEmpty()) sf.locks[id] = set
                }
                for (el in o.arr("chatLog")) if (el.isJsonPrimitive && el.asString in sf.entries) sf.chatLog.add(el.asString)
                for (el in o.arr("packOff")) if (el.isJsonPrimitive && el.asString in sf.entries) sf.packOff.add(el.asString)
                (o.get("phones") as? JsonObject)?.entrySet()?.forEach { (id, v) ->
                    if (id in sf.entries && v.isJsonArray) sf.phones[id] = v.asJsonArray.filter { it.isJsonPrimitive }.mapTo(LinkedHashSet()) { it.asString }
                }
                // 웨이포인트: 남은 서버의 것만, 서버마다 100개·같은 id 하나
                (o.get("waypoints") as? JsonObject)?.entrySet()?.forEach { (id, v) ->
                    if (id !in sf.entries || !v.isJsonArray) return@forEach
                    val list = ArrayList<WaypointRec>()
                    for (el in v.asJsonArray) {
                        if (list.size >= MAX_WAYPOINTS_PER_SERVER) break
                        val w = parseWaypoint(el) ?: continue
                        if (list.none { it.id == w.id }) list.add(w)
                    }
                    if (list.isNotEmpty()) sf.waypoints[id] = list
                }
                // 이 프로그램이 만들지 않는 것(긴 이름·겹치는 이름·500명 넘게)은 손으로 고친 파일이니 버린다
                for (el in o.arr("blocks")) {
                    val j = el as? JsonObject ?: continue
                    val name = j.get("name")?.takeIf { it.isJsonPrimitive }?.asString?.let { cleanBlockName(it) } ?: continue
                    if (sf.blocks.size >= MAX_BLOCKS || sf.blocks.any { it.name.equals(name, ignoreCase = true) }) continue
                    val at = j.get("at")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: 0L
                    sf.blocks.add(BlockRec(name, cleanBlockUuid(j.get("uuid")?.takeIf { it.isJsonPrimitive }?.asString), at))
                }
            } catch (t: Throwable) {
                Log.w("서버 목록 파일을 읽지 못했습니다: ${f.name}", t)
            }
        }
        sf
    }

    fun saveServers(key: String) {
        val sf = servers[key] ?: return
        val o = JsonObject()
        val entries = JsonArray()
        val running = JsonArray()
        val locks = JsonObject()
        val chatLog = JsonArray()
        val packOff = JsonArray()
        val blocks = JsonArray()
        val waypoints = JsonObject()
        val phones = JsonObject()
        synchronized(sf) {
            for (e in sf.entries.values) {
                val eo = Wire.entry(e)
                sf.accounts[e.id]?.let { eo.addProperty("account", it) }
                entries.add(eo)
            }
            for (r in sf.running) running.add(r)
            for ((id, set) in sf.locks) if (set.isNotEmpty() && id in sf.entries) locks.add(id, JsonArray().also { a -> set.forEach { a.add(it) } })
            for (id in sf.chatLog) if (id in sf.entries) chatLog.add(id)
            for (id in sf.packOff) if (id in sf.entries) packOff.add(id)
            for (b in sf.blocks) blocks.add(JsonObject().apply { addProperty("name", b.name); b.uuid?.let { addProperty("uuid", it) }; addProperty("at", b.at) })
            for ((id, list) in sf.waypoints) if (list.isNotEmpty() && id in sf.entries) waypoints.add(id, JsonArray().also { a -> list.forEach { a.add(waypointJson(it)) } })
            for ((id, set) in sf.phones) if (set.isNotEmpty() && id in sf.entries) phones.add(id, JsonArray().also { a -> set.forEach { a.add(it) } })
        }
        o.add("entries", entries)
        o.add("running", running)
        o.add("locks", locks)
        o.add("chatLog", chatLog)
        o.add("packOff", packOff)
        o.add("blocks", blocks)
        o.add("waypoints", waypoints)
        o.add("phones", phones)
        File(serversDir, "$key.json").writeAtomic(o.toString())
    }

    /** 서버 목록 파일 하나를 지우고 캐시에서도 뺀다 (옛 v2 파일 정리용) */
    fun dropServers(key: String) {
        servers.remove(key)
        File(serversDir, "$key.json").delete()
    }

    fun hasServersFile(key: String): Boolean = File(serversDir, "$key.json").exists()

    /** 서버 컴퓨터가 켜질 때: 잠수 중이던 (회원 id, 서버 id) 들 */
    fun runningAtBoot(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (m in members.values) {
            val sf = servers(m.id)
            for (id in sf.running) if (sf.entries.containsKey(id)) out.add(m.id to id)
        }
        return out
    }
}

/**
 * 누가 클라우드 잠수를 쓸 수 있는지 (유료 사용자 목록). data/premium.txt 를 고치면 서버를 끄지 않아도 바로 반영된다.
 * 한 줄에 한 명:  <닉네임 또는 UUID> [만료일 YYYY-MM-DD]   (# 뒤는 메모)
 */
class Premium(private val config: Config) {
    private val file = File(config.dataDir, "premium.txt")
    private data class Row(val key: String, val untilMs: Long?)

    @Volatile private var rows: List<Row> = emptyList()
    @Volatile private var loadedAt = -1L

    init {
        if (!file.exists()) {
            config.dataDir.mkdirs()
            file.writeText(
                """
                |# 클라우드 잠수를 쓸 수 있는 계정 목록 (cloud.properties 의 premiumMode=allowlist 일 때)
                |# 한 줄에 한 명: 마인크래프트 닉네임 또는 UUID, 그 뒤에 만료일(선택)
                |# 이 파일은 저장하면 바로 반영됩니다 (서버를 다시 켤 필요 없음)
                |#
                |# 예)
                |# Steve                      # 기한 없음
                |# Alex 2027-01-31            # 2027년 1월 31일까지
                |# 069a79f4-44e9-4726-a5be-fca90e38aaf5 2026-12-31
                |
                """.trimMargin(),
            )
        }
    }

    private fun reload() {
        val m = file.lastModified()
        if (m == loadedAt) return
        val out = ArrayList<Row>()
        try {
            for (raw in file.readText().removePrefix("\uFEFF").lines()) {
                val line = raw.substringBefore('#').trim()
                if (line.isEmpty()) continue
                val parts = line.split(Regex("\\s+"))
                val until = parts.getOrNull(1)?.let { d ->
                    try {
                        // 만료일 당일 끝까지 쓸 수 있게 다음 날 0시
                        java.time.LocalDate.parse(d).plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
                    } catch (_: Exception) {
                        Log.w("premium.txt: 날짜를 읽지 못했습니다 (YYYY-MM-DD 형식): $raw")
                        0L
                    }
                }
                out.add(Row(parts[0].lowercase().replace("-", ""), until))
            }
        } catch (t: Throwable) {
            Log.w("premium.txt 를 읽지 못했습니다", t)
        }
        rows = out
        loadedAt = m
    }

    data class Status(val active: Boolean, val untilMs: Long?)

    fun status(uuid: String, name: String): Status {
        if (config.premiumMode == "open") return Status(true, null)
        reload()
        val keys = setOf(uuid.lowercase().replace("-", ""), name.lowercase())
        val now = System.currentTimeMillis()
        var best: Status? = null
        for (r in rows) {
            if (r.key !in keys) continue
            if (r.untilMs == null) return Status(true, null)
            if (r.untilMs > now && (best == null || (best.untilMs ?: 0) < r.untilMs)) best = Status(true, r.untilMs)
        }
        return best ?: Status(false, null)
    }

    /** 명령줄 도구용: 줄을 추가하거나(같은 사람의 예전 줄은 지움) 지운다 */
    fun edit(who: String, days: Int?, remove: Boolean) {
        val key = who.lowercase().replace("-", "")
        val kept = file.readText().removePrefix("\uFEFF").lines().dropLastWhile { it.isEmpty() }.filter { raw ->
            val first = raw.substringBefore('#').trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            first.lowercase().replace("-", "") != key || first.isEmpty()
        }.toMutableList()
        if (!remove) {
            val until = days?.let { java.time.LocalDate.now().plusDays(it.toLong()).toString() }
            kept.add(if (until != null) "$who $until" else who)
        }
        file.writeAtomic(kept.joinToString("\n") + "\n")
    }
}
