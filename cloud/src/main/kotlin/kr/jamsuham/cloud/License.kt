package kr.jamsuham.cloud

/**
 * 지금 클라우드 잠수를 쓸 수 있는지와 그 근거.
 * [source] = license(이용권) | open(premiumMode=open) | free(무료 이용권 명단 premium.txt) | suspended(정지) | none.
 * [until] = 끝나는 때 (무기한·끝이 없으면 null — 무기한이면 [forever]), [sessions] = 동시 잠수 수 (쓸 수 없으면 0), [reason] = 정지 사유
 */
data class Allowance(val active: Boolean, val source: String, val until: Long?, val forever: Boolean, val sessions: Int, val reason: String? = null)

/** 기간 바꾸기의 결과. [Duplicate] = 같은 근거로 이미 바뀌었음 */
sealed class Credit {
    class Done(val member: MemberRec, val entry: LedgerEntry) : Credit()
    object Duplicate : Credit()
    object NoMember : Credit()
}

/** 키 넣기의 결과 */
sealed class Redeem {
    /** [repeat] = 이 회원이 이미 넣은 키를 다시 넣음 (기간은 그대로) */
    class Ok(val member: MemberRec, val key: KeyRec, val repeat: Boolean = false) : Redeem()
    object Invalid : Redeem()
    object Used : Redeem()
    object Revoked : Redeem()
}

/** [until] 까지 남은 날: 한국 날짜의 차이 (0 = 오늘 끝남). 밤 12시 정각에 끝나는 것은 그 앞날이 마지막 날이다 */
fun daysLeft(until: Long, now: Long): Int {
    fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(ChatLogs.SEOUL).toLocalDate().toEpochDay()
    return (day(until - 1) - day(now)).toInt()
}

/**
 * 이용 기간: 누가 잠수할 수 있는지([allowance])와 기간 바꾸기(키·입금 확인·운영자 연장·기간 지정·정지).
 * 기간을 바꾸는 일은 모두 이 객체의 잠금 하나 안에서 한다: 같은 근거인지 보고 → 기록 파일에 한 줄 쓰고 디스크까지 내린 뒤 → 회원 파일을 고친다.
 * 회원마다 잠그지 않는 것은 서로 다른 두 회원이 같은 키를 동시에 넣는 것까지 막으려는 것이다 (회원 수백 명 규모라 느려지지 않는다).
 * 회원 파일에 반영하기 전에 꺼지면 다음에 켤 때 [recover] 가 기록 파일대로 맞춘다.
 */
class License(
    private val config: Config,
    private val store: DataStore,
    private val premium: Premium,
    val ledger: Ledger,
    val keys: Keys,
) {
    /** 시험 전용: 켜면 기록 파일에 쓴 직후 예외를 던진다 (회원 파일에 반영하기 전에 서버가 꺼진 것처럼) */
    @Volatile var crashAfterLedgerForTest = false

    fun allowance(m: MemberRec, now: Long = System.currentTimeMillis()): Allowance {
        val until = m.licenseUntil
        val forever = until == MemberRec.FOREVER
        val licensed = until != null && (forever || until > now)
        val licenseEnd = if (licensed && !forever) until else null
        if (m.suspended) return Allowance(false, "suspended", licenseEnd, licensed && forever, 0, m.suspendReason)
        val open = config.premiumMode == "open"
        // 무료 이용권 명단: 회원의 계정 하나라도 premium.txt 에 있으면. 끝나는 때는 그 가운데 가장 늦은 것 (하나라도 기한이 없으면 무기한)
        var listed = false
        var listForever = false
        var listUntil: Long? = null
        if (!open) {
            for (a in store.accountsOf(m.id)) {
                val s = premium.status(a.uuid, a.name)
                if (!s.active) continue
                listed = true
                val u = s.untilMs
                if (u == null) listForever = true else if (listUntil == null || u > listUntil) listUntil = u
            }
        }
        val sessions = maxOf(if (licensed) m.sessions else 0, if (open || listed) config.maxSessionsPerMember else 0)
        return when {
            licensed -> Allowance(true, "license", licenseEnd, forever, sessions)
            open -> Allowance(true, "open", null, false, sessions)
            listed -> Allowance(true, "free", if (listForever) null else listUntil, listForever, sessions)
            else -> Allowance(false, "none", null, false, 0)
        }
    }

    /**
     * 이용 기간을 늘린다 (키·입금 확인·운영자 연장·나중의 자동결제가 모두 이것을 부른다).
     * 무기한이면 무기한, 지금 무기한이면 그대로, 아니면 max(지금, 남은 기간의 끝) + [days]일. 동시 잠수 수는 이번 것으로 바뀐다.
     */
    fun credit(memberId: String, days: Int?, forever: Boolean, sessions: Int, kind: String, ref: String, by: String, plan: String? = null, note: String? = null): Credit =
        creditAt(memberId, days, forever, sessions, kind, ref, by, plan, note, System.currentTimeMillis())

    private fun creditAt(memberId: String, days: Int?, forever: Boolean, sessions: Int, kind: String, ref: String, by: String, plan: String?, note: String?, now: Long): Credit {
        require(forever || days != null) { "일수가 없습니다" }
        synchronized(this) {
            if (ledger.has(ref)) return Credit.Duplicate
            val m = store.member(memberId) ?: return Credit.NoMember
            val cur = m.licenseUntil
            val until = when {
                forever || cur == MemberRec.FOREVER -> MemberRec.FOREVER
                else -> maxOf(now, cur ?: 0L) + days!! * 86_400_000L
            }
            return change(m, kind, ref, by, now, plan, days, forever, until, sessions, m.suspended, m.suspendReason, note)
        }
    }

    /** 운영자의 기간 지정: 기간을 [until] 로(null = 이용권 없음, [MemberRec.FOREVER] = 무기한), 동시 잠수 수를 [sessions] 로 (환불 때 줄이기 등) */
    fun setLicense(memberId: String, until: Long?, sessions: Int, by: String, ref: String, note: String? = null): Credit {
        synchronized(this) {
            if (ledger.has(ref)) return Credit.Duplicate
            val m = store.member(memberId) ?: return Credit.NoMember
            return change(m, "admin_set", ref, by, System.currentTimeMillis(), null, null, until == MemberRec.FOREVER, until, sessions, m.suspended, m.suspendReason, note)
        }
    }

    /** 정지(사유는 기록의 note 에도 남긴다)·정지 풀기. 정지는 잠수만 막고 기간은 그대로 둔다 */
    fun setSuspended(memberId: String, on: Boolean, reason: String?, by: String, ref: String): Credit {
        synchronized(this) {
            if (ledger.has(ref)) return Credit.Duplicate
            val m = store.member(memberId) ?: return Credit.NoMember
            return change(
                m, if (on) "suspend" else "unsuspend", ref, by, System.currentTimeMillis(), null, null, false,
                m.licenseUntil, m.sessions, on, if (on) reason else null, if (on) reason else null,
            )
        }
    }

    /**
     * 잠금 안에서 부른다. 기록 파일에 한 줄(전·후 값) 쓰고 디스크까지 내린 뒤 회원 파일을 고친다.
     * 회원 파일은 다시 읽어 이용권 칸만 바꾼다 (이용권 칸을 쓰는 곳은 모두 이 잠금 안이라, 위에서 읽은 값이 지금 값이다).
     * 기록을 쓴 뒤에는 그 사이 회원이 지워졌어도 Done (기록 파일이 기준 — 키도 쓴 것으로 남는다)
     */
    private fun change(
        m: MemberRec, kind: String, ref: String, by: String, now: Long, plan: String?, days: Int?, forever: Boolean,
        untilAfter: Long?, sessionsAfter: Int, suspendedAfter: Boolean, reasonAfter: String?, note: String?,
    ): Credit.Done {
        val entry = ledger.append { seq ->
            LedgerEntry(
                seq, now, m.id, kind, ref, by, plan, days, forever,
                untilBefore = m.licenseUntil, untilAfter = untilAfter, sessionsBefore = m.sessions, sessionsAfter = sessionsAfter,
                suspendedBefore = m.suspended, suspendedAfter = suspendedAfter, note = note,
            )
        }
        if (crashAfterLedgerForTest) throw IllegalStateException("시험: 기록 파일에 쓴 직후 꺼짐")
        fun apply(cur: MemberRec) =
            cur.copy(licenseUntil = untilAfter, sessions = sessionsAfter, suspended = suspendedAfter, suspendReason = reasonAfter, ledgerSeq = entry.seq)
        val saved = store.updateMember(m.id) { apply(it) } ?: apply(m)
        return Credit.Done(saved, entry)
    }

    /**
     * 키 넣기: 정해진 모양으로 바꾼 뒤 없는 키 [Redeem.Invalid], 취소한 키 [Redeem.Revoked], 쓴 키 [Redeem.Used].
     * 아니면 그 키의 일수·동시 수로 기간을 늘리고(근거 key:<키>) 키를 쓴 것으로 적는다.
     * 기록 파일에는 있는데 키 파일에 적지 못한 키(적기 전에 꺼짐)는 기록 파일이 막는다 → 기록에 적힌 회원이 쓴 것으로 적고 [Redeem.Used]
     */
    fun redeem(memberId: String, input: String, now: Long = System.currentTimeMillis()): Redeem {
        val key = LicenseKeys.normalize(input) ?: return Redeem.Invalid
        synchronized(this) {
            val k = keys.find(key) ?: return Redeem.Invalid
            val ref = "key:$key"
            // 기록 파일에 이미 있는 키: 같은 회원이 넣은 것이면 (넣다가 기록 뒤 오류가 나서 다시 누름) 성공으로 답한다 — 기간은 그대로.
            // 키 파일이 아직 모르면 기록대로 적는다 (취소 표시가 늦게 붙었어도 기록이 먼저다)
            if (ledger.has(ref)) {
                val first = ledger.entries().lastOrNull { it.ref == ref }
                keys.markUsedIfUnused(key, first?.member ?: memberId, first?.at ?: now)
                if (first == null || first.member != memberId || first.kind != "key") return Redeem.Used
                return Redeem.Ok(store.member(memberId) ?: return Redeem.Invalid, keys.find(key) ?: k, repeat = true)
            }
            if (k.revokedAt != null) return Redeem.Revoked
            if (k.usedBy != null) return Redeem.Used
            return when (val c = creditAt(memberId, k.days, k.forever, k.sessions, "key", ref, "member:$memberId", k.plan, null, now)) {
                is Credit.Done -> {
                    keys.markUsed(key, memberId, now)
                    Redeem.Ok(c.member, keys.find(key) ?: k)
                }
                // 기록에 있는 키는 위에서 이미 걸렀다 (같은 잠금 안)
                Credit.Duplicate -> Redeem.Used
                Credit.NoMember -> Redeem.Invalid
            }
        }
    }

    /**
     * 키 취소 (운영자). [redeem] 과 같은 잠금 안에서 한다 — 그렇지 않으면 redeem 이 기간을 늘린 뒤 키를 쓴 것으로 적기 전에 취소가 끼어들어
     * "취소하고 쓴" 키가 되면서 운영자에게는 취소됐다고 답한다. 없거나 이미 쓴 키면 false
     */
    fun revoke(key: String, now: Long): Boolean = synchronized(this) { keys.revoke(key, now) }

    /**
     * 켤 때 한 번 (웹을 열기 전): 기록 파일에는 있는데 회원 파일에 반영되지 않은 변경(기록 뒤 꺼짐)을 회원 파일에 맞추고,
     * 기록 파일의 키 사용을 키 파일에 맞춘다. 정지 사유는 놓친 기록 가운데 정지한 줄의 사유 (없으면 회원 파일의 것)
     */
    fun recover() {
        synchronized(this) {
            val all = ledger.entries()
            for (m in store.allMembers()) {
                val missed = all.filter { it.member == m.id && it.seq > m.ledgerSeq }
                val last = missed.lastOrNull() ?: continue
                val reason = if (!last.suspendedAfter) null else missed.lastOrNull { it.kind == "suspend" }?.note ?: m.suspendReason
                store.updateMember(m.id) {
                    it.copy(licenseUntil = last.untilAfter, sessions = last.sessionsAfter, suspended = last.suspendedAfter, suspendReason = reason, ledgerSeq = last.seq)
                }
                Log.w("기록 파일에 있는데 회원 파일에 반영되지 않은 이용권 변경 ${missed.size}건을 맞췄습니다: ${m.name}")
            }
            for (e in all) if (e.kind == "key") keys.markUsedIfUnused(e.ref.removePrefix("key:"), e.member, e.at)
        }
    }
}
