package kr.jamsuham.core.cloud

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.text.Whispers
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 클라우드 서버가 구글 푸시로 폰에 보내는 알림 하나 (앱 2.13.0 · 클라우드 3.15.0).
 * [kind] = whisper(귓말)·death(사망)·test(시험). 모르는 종류는 앱이 무시한다. [sid] = 웹의 서버 id, [server] = 그 서버의 이름
 */
data class PushNote(
    val kind: String,
    val sid: String?,
    val server: String,
    val from: String? = null,
    val text: String? = null,
    val death: DeathInfo? = null,
    val atMs: Long,
)

/**
 * 푸시는 구글 서버를 거친다 → 귓말을 구글이 읽지 못하게, 폰이 만들어 우리 서버에만 알려 준 열쇠로 잠근다 (AES-256-GCM).
 */
object PushBox {
    private const val IV = 12
    private val random = SecureRandom()

    fun newKey(): String = Base64.getEncoder().encodeToString(ByteArray(32).also { random.nextBytes(it) })

    fun validKey(key: String): Boolean = bytes(key)?.size == 32

    private fun bytes(s: String): ByteArray? = try {
        Base64.getDecoder().decode(s)
    } catch (_: IllegalArgumentException) {
        null
    }

    fun seal(note: PushNote, key: String): String {
        val o = jsonOf(
            "k" to note.kind, "s" to note.sid?.take(64), "n" to note.server.take(60), "f" to note.from?.take(Whispers.MAX_FROM), "t" to note.text?.take(301), "at" to note.atMs,
            "d" to note.death?.let { d -> Wire.death(d.copy(killer = d.killer?.take(60), cause = d.cause?.take(60), weapon = d.weapon?.take(60), message = d.message?.take(120))) },
        )
        val iv = ByteArray(IV).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(bytes(key), "AES"), GCMParameterSpec(128, iv))
        return Base64.getEncoder().encodeToString(iv + c.doFinal(o.toString().toByteArray(Charsets.UTF_8)))
    }

    /** 열쇠가 다르거나(연결을 끊었다 다시 이은 뒤 늦게 온 것) 망가졌으면 null */
    fun open(sealed: String, key: String): PushNote? = try {
        val raw = Base64.getDecoder().decode(sealed)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(Base64.getDecoder().decode(key), "AES"), GCMParameterSpec(128, raw, 0, IV))
        val o = JsonParser.parseString(String(c.doFinal(raw, IV, raw.size - IV), Charsets.UTF_8)) as JsonObject
        PushNote(o.str("k") ?: "", o.str("s"), o.str("n") ?: "", o.str("f"), o.str("t"), Wire.parseDeath(o.get("d")), o.long("at") ?: 0L)
    } catch (_: Exception) {
        null
    }
}
