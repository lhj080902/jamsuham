package kr.jamsuham.cloud

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive

/**
 * 회원별 화면 설정 (3.6.0). 회원이 바꾼 키만 [MemberRec.settings] 에 두고, 없는 키는 웹이 기본값을 쓴다.
 * 뜻은 앱 AppSettings 와 같다: theme(디자인)·night(밝기)·lang(언어)·textScale(글자 크기)·chatSize(채팅 글자 px)·timestamps(채팅 시간)·newPackGlyphs(새 서버의 그림 글자).
 * seenNotes 는 마지막으로 본 패치노트의 버전 (3.8.0 — 한 기기에서 본 것이 다른 기기에서 또 뜨지 않게),
 * takeNoAsk 는 게임 중인 서버의 잠수를 켤 때 묻지 않고 이어받기 (3.10.0)
 */
object WebSettings {
    private val CHOICES = mapOf(
        "theme" to setOf("classic", "pixel", "clean"),
        "night" to setOf("system", "light", "dark"),
        "lang" to setOf("system", "ko", "en"),
        "textScale" to setOf("small", "normal", "large", "huge"),
    )
    private val FLAGS = setOf("timestamps", "newPackGlyphs", "motion", "takeNoAsk")
    private val VERSION = Regex("""\d{1,4}(\.\d{1,4}){2}""")
    const val CHAT_MIN = 10
    const val CHAT_MAX = 24

    /** 저장할 값 (틀리면 null). 모르는 키는 [known] 으로 먼저 거른다 */
    private fun value(key: String, v: JsonElement?): JsonElement? {
        val p = v?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
        CHOICES[key]?.let { return p.takeIf { it.isString && it.asString in CHOICES.getValue(key) } }
        if (key in FLAGS) return p.takeIf { it.isBoolean }
        if (key == "seenNotes") return p.takeIf { it.isString && VERSION.matches(it.asString) }
        if (key == "chatSize") {
            val d = p.takeIf { it.isNumber }?.asDouble ?: return null
            return if (d == Math.floor(d) && d >= CHAT_MIN && d <= CHAT_MAX) JsonPrimitive(d.toInt()) else null
        }
        return null
    }

    private fun known(key: String) = key in CHOICES || key in FLAGS || key == "chatSize" || key == "seenNotes"

    /** [current] 에 [changes] 의 키를 덮은 새 객체 (둘 다 그대로 둠). 모르는 키·틀린 값이 하나라도 있으면 IllegalArgumentException(화면에 보일 이유) */
    fun merge(current: JsonObject?, changes: JsonObject): JsonObject {
        val out = clean(current)
        for ((k, v) in changes.entrySet()) {
            if (!known(k)) throw IllegalArgumentException("알 수 없는 설정입니다: ${k.take(40)}")
            out.add(k, value(k, v) ?: throw IllegalArgumentException("설정 값이 올바르지 않습니다: $k"))
        }
        return out
    }

    /** 디스크에서 읽은 값에서 모르는 키·틀린 값을 뺀 새 객체 (null → 빈 객체) */
    fun clean(stored: JsonObject?): JsonObject {
        val out = JsonObject()
        stored?.entrySet()?.forEach { (k, v) -> if (known(k)) value(k, v)?.let { out.add(k, it) } }
        return out
    }
}
