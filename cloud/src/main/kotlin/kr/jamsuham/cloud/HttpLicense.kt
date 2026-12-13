package kr.jamsuham.cloud

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.str

// 회원의 이용권 경로 (GET license · POST license/redeem · POST|DELETE license/deposit). 모두 약관에 동의한 회원만.
// 기간이 바뀐 곳(키·입금 확인·운영자의 연장·지정·정지)은 licenseChanged 로 그 회원의 화면들에 "license" 소식을 보낸다.

/** 이용 가능 여부 JSON. 무기한이면 forever=true 에 until=null, 쓸 수 없거나 기한이 없어도 until 은 null (키는 늘 둔다) */
internal fun allowanceJson(a: Allowance): JsonObject = jsonOf(
    "active" to a.active, "source" to a.source, "until" to (a.until?.takeIf { !a.forever }?.let { com.google.gson.JsonPrimitive(it) } ?: JsonNull.INSTANCE),
    "forever" to a.forever, "sessions" to a.sessions, "reason" to (a.reason?.let { com.google.gson.JsonPrimitive(it) } ?: JsonNull.INSTANCE),
)

internal fun planJson(p: PlanRec): JsonObject = jsonOf("id" to p.id, "name" to p.name, "days" to p.days, "price" to p.price, "sessions" to p.sessions)

/** 입금 요청 JSON. 처리한 운영자(decidedBy)는 운영자 화면([admin])에만 */
internal fun depositJson(d: DepositRec, admin: Boolean = false, memberName: String? = null): JsonObject = jsonOf(
    "id" to d.id, "depositor" to d.depositor, "plan" to d.plan, "planName" to d.planName, "amount" to d.amount,
    "days" to d.days, "sessions" to d.sessions, "createdAt" to d.createdAt, "status" to d.status,
    "decidedAt" to d.decidedAt, "reason" to d.reason,
    "member" to d.member.takeIf { admin }, "memberName" to memberName.takeIf { admin },
    "decidedBy" to d.decidedBy.takeIf { admin },
)

/** 기간이 바뀐 회원의 열려 있는 화면들에 지금의 이용 가능 여부를 알린다 */
internal fun HttpApi.licenseChanged(memberId: String) = sessions.licenseChanged(memberId)

private val depositNews = Any()

/** 입금 요청이 생겼거나 처리됐다: 운영 화면을 쓰는 사람들의 열린 화면에 대기 중인 수와 그 요청을 알린다 */
internal fun HttpApi.depositChanged(d: DepositRec) = synchronized(depositNews) { // 하나씩 — 마지막에 나간 수가 지금 값이게
    sessions.notifyStaff(
        "deposit",
        jsonOf(
            "pending" to deposits.list("pending", Int.MAX_VALUE).size,
            "deposit" to jsonOf("id" to d.id, "status" to d.status, "depositor" to d.depositor, "amount" to d.amount),
        ),
    )
}

private const val WRONG_KEY = "키를 너무 많이 틀렸습니다. 10분 뒤 다시 시도해 주세요"

internal fun HttpApi.licenseRoute(ex: HttpExchange, ip: String, b: String?, c: String?, method: String) {
    val w = whoAgreed(ex)
    val m = w.member
    when {
        b == null && method == "GET" -> {
            val s = site.get()
            val plans = JsonArray().also { arr -> s.plans.forEach { arr.add(planJson(it)) } }
            val recent = JsonArray().also { arr -> deposits.listOf(m.id, 10).forEach { arr.add(depositJson(it)) } }
            ok(
                ex, "allowance" to allowanceJson(license.allowance(m)), "plans" to plans, "bank" to s.bank, "notice" to s.notice,
                "deposits" to recent, "pending" to (deposits.pendingOf(m.id)?.let { depositJson(it) } ?: JsonNull.INSTANCE),
            )
        }

        b == "redeem" && c == null && method == "POST" -> {
            // 틀린 키만 센다: 이미 찼으면 맞는 키여도 받지 않는다
            val memberKey = "redeemfail:m:${m.id}"
            val ipKey = "redeemfail:ip:$ip"
            if (isBlocked(memberKey, 10, 600) || isBlocked(ipKey, 20, 600)) throw ApiError(429, "rate_limited", WRONG_KEY)
            val input = body(ex).str("key").orEmpty()
            when (val r = license.redeem(m.id, input)) {
                is Redeem.Ok -> {
                    val k = r.key
                    // 다시 넣기 = 이 회원이 이미 넣은 키 (넣다가 오류가 나서 다시 누름) — 기간은 그대로, 틀린 키로 세지 않는다
                    if (r.repeat) Log.i("[이용권] ${m.name}: 이미 넣은 키를 다시 넣음 (기간 그대로)")
                    else Log.i("[이용권] ${m.name}: 키 사용 (${if (k.forever) "무기한" else "${k.days}일"})")
                    licenseChanged(m.id)
                    ok(ex, "allowance" to allowanceJson(license.allowance(store.member(m.id) ?: r.member)))
                }
                else -> {
                    countFailure(memberKey, 10, 600)
                    countFailure(ipKey, 20, 600)
                    when (r) {
                        Redeem.Used -> throw ApiError(409, "key_used", "이미 사용한 키입니다")
                        Redeem.Revoked -> throw ApiError(409, "key_revoked", "취소된 키입니다")
                        else -> throw ApiError(400, "key_invalid", "올바른 키가 아닙니다")
                    }
                }
            }
        }

        b == "deposit" && c == null && method == "POST" -> {
            val o = body(ex)
            val plan = o.str("plan")?.let { site.plan(it) } ?: throw ApiError(400, "bad_request", "요금제를 골라 주세요")
            val depositor = (o.str("depositor") ?: "").replace(Regex("\\p{Cntrl}"), "").trim()
            if (depositor.isEmpty() || depositor.length > 20) throw ApiError(400, "bad_request", "입금자 이름은 1~20자로 적어 주세요")
            // 요청→취소를 되풀이해 입금 파일을 키우지 못하게 (회원당 1시간에 10번)
            limit("deposit:${m.id}", 10, 3600)
            val d = deposits.request(m.id, depositor, plan, System.currentTimeMillis())
                ?: throw ApiError(409, "deposit_pending", "확인을 기다리는 입금 요청이 이미 있습니다")
            Log.i("[입금] ${d.id} 요청 — ${m.name} ${plan.name} (${plan.price}원)")
            depositChanged(d)
            ok(ex, "deposit" to depositJson(d))
        }

        b == "deposit" && c == null && method == "DELETE" -> {
            when (val r = deposits.cancel(m.id)) {
                is Decline.Done -> {
                    depositChanged(r.deposit)
                    ok(ex)
                }
                // 확인하다 기록 파일에 쓴 뒤 오류가 났던 입금: 기간은 이미 늘었다 (확인됨으로 맞춤)
                is Decline.AlreadyCredited -> {
                    licenseChanged(m.id)
                    depositChanged(r.deposit)
                    throw ApiError(409, "already_credited", "이 입금은 이미 확인돼 기간이 반영됐습니다. 취소할 수 없습니다")
                }
                Decline.Conflict -> throw ApiError(409, "deposit_conflict", "이 입금 요청은 지금 취소할 수 없습니다. 운영자에게 문의해 주세요")
                Decline.NotPending -> throw ApiError(404, "not_found", "대기 중인 입금 요청이 없습니다")
            }
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}
