package kr.jamsuham.cloud

import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date

/** 이용권 키의 모양: `JAMSU-XXXX-XXXX-XXXX` (Crockford Base32 12자 = 60비트) */
object LicenseKeys {
    /** Crockford Base32 (I·L·O·U 없음 — 헷갈리는 글자) */
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun generate(random: SecureRandom): String {
        val sb = StringBuilder("JAMSU")
        for (i in 0 until 12) {
            if (i % 4 == 0) sb.append('-')
            sb.append(ALPHABET[random.nextInt(ALPHABET.length)])
        }
        return sb.toString()
    }

    /**
     * 사람이 적은 키를 정해진 모양으로: 빈칸·`-` 를 빼고 대문자로, 앞의 JAMSU 를 떼고, 헷갈리는 I·L → 1, O → 0.
     * 남은 것이 알파벳 12자가 아니면 null
     */
    fun normalize(input: String): String? {
        val s = input.filterNot { it.isWhitespace() || it == '-' }.uppercase().removePrefix("JAMSU")
            .replace('I', '1').replace('L', '1').replace('O', '0')
        if (s.length != 12 || s.any { it !in ALPHABET }) return null
        return "JAMSU-${s.substring(0, 4)}-${s.substring(4, 8)}-${s.substring(8, 12)}"
    }
}

/**
 * 키 하나. 요금제([plan])나 일수([days]) 또는 무기한([forever]), 동시 잠수 수([sessions]).
 * 운영자가 안 쓴 키를 다시 보고 복사할 수 있게 키 글자를 그대로 저장한다 (설계 6.3).
 */
data class KeyRec(
    val key: String,
    val plan: String?,
    val days: Int?,
    val forever: Boolean,
    val sessions: Int,
    val createdAt: Long,
    val createdBy: String,
    val memo: String?,
    val usedBy: String? = null,
    val usedAt: Long? = null,
    val revokedAt: Long? = null,
)

/** 키 목록 `data/keys.json` (만든 순서). 바꿀 때마다 통째로 다시 쓴다 */
class Keys(private val file: File) {
    private val gson = Gson()
    private val random = SecureRandom()
    private val keys = LinkedHashMap<String, KeyRec>()

    init {
        if (file.exists()) {
            // 읽는 것 자체가 안 되면 (권한·디스크) 켜지 않는다 — 빈 목록으로 켜면 다음 저장이 팔린 키가 빠진 파일로 덮어쓴다 (기록 파일과 같게)
            val text = file.readText(Charsets.UTF_8)
            try {
                for (el in JsonParser.parseString(text).asJsonArray) {
                    val k = gson.fromJson(el, KeyRec::class.java)
                    @Suppress("SENSELESS_COMPARISON")
                    if (k?.key != null) keys[k.key] = k
                }
            } catch (t: RuntimeException) {
                // 내용이 망가진 것만 (JSON 이 아니거나 목록이 아님) 아래처럼 넘어간다. 다른 오류는 그대로 멈춘다
                if (t !is JsonParseException && t !is IllegalStateException) throw t
                // 다음 저장이 읽지 못한 파일을 덮어쓰지 않게 따로 남겨 둔다 (팔린 키가 들어 있다)
                val copy = File(file.absoluteFile.parentFile, "${file.name}.broken-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(Date()))
                Files.copy(file.toPath(), copy.toPath())
                Log.w("키 파일(${file.name})을 읽지 못했습니다. 원본을 ${copy.name} 으로 남겨 둡니다", t)
            }
        }
    }

    @Synchronized
    fun create(count: Int, plan: String?, days: Int?, forever: Boolean, sessions: Int, memo: String?, by: String, now: Long): List<KeyRec> {
        val made = ArrayList<KeyRec>()
        repeat(count) {
            var k: String
            do k = LicenseKeys.generate(random) while (keys.containsKey(k))
            val rec = KeyRec(k, plan, days, forever, sessions, now, by, memo)
            keys[k] = rec
            made.add(rec)
        }
        save()
        return made
    }

    @Synchronized
    fun find(key: String): KeyRec? = keys[key]

    @Synchronized
    fun list(): List<KeyRec> = keys.values.toList()

    @Synchronized
    fun markUsed(key: String, member: String, at: Long) {
        val k = keys[key] ?: return
        keys[key] = k.copy(usedBy = member, usedAt = at)
        save()
    }

    /** 아직 쓴 것으로 적혀 있지 않을 때만 (기록 파일에 맞출 때) */
    @Synchronized
    fun markUsedIfUnused(key: String, member: String, at: Long) {
        if (keys[key]?.usedBy == null) markUsed(key, member, at)
    }

    /** 키를 취소한다. 없거나 이미 쓴 키면 false (이미 취소한 키는 그대로 true) */
    @Synchronized
    fun revoke(key: String, now: Long): Boolean {
        val k = keys[key] ?: return false
        if (k.usedBy != null) return false
        if (k.revokedAt == null) {
            keys[key] = k.copy(revokedAt = now)
            save()
        }
        return true
    }

    private fun save() {
        file.writeAtomic(gson.toJson(keys.values.toList()))
    }
}
