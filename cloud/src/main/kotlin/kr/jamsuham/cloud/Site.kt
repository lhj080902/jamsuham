package kr.jamsuham.cloud

import com.google.gson.Gson
import com.google.gson.JsonObject
import java.io.File

/** 이용권 한 종류. [price] = 원 (0 이면 화면에 가격을 보이지 않음), [sessions] = 동시 잠수 수 */
data class PlanRec(val id: String, val name: String, val days: Int, val price: Int, val sessions: Int)

/** 사업자 정보 (전자상거래법상 화면에 보여야 하는 것). 빈 칸은 화면에서 숨긴다 */
data class BusinessRec(
    val name: String = "",
    val owner: String = "",
    val regNo: String = "",
    val mailOrderNo: String = "",
    val address: String = "",
    val phone: String = "",
    val email: String = "",
)

/** 판매 설정. [bank] = 입금 계좌 안내 (로그인한 사람에게만 보이므로 공개 [publicJson] 에는 없다) */
data class SiteRec(
    val plans: List<PlanRec>,
    val bank: String = "",
    val business: BusinessRec = BusinessRec(),
    val notice: String = "",
)

/**
 * 판매 설정 `data/site.json` (요금제·계좌 안내·사업자 정보·공지). 파일이 없으면 기본값 (파일을 만들지는 않는다).
 * 운영자가 화면에서 바꾸면 [save] 로 저장한다.
 */
class Site(private val file: File) {
    private val gson = Gson()
    @Volatile private var cur: SiteRec = load()

    fun get(): SiteRec = cur

    /** 저장한다. [validate] 에 걸리는 값은 저장하지 않고 IllegalArgumentException */
    fun save(s: SiteRec) {
        validate(s)?.let { throw IllegalArgumentException(it) }
        file.writeAtomic(gson.toJson(s))
        cur = s
    }

    fun plan(id: String): PlanRec? = cur.plans.firstOrNull { it.id == id }

    /** 로그인 없이 보이는 것: 요금제·사업자 정보·공지 (계좌 안내는 뺀다) */
    fun publicJson(): JsonObject {
        val s = cur
        return JsonObject().apply {
            add("plans", gson.toJsonTree(s.plans))
            add("business", gson.toJsonTree(s.business))
            addProperty("notice", s.notice)
        }
    }

    private fun load(): SiteRec {
        if (!file.exists()) return DEFAULT
        return try {
            // Gson 은 파일에 없는 키를 기본값이 아니라 null 로 둔다 → 아래에서 기본값으로 채운다
            val raw = gson.fromJson(file.readText(Charsets.UTF_8), SiteRec::class.java)
            @Suppress("USELESS_ELVIS", "UNNECESSARY_SAFE_CALL")
            SiteRec(
                plans = raw.plans?.filter { it.id != null && it.name != null } ?: DEFAULT.plans,
                bank = raw.bank ?: "",
                business = raw.business ?: BusinessRec(),
                notice = raw.notice ?: "",
            )
        } catch (e: Exception) {
            Log.w("판매 설정(${file.name})을 읽지 못해 기본값을 씁니다", e)
            DEFAULT
        }
    }

    companion object {
        private val PLAN_ID = Regex("[a-z0-9_-]{1,20}")

        /** 저장해도 되는 값인지: 맞으면 null, 아니면 운영자에게 보여 줄 이유 */
        fun validate(s: SiteRec): String? {
            if (s.plans.size !in 1..10) return "요금제는 1~10개여야 합니다"
            val ids = HashSet<String>()
            for (p in s.plans) {
                if (!PLAN_ID.matches(p.id)) return "요금제 id 는 영문 소문자·숫자·-·_ 1~20자여야 합니다"
                if (!ids.add(p.id)) return "요금제 id 가 겹칩니다: ${p.id}"
                if (p.name.isBlank() || p.name.length > 30) return "요금제 이름은 1~30자여야 합니다"
                if (p.days !in 1..3650) return "요금제 일수는 1~3650 이어야 합니다"
                if (p.price !in 0..10_000_000) return "요금제 가격은 0~10,000,000 이어야 합니다"
                if (p.sessions !in 1..10) return "요금제 동시 잠수 수는 1~10 이어야 합니다"
            }
            if (s.bank.length > 500) return "계좌 안내는 500자까지입니다"
            if (s.notice.length > 200) return "공지는 200자까지입니다"
            val b = s.business
            if (listOf(b.name, b.owner, b.regNo, b.mailOrderNo, b.address, b.phone, b.email).any { it.length > 100 }) return "사업자 정보는 칸마다 100자까지입니다"
            return null
        }

        val DEFAULT = SiteRec(plans = listOf(PlanRec("m30", "월 이용권", 30, 0, 2)))
    }
}
