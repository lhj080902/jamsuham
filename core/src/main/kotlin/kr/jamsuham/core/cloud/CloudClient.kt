package kr.jamsuham.core.cloud

import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.net.CommandSuggestions
import kr.jamsuham.core.tr
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI

/** 클라우드 서버가 "안 된다"고 답한 것 (네트워크 문제는 IOException). [code] 는 서버가 준 이유 코드 */
class CloudException(val status: Int, val code: String, message: String, val data: JsonObject? = null) : Exception(message)

/**
 * 잠수크래프트 클라우드 서버와 이야기하는 쪽 (앱이 쓴다. PC 시험 프로그램으로 같은 코드를 검증한다).
 * 모든 함수는 네트워크를 쓰므로 백그라운드 스레드에서 부를 것.
 */
class CloudClient(baseUrl: String, @Volatile var token: String? = null, private val userAgent: String = "Jamsucraft") : FeedbackDesk.Api {
    val base: String = normalize(baseUrl)

    class Login(val token: String, val account: JsonObject)

    // ------------------------------------------------------------ 요청

    private fun open(method: String, path: String, timeoutMs: Int): HttpURLConnection {
        val conn = URI.create("$base/api/$path").toURL().openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = minOf(10_000, timeoutMs)
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("X-Jamsu-Client", "app")
        // 서버는 "바꾸는 요청"에 이 헤더가 있어야 받는다 (브라우저에서 다른 사이트가 몰래 보내는 요청을 막는 장치)
        conn.setRequestProperty("X-Jamsu", "1")
        token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        return conn
    }

    @Throws(IOException::class, CloudException::class)
    fun request(method: String, path: String, body: JsonObject? = null, timeoutMs: Int = 20_000): JsonObject =
        send(method, path, body?.toString()?.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8", timeoutMs)

    private fun send(method: String, path: String, bytes: ByteArray?, type: String, timeoutMs: Int): JsonObject {
        val conn = open(method, path, timeoutMs)
        // 답을 끝까지 읽었으면 연결을 남겨 다음 요청이 이어 쓴다 (걷는 동안에는 1초에 열 번 보낸다)
        var whole = false
        try {
            if (bytes != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type)
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            } else if (method != "GET") {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(0)
                conn.outputStream.close()
            }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            whole = true
            val json = try {
                JsonParser.parseString(text) as? JsonObject
            } catch (_: Exception) {
                null
            }
            if (status !in 200..299) {
                throw CloudException(status, json?.str("error") ?: "http_$status", json?.str("message") ?: tr("클라우드 서버 오류 ($status)", "Cloud server error ($status)"), json)
            }
            return json ?: throw IOException(tr("클라우드 서버의 답을 읽지 못했습니다 (주소가 맞는지 확인해 주세요)", "Couldn't read the cloud server's reply (check the address)"))
        } finally {
            if (!whole) conn.disconnect()
        }
    }

    private fun post(path: String, vararg body: Pair<String, Any?>, timeoutMs: Int = 20_000): JsonObject = request("POST", path, jsonOf(*body), timeoutMs)

    // ------------------------------------------------------------ 계정

    /** 이 주소가 잠수크래프트 클라우드 서버인지 확인하고 정보를 돌려준다 */
    fun info(): JsonObject {
        val o = request("GET", "info")
        if (o.str("name") != "jamsucraft-cloud") throw IOException(tr("잠수크래프트 클라우드 서버가 아닙니다", "This isn't a Jamsucraft cloud server"))
        return o
    }

    fun me(): JsonObject = request("GET", "me")

    /** 웹의 계정 창에서 만든 연결 코드로 이 폰을 회원에 연결한다. 받은 토큰은 [token] 에도 넣는다. 돌려주는 값은 회원 이름 */
    fun claim(code: String, device: String): String {
        val o = post("link/claim", "code" to code, "client" to "app", "device" to device)
        token = o.str("token") ?: throw IOException(tr("클라우드 서버가 토큰을 주지 않았습니다", "The cloud server returned no token"))
        return o.obj("member")?.str("name") ?: ""
    }

    /** 게임(마인크래프트 모드)에 적을 연결 코드와 끝나는 때 (서버 시계, ms). 5분 안에 한 번. 3.11.2 보다 예전 서버면 not_allowed */
    fun linkCode(): Pair<String, Long> {
        val o = request("POST", "link/code")
        return (o.str("code") ?: throw IOException(tr("클라우드 서버가 코드를 주지 않았습니다", "The cloud server returned no code"))) to (o.long("expiresAt") ?: 0L)
    }

    /** 시험 전용 (서버를 -Djamsu.devLogin=true 로 켰을 때만) */
    fun loginDev(name: String, device: String): Login {
        val body = JsonObject()
        body.addProperty("name", name)
        body.addProperty("client", "app")
        body.addProperty("device", device)
        return login(request("POST", "login/dev", body))
    }

    private fun login(o: JsonObject): Login {
        val t = o.str("token") ?: throw IOException(tr("클라우드 서버가 토큰을 주지 않았습니다", "The cloud server returned no token"))
        token = t
        return Login(t, o.obj("account") ?: JsonObject())
    }

    fun logout() {
        request("POST", "logout")
    }

    /** 회원의 화면 설정 가운데 이것만 바꾼다 */
    fun setting(key: String, value: Any) {
        post("settings", key to value)
    }

    // ------------------------------------------------------------ 건의·문의 (3.13.0)

    /** 내가 보낸 것들 (최근 것부터 50개). 예전 서버면 not_allowed 나 not_found */
    override fun feedback(): List<FeedbackItem> = request("GET", "feedback").arr("items").mapNotNull { FeedbackItem.parse(it as? JsonObject) }

    override fun sendFeedback(kind: String, text: String, about: String): FeedbackItem = feedbackItem(post("feedback", "kind" to kind, "text" to text, "about" to about))

    /** [n] 번째 사진 (1부터). 같은 번호를 다시 보내도 한 장이다 */
    override fun sendFeedbackPic(id: String, n: Int, jpeg: ByteArray): FeedbackItem = feedbackItem(send("POST", "feedback/$id/pics?n=$n", jpeg, "image/jpeg", 40_000))

    override fun addFeedback(id: String, text: String): FeedbackItem = feedbackItem(post("feedback/$id/messages", "text" to text))

    override fun seenFeedback(id: String) {
        request("POST", "feedback/$id/seen")
    }

    /** 이 폰의 푸시 등록 (3.15.0): [fid] = 구글이 준 번호, [key] = 내용을 잠글 열쇠 */
    fun push(fid: String, key: String, whisper: Boolean, death: Boolean) {
        post("push", "fid" to fid, "key" to key, "whisper" to whisper, "death" to death)
    }

    fun pushOff() {
        request("DELETE", "push")
    }

    /** 이 폰에 시험 알림을 보내 달라고 한다. 안 되면 [CloudException] (push_off·not_registered·push_failed) */
    fun pushTest() {
        request("POST", "push/test")
    }

    override fun deleteFeedback(id: String) {
        request("DELETE", "feedback/$id")
    }

    private fun feedbackItem(o: JsonObject): FeedbackItem = FeedbackItem.parse(o.obj("item")) ?: throw IOException(tr("클라우드 서버의 답을 읽지 못했습니다", "Couldn't read the cloud server's reply"))

    // ------------------------------------------------------------ 서버·잠수

    /** 서버 넣기·고치기. [account] = 이 서버에 쓸 마인크래프트 계정의 uuid (null 이면 있던 값, 새 서버면 회원의 첫 계정) */
    fun putEntry(e: CloudEntry, account: String? = null) {
        request("PUT", "servers/${e.id}", Wire.entry(e).also { if (account != null) it.addProperty("account", account) })
    }

    fun deleteEntry(id: String) {
        request("DELETE", "servers/$id")
    }

    /**
     * 클라우드에서 잠수 시작. 다른 매체에서 이미 접속 중이면 CloudException(code = "in_use") —
     * data 의 holder(app/game/cloud/other)·label·canForce·canTake 를 보고 묻는다. [force] 는 canForce, [take](그쪽을 내보내고 이어받기)는 canTake 일 때만 통한다.
     */
    fun start(id: String, force: Boolean = false, take: Boolean = false) {
        post("servers/$id/start", "force" to force, "take" to take)
    }

    /** 이 폰만 클라우드 잠수에서 나간다: 다른 폰이 들어와 있으면 잠수는 계속되고, 마지막 폰이면 꺼진다 ([PhonesIn]). 나가기를 모르는 예전 서버(3.12.0 전)면 예전처럼 끈다 */
    fun leave(id: String) {
        try {
            request("POST", "servers/$id/leave")
        } catch (e: CloudException) {
            if (e.code == "not_allowed") stop(id) else throw e
        }
    }

    /** 잠수를 끈다 (모든 폰에서) */
    fun stop(id: String) {
        request("POST", "servers/$id/stop")
    }

    fun chat(id: String, text: String) {
        val body = JsonObject()
        body.addProperty("text", text)
        request("POST", "servers/$id/chat", body)
    }

    fun menuClick(id: String, slot: Int) {
        val body = JsonObject()
        body.addProperty("slot", slot)
        request("POST", "servers/$id/menu/click", body)
    }

    /**
     * 이동 입력: [east] 동(+X)쪽, [south] 남(+Z)쪽 성분 (-1~1), [jump] 점프. 0, 0, false 면 멈춤.
     * 누르고 있는 동안 0.5초마다 다시 보내야 한다 (1.5초 동안 소식이 없으면 클라우드가 스스로 멈춘다 — 연결이 끊겨 계속 걸어가는 일을 막음).
     */
    fun move(id: String, east: Float, south: Float, jump: Boolean = false) {
        val body = JsonObject()
        body.addProperty("east", east)
        body.addProperty("south", south)
        body.addProperty("jump", jump)
        request("POST", "servers/$id/move", body, 8000)
    }

    /** 입력 녹음 한 조각 ([Pilot.out]) */
    fun steer(id: String, piece: TapePiece) {
        request("POST", "servers/$id/move", piece.json(), 8000)
    }

    /** 서서 웅크리기 (켜 둔 동안 0.5초마다 다시 보낸다 — 1.5초 동안 소식이 없으면 클라우드가 푼다). 걷는 동안은 녹음에 들어 있다 */
    fun sneak(id: String, on: Boolean) {
        request("POST", "servers/$id/move", jsonOf("sneak" to on), 8000)
    }

    /** 둘레의 지도. [known]·[nearKnown] = 이미 받은 격자·발 둘레 지형의 열쇠 (같으면 빼고 준다). 볼 것이 없으면(접속 중이 아님) null */
    fun map(id: String, radius: Int, known: String?, nearKnown: String?): MapView? {
        val o = post("servers/$id/map", "r" to radius, "k" to known, "nk" to nearKnown, timeoutMs = 10_000)
        if (o.has("error")) throw IOException(tr("지도를 받지 못했습니다", "Couldn't get the map"))
        return MapView.parse(o.obj("view") ?: return null)
    }

    /** 문 우클릭의 결과: [result] 는 엔진 DoorUse 의 이름(+ NOT_ONLINE·NO_ANSWER), [check] 는 눌렀는데 그대로일 때의 까닭, [iron] = 철문 */
    class Door(val result: String, val check: String?, val iron: Boolean)

    /** 손이 닿는 문을 누른다. [after] = 이 녹음의 이 틱까지 걸은 뒤에 */
    fun door(id: String, after: TapeSpot?): Door {
        val o = post("servers/$id/door", "run" to after?.run, "tick" to after?.tick)
        return Door(o.str("result") ?: "NO_ANSWER", o.str("check"), o.bool("iron") == true)
    }

    /** NPC 를 누른다 ([npc] = 지도·소식에 적힌 번호, [after] 는 [door] 와 같음). 답은 엔진 NpcUse 의 이름(+ NOT_ONLINE·NO_ANSWER) */
    fun npc(id: String, npc: Int, after: TapeSpot?): String =
        post("servers/$id/npc", "id" to npc, "run" to after?.run, "tick" to after?.tick).str("result") ?: "NO_ANSWER"

    /** 서버 창의 그림에서 누르기: 소식에 온 창의 [window]·[rev] 와 누르는 번호. 답은 sent·changed·closed·no_answer */
    fun pressWindow(id: String, window: Int, rev: Int, k: Int): String =
        request("POST", "servers/$id/window/press", WindowPress(window, rev, k).json()).str("result") ?: "no_answer"

    /** 서버 메뉴(☰) 열기 */
    fun openServerMenu(id: String) {
        request("POST", "servers/$id/menu/open")
    }

    /** 인벤토리의 [slot] 칸 쓰기. [item] = 화면에서 본 아이템 id (지금 칸이 다르면 거절된다) */
    fun useItem(id: String, slot: Int, item: String) {
        post("servers/$id/inventory/use", "slot" to slot, "item" to item)
    }

    fun dropItem(id: String, slot: Int, item: String, all: Boolean) {
        post("servers/$id/inventory/drop", "slot" to slot, "item" to item, "all" to all)
    }

    /** 버리기 잠금 켜고 끄기 (웹과 함께 쓰는 잠금) */
    fun lockItem(id: String, slot: Int, item: String, on: Boolean) {
        post("servers/$id/inventory/lock", "slot" to slot, "item" to item, "on" to on)
    }

    /** 웨이포인트. 폰·웹이 같은 모양을 쓴다 */
    data class Spot(val id: String?, val name: String, val world: String, val x: Int, val y: Int, val z: Int, val color: Int)

    /** 넣기([Spot.id] 가 null)·고치기 */
    fun putWaypoint(id: String, w: Spot): List<Spot> =
        parseWaypoints(post("servers/$id/waypoints", "id" to w.id, "name" to w.name, "world" to w.world, "x" to w.x, "y" to w.y, "z" to w.z, "color" to w.color).get("waypoints"))

    fun removeWaypoint(id: String, waypoint: String): List<Spot> = parseWaypoints(post("servers/$id/waypoints/remove", "id" to waypoint).get("waypoints"))

    fun block(name: String, uuid: String?) {
        post("blocks", "name" to name, "uuid" to uuid)
    }

    fun unblock(name: String) {
        post("blocks/remove", "name" to name)
    }

    fun menuClose(id: String) {
        request("POST", "servers/$id/menu/close")
    }

    fun clearDeath(id: String) {
        request("POST", "servers/$id/death/clear")
    }

    fun suggest(id: String, text: String): CommandSuggestions? {
        val body = JsonObject()
        body.addProperty("text", text)
        val o = request("POST", "servers/$id/suggest", body)
        val matches = o.arr("matches").mapNotNull { it.strOrNull() }
        if (matches.isEmpty()) return null
        return CommandSuggestions(o.int("start") ?: 0, o.int("length") ?: 0, matches)
    }

    /**
     * 폰 잠수 하나([run])가 [sid] 서버의 자리에 있다(들어가려 한다)고 알린다 ([PhoneSeat]). 있는 동안 1분마다 다시 (2분 30초 동안 소식이 없으면 끝난 것으로 본다).
     * [take] = 그 자리의 클라우드·게임·다른 폰을 내보내고 (8초까지 기다렸다 답한다), [rest] = 쉬는 중.
     */
    fun seat(run: String, sid: String, take: Boolean, rest: Boolean): SeatAnswer {
        val o = try {
            post("presence", "run" to run, "playing" to sid, "take" to take, "rest" to rest, timeoutMs = if (take) 14_000 else 4_000)
        } catch (e: CloudException) {
            if (e.status == 404 || e.status == 401) return SeatAnswer(gone = true)
            throw e
        }
        return SeatAnswer(o.bool("leave") == true, o.bool("rest") == true, o.str("holder"), o.str("label"))
    }

    /** 폰 잠수 [run] 이 끝났다 */
    fun unseat(run: String) {
        request("POST", "presence", jsonOf("run" to run).also { it.add("playing", JsonNull.INSTANCE) }, 8_000)
    }

    /** 어느 매체가 어느 서버에 접속 중인지. [holder] cloud / app / game / other(모르는 PC 등), [rest] = 게임에 비켜 주고 쉬는 폰 */
    data class Holder(
        val key: String, val address: String, val holder: String, val label: String, val state: String?, val sinceMs: Long?, val sid: String?,
        val account: String? = null, val rest: Boolean = false,
    )

    // ------------------------------------------------------------ 실시간 이벤트

    @Volatile private var streamConn: HttpURLConnection? = null

    /**
     * 실시간 이벤트를 받는다 (끊길 때까지 돌아오지 않는다). 처음에 hello(현재 상태 전체)가 오고,
     * [since] 뒤의 채팅 줄이 이어서 온 다음 ready, 그 뒤로 실시간 이벤트가 온다.
     * [control] = 이 번호로 가벼운 소식만 (켜고 끄는 데 필요한 것만, 채팅·위치 없이 — 폰 잠수가 비켜 달라는 말을 듣는다).
     * 서버가 15초마다 보내는 신호를 두 번 거르면(30초) 끊긴 것으로 본다. [alive] 는 무엇이든 받을 때마다 묻는다.
     */
    @Throws(IOException::class, CloudException::class)
    fun stream(since: Long?, onOpen: () -> Unit, alive: () -> Boolean = { true }, control: String? = null, onEvent: (type: String, data: JsonObject, id: Long?) -> Unit) {
        val conn = open("GET", "events" + (if (control != null) "?only=control&run=$control" else since?.let { "?since=$it" } ?: ""), 30_000)
        conn.setRequestProperty("Accept", "text/event-stream")
        streamConn = conn
        try {
            val status = conn.responseCode
            if (status != 200) {
                val text = conn.errorStream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
                val json = try {
                    JsonParser.parseString(text) as? JsonObject
                } catch (_: Exception) {
                    null
                }
                throw CloudException(status, json?.str("error") ?: "http_$status", json?.str("message") ?: tr("클라우드 서버 오류 ($status)", "Cloud server error ($status)"), json)
            }
            onOpen()
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var type = "message"
                var id: Long? = null
                val data = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    // 그만 받기로 했으면(다른 스레드가 끊으려 했는데 못 끊은 경우 포함) 다음 신호 때 끝낸다
                    if (!alive()) break
                    when {
                        line.isEmpty() -> {
                            if (data.isNotEmpty()) {
                                val json = try {
                                    JsonParser.parseString(data.toString()) as? JsonObject
                                } catch (_: Exception) {
                                    null
                                }
                                if (json != null) onEvent(type, json, id)
                            }
                            type = "message"
                            id = null
                            data.setLength(0)
                        }
                        line.startsWith(":") -> {}
                        line.startsWith("event:") -> type = line.substring(6).trim()
                        line.startsWith("data:") -> data.append(line.substring(5).trimStart())
                        line.startsWith("id:") -> id = line.substring(3).trim().toLongOrNull()
                    }
                }
            }
        } finally {
            if (streamConn === conn) streamConn = null
            conn.disconnect()
        }
    }

    /** 다른 스레드에서 [stream] 을 끊는다 */
    fun closeStream() {
        try {
            streamConn?.disconnect()
        } catch (_: Throwable) {
        }
    }

    companion object {
        fun parseHolders(o: JsonObject): List<Holder> = o.arr("presence").mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            Holder(
                j.str("key") ?: return@mapNotNull null, j.str("address") ?: "", j.str("holder") ?: "", j.str("label") ?: "", j.str("state"), j.long("since"), j.str("sid"),
                j.str("account"), j.bool("rest") == true,
            )
        }

        fun parseWaypoints(e: JsonElement?): List<Spot> = (e as? com.google.gson.JsonArray)?.mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            Spot(j.str("id") ?: return@mapNotNull null, j.str("name") ?: "", j.str("world") ?: "", j.int("x") ?: 0, j.int("y") ?: 0, j.int("z") ?: 0, j.int("color") ?: 0)
        } ?: emptyList()

        /**
         * 사용자가 적은 주소를 정리한다. 로그인 토큰이 오가므로 https 만 받는다
         * (같은 공유기 안의 주소·이 기기 자신은 시험용으로 http 허용).
         */
        fun normalize(url: String): String {
            var u = url.trim().trimEnd('/')
            if (u.isEmpty()) throw IllegalArgumentException(tr("클라우드 서버 주소를 입력해 주세요", "Please enter the cloud server address"))
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            val uri = try {
                URI.create(u)
            } catch (_: Exception) {
                throw IllegalArgumentException(tr("클라우드 서버 주소가 올바르지 않습니다", "The cloud server address is invalid"))
            }
            val host = uri.host ?: throw IllegalArgumentException(tr("클라우드 서버 주소가 올바르지 않습니다", "The cloud server address is invalid"))
            if (uri.scheme == "http" && !isLocalHost(host)) {
                throw IllegalArgumentException(tr("https:// 주소만 쓸 수 있습니다 (로그인 정보를 보호하기 위해)", "Only https:// addresses are allowed (to protect your sign-in data)"))
            }
            return u
        }

        fun isLocalHost(host: String): Boolean {
            val h = host.lowercase().trim('[', ']')
            if (h == "localhost" || h == "::1" || h.endsWith(".local")) return true
            val p = h.split('.').mapNotNull { it.toIntOrNull() }
            if (p.size != 4 || h.count { it == '.' } != 3) return false
            return p[0] == 127 || p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
        }
    }
}

/**
 * 실시간 연결을 계속 붙여 두는 일꾼. 끊기면 2 → 4 → 8 → 10초 간격으로 다시 붙고,
 * 붙을 때마다 [since] 가 알려 주는 "마지막으로 받은 줄 순번" 뒤부터 이어 받는다. [control] 이 있으면 가벼운 소식만 ([CloudClient.stream]).
 */
class CloudStream(
    private val client: CloudClient,
    private val since: () -> Long?,
    private val listener: Listener,
    private val control: String? = null,
) {
    interface Listener {
        /** 붙었다(true) / 끊겼다(false, [error] 이유) */
        fun onConnection(connected: Boolean, error: String?) {}
        fun onEvent(type: String, data: JsonObject, id: Long?)
        /** 로그인이 풀렸다 (다른 곳에서 연결 해제했거나 만료). 더 붙지 않는다 */
        fun onAuthLost() {}
    }

    @Volatile private var thread: Thread? = null
    @Volatile private var stopped = true
    /** 마지막으로 무엇이든 받은 때 */
    @Volatile private var heardAt = 0L
    private val wake = Object()

    val running: Boolean get() = !stopped
    /** 15초마다 오는 신호가 끊겼다: 말없이 죽었을 수 있거나, 다시 붙기를 기다리는 중이다 */
    val stale: Boolean get() = System.currentTimeMillis() - heardAt > 20_000

    @Synchronized
    fun start() {
        if (!stopped) return
        stopped = false
        heardAt = System.currentTimeMillis()
        thread = Thread({ loop() }, "jamsuham-cloud-stream").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        stopped = true
        client.closeStream()
        synchronized(wake) { wake.notifyAll() }
        thread = null
    }

    /** 기다리는 중이면 바로 다시 붙는다 (네트워크가 돌아왔을 때) */
    fun retryNow() {
        synchronized(wake) { wake.notifyAll() }
    }

    private fun loop() {
        var failures = 0
        while (!stopped) {
            var opened = false
            var error: String? = null
            try {
                client.stream(since(), {
                    opened = true
                    if (!stopped) listener.onConnection(true, null)
                }, { heardAt = System.currentTimeMillis(); !stopped }, control) { type, data, id ->
                    if (!stopped) listener.onEvent(type, data, id)
                }
            } catch (e: CloudException) {
                if (e.status == 401) {
                    if (!stopped) {
                        stopped = true
                        listener.onAuthLost()
                    }
                    return
                }
                error = e.message
            } catch (e: IOException) {
                error = e.message ?: e.javaClass.simpleName
            } catch (t: Throwable) {
                error = t.message ?: t.javaClass.simpleName
            }
            if (stopped) return
            listener.onConnection(false, error)
            failures = if (opened) 0 else failures + 1
            val waitSec = longArrayOf(2, 4, 8, 10)[failures.coerceIn(0, 3)]
            synchronized(wake) {
                if (!stopped) {
                    try {
                        wake.wait(waitSec * 1000)
                    } catch (_: InterruptedException) {
                        return
                    }
                }
            }
        }
    }
}
