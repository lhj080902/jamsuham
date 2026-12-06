package kr.jamsuham.cloud

import com.google.gson.Gson
import java.io.File

/**
 * 입금 요청 하나. 요금제의 이름·가격·일수·동시 수는 요청할 때의 값을 그대로 적는다 (그 뒤 요금제를 고쳐도 이 요청은 그대로).
 * [status] = pending | confirmed | rejected | cancelled
 */
data class DepositRec(
    val id: String,
    val member: String,
    val depositor: String,
    val plan: String,
    val planName: String,
    val amount: Int,
    val days: Int,
    val sessions: Int,
    val createdAt: Long,
    val status: String,
    val decidedAt: Long? = null,
    val decidedBy: String? = null,
    val reason: String? = null,
)

/** 입금 확인의 결과 */
sealed class Confirm {
    class Done(val deposit: DepositRec) : Confirm()
    /** 이 입금 번호가 기록 파일에 다른 입금으로 이미 있다 — 대기로 남기고 운영자가 확인한다 */
    object Conflict : Confirm()
    /** 없거나 이미 처리한 입금 */
    object NotPending : Confirm()
    /** 그 사이 회원이 탈퇴했다 — 입금은 대기로 남겨 운영자가 거절·환불하게 한다 */
    object MemberGone : Confirm()
}

/** 입금 거절·취소의 결과 */
sealed class Decline {
    class Done(val deposit: DepositRec) : Decline()
    /** 없거나 이미 처리한 입금 (취소면 대기 중인 요청이 없음) */
    object NotPending : Decline()
    /** 확인하다 기록 파일에 쓴 뒤 오류가 나 대기로 남아 있던 입금 — 기간이 이미 반영돼 있어 거절·취소하지 않고 확인됨으로 맞췄다 */
    class AlreadyCredited(val deposit: DepositRec) : Decline()
    /** 이 입금 번호가 기록 파일에 다른 입금으로 이미 있다 — 그대로 대기로 두고 운영자가 확인한다 */
    object Conflict : Decline()
}

/**
 * 입금 요청 `data/deposits.json` (통째로 다시 쓴다). 번호는 "D" + 파일 안의 nextId (1부터).
 * 상태를 바꾸는 일은 모두 이 객체의 잠금 안에서 한다 (이용 기간 쪽 잠금은 [License] 가 따로 잡는다: 잠금 순서는 늘 Deposits → License).
 * 확인은 이용 기간을 먼저 늘리고(근거 dep:<번호>) 그 뒤 confirmed 로 적는다 — 그 사이 꺼지면 [recover] 가 기록 파일을 보고 맞춘다.
 */
class Deposits(private val file: File, private val license: License) {
    private val DEP_REF = Regex("dep:D([0-9]+)")
    private class State(var nextId: Long = 1, val deposits: ArrayList<DepositRec> = ArrayList())

    private val gson = Gson()
    private val state: State = load()

    private fun load(): State {
        if (!file.exists()) return State()
        return try {
            val raw = gson.fromJson(file.readText(Charsets.UTF_8), State::class.java)
            @Suppress("SENSELESS_COMPARISON")
            State(raw.nextId.coerceAtLeast(1), ArrayList(raw.deposits?.filter { it.id != null && it.member != null } ?: emptyList()))
        } catch (t: Throwable) {
            // 읽지 못한 파일을 다음 저장이 덮어쓰지 않게 따로 남겨 둔다 (대기 중인 입금이 들어 있다)
            val copy = File(file.absoluteFile.parentFile, "${file.name}.broken-" + System.currentTimeMillis())
            file.copyTo(copy)
            Log.w("입금 파일(${file.name})을 읽지 못했습니다. 원본을 ${copy.name} 으로 남겨 둡니다", t)
            State()
        }
    }

    private fun save() {
        file.writeAtomic(gson.toJson(state))
    }

    /** 새 요청. 그 회원에게 대기 중인 것이 있으면 null */
    @Synchronized
    fun request(memberId: String, depositor: String, plan: PlanRec, now: Long): DepositRec? {
        if (state.deposits.any { it.member == memberId && it.status == "pending" }) return null
        val rec = DepositRec("D${state.nextId}", memberId, depositor, plan.id, plan.name, plan.price, plan.days, plan.sessions, now, "pending")
        state.nextId++
        state.deposits.add(rec)
        save()
        return rec
    }

    /** 회원이 대기 중인 자기 요청을 취소한다. 기간이 이미 반영된 입금이면 취소하지 않는다 ([credited]) */
    @Synchronized
    fun cancel(memberId: String): Decline {
        val i = state.deposits.indexOfFirst { it.member == memberId && it.status == "pending" }
        if (i < 0) return Decline.NotPending
        credited(i, state.deposits[i])?.let { return it }
        val done = state.deposits[i].copy(status = "cancelled", decidedAt = System.currentTimeMillis(), decidedBy = "member:$memberId")
        state.deposits[i] = done
        save()
        return Decline.Done(done)
    }

    /**
     * 입금 확인: 이용 기간을 늘리고(kind deposit, 근거 dep:<번호>) confirmed 로 적는다.
     * 같은 근거로 이미 늘어나 있으면(기록은 있는데 이 파일에 적기 전에 꺼짐) 늘리지 않고 confirmed 만 적는다. 회원이 없으면 [Confirm.MemberGone]
     */
    @Synchronized
    fun confirm(id: String, by: String): Confirm {
        val i = state.deposits.indexOfFirst { it.id == id }
        val d = state.deposits.getOrNull(i) ?: return Confirm.NotPending
        if (d.status != "pending") return Confirm.NotPending
        when (license.credit(d.member, d.days, false, d.sessions, "deposit", "dep:$id", by, d.plan, null)) {
            is Credit.Done -> {}
            // 같은 번호의 기록이 이미 있다: 이 입금의 기록일 때만 확인된 것으로 본다 (입금 파일이 사라졌다 다시 만들어져 번호가 겹쳤다면
            // 다른 입금의 기록이라, 확인으로 적으면 낸 사람의 기간이 늘지 않는다)
            Credit.Duplicate -> if (!isOwnEntry(d)) {
                Log.w("[입금] ${d.id} 의 번호가 기록 파일에 다른 입금으로 이미 있어 확인하지 않았습니다")
                return Confirm.Conflict
            }
            Credit.NoMember -> return Confirm.MemberGone
        }
        val done = d.copy(status = "confirmed", decidedAt = System.currentTimeMillis(), decidedBy = by)
        state.deposits[i] = done
        save()
        return Confirm.Done(done)
    }

    /** 거절 (사유는 요청한 회원에게 보인다). 기간이 이미 반영된 입금이면 거절하지 않는다 ([credited]) */
    @Synchronized
    fun reject(id: String, by: String, reason: String): Decline {
        val i = state.deposits.indexOfFirst { it.id == id }
        val d = state.deposits.getOrNull(i) ?: return Decline.NotPending
        if (d.status != "pending") return Decline.NotPending
        credited(i, d)?.let { return it }
        val done = d.copy(status = "rejected", decidedAt = System.currentTimeMillis(), decidedBy = by, reason = reason)
        state.deposits[i] = done
        save()
        return Decline.Done(done)
    }

    /**
     * 거절·취소하기 전에: 기록 파일에 이 입금의 dep:<번호> 가 이미 있으면 (확인하다 기록 뒤 오류) 기간은 이미 늘어난 것이다 —
     * 켤 때([recover])처럼 확인된 것으로 맞추고 [Decline.AlreadyCredited]. 다른 입금의 기록이면 아무것도 바꾸지 않고 [Decline.Conflict].
     * 기록이 없으면 null (거절·취소해도 된다)
     */
    private fun credited(i: Int, d: DepositRec): Decline? {
        if (!license.ledger.has("dep:${d.id}")) return null
        if (!isOwnEntry(d)) {
            Log.w("[입금] ${d.id} 의 번호가 기록 파일에 다른 입금으로 이미 있어 거절·취소하지 않았습니다 (대기로 둡니다)")
            return Decline.Conflict
        }
        val e = license.ledger.entries().lastOrNull { it.ref == "dep:${d.id}" }
        val done = d.copy(status = "confirmed", decidedAt = e?.at, decidedBy = e?.by)
        state.deposits[i] = done
        save()
        Log.w("[입금] ${d.id} 는 기간이 이미 반영돼 있어 거절·취소하지 않고 확인된 것으로 맞췄습니다")
        return Decline.AlreadyCredited(done)
    }

    @Synchronized
    fun find(id: String): DepositRec? = state.deposits.firstOrNull { it.id == id }

    @Synchronized
    fun pendingOf(memberId: String): DepositRec? = state.deposits.firstOrNull { it.member == memberId && it.status == "pending" }

    /** 그 회원의 요청, 최근 것부터 */
    @Synchronized
    fun listOf(memberId: String, limit: Int): List<DepositRec> = state.deposits.asReversed().filter { it.member == memberId }.take(limit)

    /** [status] 가 null 이면 모두. 최근 것부터 */
    @Synchronized
    fun list(status: String?, limit: Int): List<DepositRec> = state.deposits.asReversed().filter { status == null || it.status == status }.take(limit)

    /** 기록 파일의 dep:<번호> 가 이 입금의 것인지 (같은 회원의 입금 기록) */
    private fun isOwnEntry(d: DepositRec): Boolean =
        license.ledger.entries().firstOrNull { it.ref == "dep:${d.id}" }?.let { it.member == d.member && it.kind == "deposit" } == true

    /**
     * 켤 때 한 번: 다음 번호를 기록 파일·이 파일의 가장 큰 번호보다 크게 올리고 (입금 파일이 사라졌거나 옛것이어도 번호가 겹치지 않게),
     * 기록 파일에 dep:<번호> 가 있는데 아직 대기인 요청은 확인된 것으로 맞춘다 (기록 뒤·이 파일 저장 전에 꺼짐).
     * 기록이 다른 회원·다른 종류의 것이면 맞추지 않고 경고만 한다 (대기로 남아 운영자가 본다)
     */
    @Synchronized
    fun recover(ledger: Ledger) {
        var changed = false
        val numbers = ledger.entries().mapNotNull { DEP_REF.matchEntire(it.ref)?.groupValues?.get(1)?.toLongOrNull() } +
            state.deposits.mapNotNull { it.id.removePrefix("D").toLongOrNull() }
        val highest = numbers.maxOrNull() ?: 0L
        if (state.nextId <= highest) {
            state.nextId = highest + 1
            changed = true
        }
        for ((i, d) in state.deposits.withIndex()) {
            if (d.status != "pending" || !ledger.has("dep:${d.id}")) continue
            if (!isOwnEntry(d)) {
                Log.w("[입금] ${d.id} 의 번호가 기록 파일에 다른 입금으로 이미 있어 확인으로 맞추지 않았습니다 (대기로 둡니다)")
                continue
            }
            val e = ledger.entries().lastOrNull { it.ref == "dep:${d.id}" }
            state.deposits[i] = d.copy(status = "confirmed", decidedAt = e?.at, decidedBy = e?.by)
            changed = true
            Log.w("기록 파일에는 있는데 입금 파일에는 대기인 입금 ${d.id} 를 확인된 것으로 맞췄습니다")
        }
        if (changed) save()
    }
}
