package kr.jamsuham.core.cloud

import com.google.gson.JsonObject
import kr.jamsuham.core.tr

/** 클라우드 잠수에 들어와 있는 폰 하나. [id] = 기기 번호, [label] = 기기 목록의 이름표("앱 · Galaxy S24") */
class PhoneIn(val id: String, val label: String)

/**
 * 한 회원에 연결한 폰들이 클라우드 잠수 하나에 폰마다 들어가고 나간다 (클라우드 3.12.0): 들어와 있는 폰만 그 잠수를 비추고, 마지막 폰이 나가면 꺼진다.
 * 예전 서버는 누가 들어와 있는지 모른다(목록이나 내 번호가 null) → 예전처럼 모든 폰이 들어와 있는 것으로 본다
 */
object PhonesIn {
    /** 세션·phones 소식에서 들어와 있는 폰들. 예전 서버면 null */
    fun parse(o: JsonObject): List<PhoneIn>? {
        if (!o.has("phones")) return null
        return o.arr("phones").mapNotNull { el -> (el as? JsonObject)?.let { j -> j.str("id")?.let { PhoneIn(it, j.str("label").orEmpty()) } } }
    }

    fun joined(phones: List<PhoneIn>?, me: String?): Boolean = phones == null || me == null || phones.any { it.id == me }

    /** 이 폰([me]) 말고 들어와 있는 폰들의 이름 */
    fun others(phones: List<PhoneIn>?, me: String?): List<String> =
        if (phones == null || me == null) emptyList() else phones.filter { it.id != me }.map { PhoneSeat.shortLabel(it.label) }

    /** 이 폰은 들어가지 않은 잠수의 상태 글 ([names] = 들어와 있는 폰들) */
    fun onText(names: List<String>): String =
        if (names.isEmpty()) tr("클라우드에서 잠수 중", "AFK in the cloud") else tr("${ko(names)}에서 잠수 중", "AFK on ${en(names)}")

    /** 이 폰과 함께 들어와 있는 폰들 */
    fun withText(names: List<String>): String = tr("${ko(names)}도 들어와 있음", "${enIs(names)} in too")

    /** 이 폰만 나갈지 물을 때 */
    fun leaveText(names: List<String>): String =
        tr("${ko(names)}도 들어와 있어서, 이 폰이 나가도 잠수는 계속됩니다.", "${enIs(names)} in too, so AFK keeps going after this phone leaves.")

    private fun ko(names: List<String>) = names[0] + if (names.size > 1) " 외 ${names.size - 1}대" else ""
    private fun en(names: List<String>) = names[0] + if (names.size > 1) " and ${names.size - 1} more" else ""
    private fun enIs(names: List<String>) = en(names) + if (names.size > 1) " are" else " is"
}
