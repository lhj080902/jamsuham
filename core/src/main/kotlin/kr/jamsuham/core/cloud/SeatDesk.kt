package kr.jamsuham.core.cloud

import com.google.gson.JsonObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * 폰 잠수들의 자리를 클라우드와 맞추는 일꾼: [PhoneSeat] 이 시킨 요청을 보내고, 자리가 하나라도 있는 동안 가벼운 소식 연결을 유지한다
 * (비켜 달라는 말은 앱이 뒤에 있어도 들어야 한다). 안드로이드를 모르므로 시험이 진짜 서버에 붙여 본다.
 *
 * 함수는 모두 한 스레드([post] 가 돌려보내는 그 스레드)에서 부른다. [client]·[streamClient] 는 같은 토큰의 다른 객체 (소식 연결을 끊을 때 엉키지 않게).
 */
class SeatDesk(
    private val client: CloudClient,
    private val streamClient: CloudClient,
    private val newRun: () -> String,
    private val post: (() -> Unit) -> Unit,
    private val host: Host,
) {
    /** 실제로 하는 쪽 (앱). key = 폰 잠수의 이름 (앱의 서버 id) */
    interface Host {
        fun enter(key: String, back: Boolean)
        fun leave(key: String, message: String)
        fun rest(key: String, message: String)
        /** 그 자리에 있는 쪽을 내보낼지 물어보고 [SeatDesk.choose] */
        fun ask(key: String, holder: String, label: String)
        /** 연결이 풀렸다 (웹에서 이 기기를 로그아웃시킴) */
        fun unlinked()
    }

    private class Seat(val key: String, val sid: String, val run: String, val rules: PhoneSeat) {
        /** 이 자리의 요청은 차례대로 (다른 자리의 오래 걸리는 이어받기를 기다리지 않게 자리마다 따로) */
        val io = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "jamsuham-seat").apply { isDaemon = true } }
            .apply { allowCoreThreadTimeOut(true) }
    }

    private val seats = LinkedHashMap<String, Seat>()
    private var stream: CloudStream? = null

    private fun now() = System.nanoTime() / 1_000_000

    /** 이 잠수가 웹과 자리를 맞추고 있는지 */
    fun holds(key: String): Boolean = seats[key]?.rules?.done == false

    fun resting(key: String): Boolean = seats[key]?.rules?.resting == true

    /** 폰 잠수를 켠다: 자리를 물어본 뒤 [Host.enter] (또는 묻기·쉬기·그만두기) */
    fun open(key: String, sid: String, auto: Boolean, noAsk: Boolean) {
        close(key)
        val s = Seat(key, sid, newRun(), PhoneSeat(auto, noAsk))
        seats[key] = s
        listen()
        carry(s, s.rules.start(now()))
    }

    fun choose(key: String, take: Boolean) = seats[key]?.let { carry(it, it.rules.choose(take, now())) }

    /** 같은 계정이 다른 곳에서 들어와 튕겼다. 자리를 맞추는 잠수가 아니면 false (예전처럼 멈춘다) */
    fun kicked(key: String): Boolean {
        val s = seats[key]?.takeIf { !it.rules.done } ?: return false
        carry(s, s.rules.kicked(now()))
        return s.rules.resting
    }

    /** 잠수가 끝났다 (사람이 껐거나 스스로 멈춤) */
    fun close(key: String) {
        val s = seats.remove(key) ?: return
        carry(s, s.rules.stop())
        listen()
    }

    /** 1초쯤마다 */
    fun tick() {
        for (s in seats.values.toList()) carry(s, s.rules.tick(now()))
    }

    /** 인터넷이 다시 잡혔다 */
    fun retryNow() {
        stream?.retryNow()
    }

    /** 연결을 끊는다 (이 폰의 연결 해제·웹에서 로그아웃시킴) */
    fun unlink() {
        for (s in seats.values.toList()) carry(s, s.rules.unlinked())
        seats.clear()
        listen()
    }

    private fun carry(s: Seat, todo: List<SeatDo>) {
        for (d in todo) when (d) {
            is SeatDo.Enter -> host.enter(s.key, d.back)
            is SeatDo.Leave -> {
                if (seats[s.key] === s) seats.remove(s.key)
                host.leave(s.key, d.message)
            }
            is SeatDo.Rest -> host.rest(s.key, d.message)
            is SeatDo.Ask -> host.ask(s.key, d.holder, d.label)
            is SeatDo.Report -> s.io.execute {
                val a = try {
                    client.seat(s.run, s.sid, d.take, d.rest)
                } catch (_: Exception) {
                    null
                }
                post { if (seats[s.key] === s) carry(s, s.rules.answer(d.n, a, now())) }
            }
            SeatDo.Release -> s.io.execute {
                try {
                    client.unseat(s.run)
                } catch (_: Exception) {
                    // 클라우드가 2분 30초 뒤 스스로 지운다
                }
            }
        }
        if (s.rules.done) {
            if (seats[s.key] === s) seats.remove(s.key)
            listen()
        }
    }

    /** 자리가 있으면 소식 연결을 켜고, 없으면 끈다 */
    private fun listen() {
        if (seats.isEmpty()) {
            stream?.stop()
            stream = null
            return
        }
        if (stream != null) return
        lateinit var mine: CloudStream
        mine = CloudStream(streamClient, { null }, object : CloudStream.Listener {
            override fun onEvent(type: String, data: JsonObject, id: Long?) = post { if (stream === mine) heard(type, data) }
            override fun onAuthLost() = post { if (stream === mine) lost() }
        }, newRun())
        stream = mine
        mine.start()
    }

    private fun lost() {
        unlink()
        host.unlinked()
    }

    private fun heard(type: String, d: JsonObject) {
        when (type) {
            "hello" -> for (s in seats.values.toList()) carry(s, s.rules.again(now()))
            "takeover", "resume" -> {
                val s = seats.values.firstOrNull { it.run == d.str("run") } ?: return
                carry(s, if (type == "resume") s.rules.resume(now()) else s.rules.told(d.str("by") ?: "start", now()))
            }
        }
    }
}
