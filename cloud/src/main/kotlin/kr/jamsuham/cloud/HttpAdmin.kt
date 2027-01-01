package kr.jamsuham.cloud

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.long
import kr.jamsuham.core.cloud.obj
import kr.jamsuham.core.cloud.str

// 운영자 경로 (/api/admin/…). 약관에 동의한 회원 가운데 주인(admins= 에 계정이 있는 회원)과 관리자(주인이 추가한 회원)만, 아니면 403 forbidden.
// 관리자는 입금·키·회원만 다룬다: 판매 설정 바꾸기·관리자 목록·회원 대신 탈퇴시키기는 주인만(403 owner_only), 주인·관리자의 이용권에는 손대지 못한다(403 staff_target).
// 기간을 바꾸는 요청(연장·지정·정지·풀기·기각하면서 막기)은 화면이 만든 요청 번호(ref)를 붙인다: 같은 ref 를 다시 보내면 한 번만 반영되고 duplicate 로 답한다.

private val gson = Gson()
private val REF = Regex("[A-Za-z0-9_-]{8,64}")

internal fun bad(message: String): Nothing = throw ApiError(400, "bad_request", message)

/** 요청한 운영자. [by] = 기록에 적을 "admin:<uuid>" (주인이면 admins= 에 있는 계정, 관리자면 로그인한 계정) */
private class Operator(val who: Who, val role: Role, val by: String)

/** 주인과 관리자만: 약관 동의까지 확인한다 */
private fun HttpApi.admin(ex: HttpExchange): Operator {
    val w = whoAgreed(ex)
    val role = roles.of(w.member)
    val all = store.accountsOf(w.member.id).map { it.uuid }
    val uuids = all.filter { config.isAdmin(listOf(it)) }.ifEmpty { all }
    val uuid = w.account?.uuid?.takeIf { it in uuids } ?: uuids.firstOrNull()
    if (role == Role.NONE || uuid == null) throw ApiError(403, "forbidden", "운영자만 쓸 수 있습니다")
    return Operator(w, role, "admin:$uuid")
}

private fun Operator.ownerOnly() {
    if (role != Role.OWNER) throw ApiError(403, "owner_only", "주인만 할 수 있습니다")
}

/** 관리자는 주인·관리자(자기 포함, 정지된 관리자도)의 이용권에 손대지 못한다. [m] = null 은 탈퇴한 회원 */
private fun HttpApi.touch(op: Operator, m: MemberRec?) {
    if (op.role != Role.OWNER && m != null && roles.marked(m) != Role.NONE) throw ApiError(403, "staff_target", "주인과 관리자의 이용권은 주인만 바꿀 수 있습니다")
}

/** 요청 번호: 모양이 맞아야 하고 기록의 근거는 admin:<번호> */
internal fun refOf(o: JsonObject): String {
    val ref = o.str("ref") ?: bad("요청 번호(ref)가 없습니다")
    if (!REF.matches(ref)) bad("요청 번호(ref)는 영문·숫자·-·_ 8~64자여야 합니다")
    return "admin:$ref"
}

/** [key] 가 없으면 null, 있는데 숫자가 아니거나 [range] 밖이면 400 */
private fun intIn(o: JsonObject, key: String, range: IntRange, label: String): Int? {
    if (!o.has(key) || o.get(key) is JsonNull) return null
    val v = o.long(key) ?: bad("$label 은 숫자여야 합니다")
    if (v !in range.first.toLong()..range.last.toLong()) bad("$label 은 ${range.first}~${range.last} 이어야 합니다")
    return v.toInt()
}

private fun noteOf(o: JsonObject, max: Int = 200): String? {
    val n = o.str("note")?.replace(Regex("\\p{Cntrl}"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (n.length > max) bad("메모는 ${max}자까지입니다")
    return n
}

private fun HttpApi.memberOrNotFound(id: String): MemberRec = store.member(id) ?: throw ApiError(404, "not_found", "회원을 찾을 수 없습니다")

private fun HttpApi.accountList(m: MemberRec) = JsonArray().also { arr -> store.accountsOf(m.id).forEach { arr.add(jsonOf("uuid" to it.uuid, "name" to it.name)) } }

/** 관리자 탭의 한 줄: 주인이거나 관리자인 회원. 주인에게는 추가한 때·사람이 없다 (설정 파일에 적힌 계정) */
private fun HttpApi.staffRow(m: MemberRec): JsonObject {
    val staff = roles.marked(m) == Role.STAFF
    return jsonOf(
        "id" to m.id, "name" to m.name, "accounts" to accountList(m), "role" to roles.marked(m).name.lowercase(), "suspended" to m.suspended,
        "since" to m.staffSince.takeIf { staff }, "byName" to nameOfBy(store, m.staffBy).takeIf { staff },
    )
}

/** 이 날수 안에 끝나는 이용권이 "곧 끝남" */
private const val SOON_DAYS = 7
private val FILTERS = setOf("using", "active", "soon", "suspended", "none")

/** 회원 한 사람을 [at] 때의 값으로 본 것: 이용 가능 여부, 남은 날(null = 무기한이거나 쓸 수 없음), 지금 쓰고 있는 것(null = 안 씀) */
internal class MemberView(val m: MemberRec, val a: Allowance, val now: JsonObject?, at: Long) {
    val daysLeft: Int? = a.until?.takeIf { a.active && !a.forever }?.let { daysLeft(it, at) }
    /** 켜 둔 잠수 수 */
    val playing: Int = now?.getAsJsonArray("servers")?.size() ?: 0

    fun fits(filter: String): Boolean = when (filter) {
        "using" -> now != null
        "active" -> a.active
        "soon" -> a.source == "license" && daysLeft != null && daysLeft <= SOON_DAYS
        "suspended" -> m.suspended
        "none" -> !a.active && !m.suspended
        else -> true
    }
}

internal fun HttpApi.viewOf(m: MemberRec, at: Long) = MemberView(m, license.allowance(m, at), sessions.nowOf(m.id), at)

/** 화면에 적을 권한 이름 (staff | owner), 보통 회원이면 null */
private fun HttpApi.roleName(m: MemberRec): String? = roles.marked(m).takeIf { it != Role.NONE }?.name?.lowercase()

internal fun HttpApi.memberRow(v: MemberView): JsonObject {
    val m = v.m
    val accounts = accountList(m)
    val forever = m.licenseUntil == MemberRec.FOREVER
    return jsonOf(
        "role" to roleName(m), "source" to v.a.source, "daysLeft" to v.daysLeft, "now" to v.now,
        "id" to m.id, "name" to m.name, "accounts" to accounts, "createdAt" to m.createdAt, "lastLoginAt" to m.lastLoginAt,
        "until" to (m.licenseUntil?.takeIf { !forever }?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE), "forever" to forever,
        "sessions" to m.sessions, "suspended" to m.suspended, "suspendReason" to (m.suspendReason?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE),
        "lapsedAt" to (m.lapsedAt?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE), "active" to v.a.active,
    )
}

/** 기록 한 줄. 웹에서는 무기한(Long.MAX_VALUE 는 자바스크립트가 못 다룸)을 until=null + forever 로 */
private fun HttpApi.ledgerRow(e: LedgerEntry): JsonObject {
    val o = gson.toJsonTree(e).asJsonObject
    for ((key, flag) in listOf("untilBefore" to "foreverBefore", "untilAfter" to "foreverAfter")) {
        val v = o.get(key)
        val forever = v != null && !v.isJsonNull && v.asLong == MemberRec.FOREVER
        if (forever) o.add(key, JsonNull.INSTANCE)
        o.addProperty(flag, forever)
    }
    nameOfBy(store, e.by)?.let { o.addProperty("byName", it) }
    return o
}

/** [op] 가 만든 키인지(mine)도 적는다 — 관리자가 여럿이면 누가 만든 키인지 보이게 */
private fun HttpApi.keyRow(k: KeyRec, op: Operator): JsonObject = jsonOf(
    "createdByName" to nameOfBy(store, k.createdBy), "mine" to (store.account(k.createdBy.removePrefix("admin:"))?.memberId == op.who.member.id),
    "key" to k.key, "plan" to k.plan, "days" to k.days, "forever" to k.forever, "sessions" to k.sessions, "createdAt" to k.createdAt,
    "createdBy" to k.createdBy, "memo" to k.memo, "usedBy" to k.usedBy, "usedAt" to k.usedAt,
    "usedByName" to k.usedBy?.let { store.member(it)?.name }, "revokedAt" to k.revokedAt,
)

/** 운영 화면의 입금 한 줄: 처리한 사람 이름과, 기다리는 중이면 그 회원의 지금 이용 기간(확인하면 언제까지가 되는지 보이게) */
private fun HttpApi.depositRow(d: DepositRec): JsonObject {
    val m = store.member(d.member)
    val current = m?.takeIf { d.status == "pending" }?.let {
        val forever = it.licenseUntil == MemberRec.FOREVER
        jsonOf("until" to it.licenseUntil?.takeIf { !forever }, "forever" to forever, "sessions" to it.sessions, "suspended" to it.suspended, "role" to roleName(it))
    }
    return depositJson(d, true, m?.name).also { o ->
        nameOfBy(store, d.decidedBy)?.let { o.addProperty("decidedByName", it) }
        if (current != null) o.add("current", current)
    }
}

/** 기간을 바꾼 결과를 답한다: 바뀌었으면 [log] 를 남기고 그 회원 화면에 알림, 같은 요청이면 duplicate */
private fun HttpApi.reply(ex: HttpExchange, c: Credit, memberId: String, log: String, beforeNotify: () -> Unit = {}) {
    when (c) {
        is Credit.Done -> {
            Log.i(log)
            beforeNotify()
            licenseChanged(memberId)
            ok(ex, "allowance" to allowanceJson(license.allowance(c.member)))
        }
        Credit.Duplicate -> ok(ex, "duplicate" to true)
        Credit.NoMember -> throw ApiError(404, "not_found", "회원을 찾을 수 없습니다")
    }
}

private fun parseSite(o: JsonObject): SiteRec {
    fun text(j: JsonObject, key: String): String {
        val e = j.get(key) ?: return ""
        if (e is JsonNull) return ""
        return e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: bad("$key 은 글자여야 합니다")
    }
    val plans = (o.get("plans") as? JsonArray ?: bad("요금제 목록이 없습니다")).map { el ->
        val p = el as? JsonObject ?: bad("요금제 형식이 올바르지 않습니다")
        fun num(key: String) = p.long(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt() ?: bad("요금제의 $key 은 숫자여야 합니다")
        PlanRec(text(p, "id"), text(p, "name"), num("days"), num("price"), num("sessions"))
    }
    val b = o.obj("business") ?: JsonObject()
    val business = BusinessRec(text(b, "name"), text(b, "owner"), text(b, "regNo"), text(b, "mailOrderNo"), text(b, "address"), text(b, "phone"), text(b, "email"))
    return SiteRec(plans, text(o, "bank"), business, text(o, "notice"))
}

internal fun HttpApi.adminRoute(ex: HttpExchange, seg: List<String>, method: String) {
    val op = admin(ex)
    val by = op.by
    // 기록에 적을 이름 — 게임에서 한 일은 표시한다
    val who = op.who.member.name + if (op.who.token.kind == "game") " (게임)" else ""
    val a = seg.getOrNull(0)
    val b = seg.getOrNull(1)
    val c = seg.getOrNull(2)
    val d = seg.getOrNull(3)
    when {
        a == "summary" && b == null && method == "GET" -> {
            val now = System.currentTimeMillis()
            val all = store.allMembers().map { viewOf(it, now) }
            ok(
                ex, "members" to all.size, "activeMembers" to all.count { it.fits("active") }, "soonMembers" to all.count { it.fits("soon") },
                "suspendedMembers" to all.count { it.fits("suspended") }, "usingMembers" to all.count { it.fits("using") }, "usingSessions" to all.sumOf { it.playing },
                "pendingDeposits" to deposits.list("pending", Int.MAX_VALUE).size, "waitingFeedback" to feedback.waiting(),
            )
        }

        // ---- 건의·문의 (3.13.0, HttpFeedback.kt)
        a == "feedback" -> adminFeedbackRoute(ex, by, who, seg.drop(1), method)

        // ---- 폰 알림의 구글 열쇠 (3.15.0, 주인만, HttpPush.kt)
        a == "push" && b == null -> {
            op.ownerOnly()
            adminPushRoute(ex, who, method)
        }

        a == "keys" && b == null && method == "GET" -> {
            val unused = queryOf(ex)["unused"] == "1"
            val keys = license.keys.list().asReversed().filter { !unused || it.usedAt == null && it.revokedAt == null }
            val rows = JsonArray().also { arr -> keys.take(500).forEach { arr.add(keyRow(it, op)) } }
            ok(ex, "keys" to rows)
        }

        a == "keys" && b == null && method == "POST" -> {
            val o = body(ex)
            val plan = o.str("plan")?.let { id -> site.plan(id) ?: bad("없는 요금제입니다") }
            val count = intIn(o, "count", 1..50, "개수") ?: 1
            val memo = o.str("memo")?.replace(Regex("\\p{Cntrl}"), " ")?.trim()?.takeIf { it.isNotEmpty() }
            if (memo != null && memo.length > 100) bad("메모는 100자까지입니다")
            val made = if (plan != null) {
                license.keys.create(count, plan.id, plan.days, false, plan.sessions, memo, by, System.currentTimeMillis())
            } else {
                val forever = o.get("forever").let { it is JsonPrimitive && it.isBoolean && it.asBoolean }
                val days = if (forever) null else intIn(o, "days", 1..3650, "일수") ?: bad("일수 또는 무기한을 정해 주세요")
                val sessions = intIn(o, "sessions", 1..10, "동시 잠수 수") ?: config.maxSessionsPerMember
                license.keys.create(count, null, days, forever, sessions, memo, by, System.currentTimeMillis())
            }
            Log.i("[운영] $who: 키 ${made.size}개 만듦")
            ok(ex, "keys" to JsonArray().also { arr -> made.forEach { arr.add(keyRow(it, op)) } })
        }

        a == "keys" && b != null && c == "revoke" && d == null && method == "POST" -> {
            val key = LicenseKeys.normalize(b)?.takeIf { license.keys.find(it) != null } ?: throw ApiError(404, "not_found", "키를 찾을 수 없습니다")
            // 키를 넣는 일과 같은 잠금 안에서 (없는 키는 위에서 걸렀으므로 false 는 이미 쓴 키)
            if (!license.revoke(key, System.currentTimeMillis())) throw ApiError(409, "key_used", "이미 사용한 키는 취소할 수 없습니다")
            Log.i("[운영] $who: 키 취소")
            ok(ex)
        }

        a == "members" && b == null && method == "GET" -> {
            val query = queryOf(ex)
            val q = query["q"]?.trim()?.lowercase().orEmpty()
            val qUuid = Config.canonUuid(q)
            val filter = query["filter"].orEmpty()
            if (filter.isNotEmpty() && filter !in FILTERS) bad("모르는 거르기입니다")
            val now = System.currentTimeMillis()
            val found = store.allMembers().filter { m ->
                q.isEmpty() || m.id.lowercase().contains(q) || m.name.lowercase().contains(q) ||
                    store.accountsOf(m.id).any { it.name.lowercase().contains(q) || (qUuid.isNotEmpty() && Config.canonUuid(it.uuid).contains(qUuid)) }
            }.map { viewOf(it, now) }.filter { it.fits(filter) }
            // 최근에 로그인한 사람부터. 지금 사용 중은 잠수를 켜 둔 사람 먼저, 곧 끝남은 끝나는 때 순
            val recent = compareByDescending<MemberView> { it.m.lastLoginAt }
            val sorted = found.sortedWith(
                when (filter) {
                    "using" -> compareByDescending<MemberView> { it.playing > 0 }.then(recent)
                    "soon" -> compareBy<MemberView> { it.a.until }.then(recent)
                    else -> recent
                },
            )
            val rows = JsonArray().also { arr -> sorted.take(200).forEach { arr.add(memberRow(it)) } }
            ok(ex, "members" to rows, "total" to found.size, "sessions" to found.sumOf { it.playing })
        }

        a == "members" && b != null && c == "ledger" && d == null && method == "GET" -> {
            memberOrNotFound(b)
            ok(ex, "entries" to JsonArray().also { arr -> license.ledger.of(b, 200).forEach { arr.add(ledgerRow(it)) } })
        }

        a == "members" && b != null && c == "extend" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            touch(op, m)
            val o = body(ex)
            val ref = refOf(o)
            val days = intIn(o, "days", 1..3650, "일수") ?: bad("일수가 없습니다")
            val sessions = intIn(o, "sessions", 1..10, "동시 잠수 수") ?: m.sessions.takeIf { it > 0 } ?: config.maxSessionsPerMember
            val note = noteOf(o)
            reply(ex, license.credit(m.id, days, false, sessions, "admin_extend", ref, by, null, note), m.id, "[운영] $who: ${m.name} ${days}일 연장")
        }

        a == "members" && b != null && c == "set" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            touch(op, m)
            val o = body(ex)
            val ref = refOf(o)
            val forever = o.get("forever").let { it is JsonPrimitive && it.isBoolean && it.asBoolean }
            val until = when {
                forever -> MemberRec.FOREVER
                !o.has("until") -> bad("until 이 없습니다 (이용권을 없애려면 until 을 null 로 보내 주세요)")
                o.get("until") is JsonNull -> null
                else -> o.long("until")?.takeIf { it > 0 && it < MemberRec.FOREVER } ?: bad("until 은 시각(밀리초)이어야 합니다")
            }
            val sessions = intIn(o, "sessions", 0..10, "동시 잠수 수") ?: bad("동시 잠수 수(sessions)가 없습니다")
            val note = noteOf(o)
            reply(ex, license.setLicense(m.id, until, sessions, by, ref, note), m.id, "[운영] $who: ${m.name} 기간 지정 (${if (forever) "무기한" else if (until == null) "없음" else "지정"})")
        }

        a == "members" && b != null && c == "suspend" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            touch(op, m)
            val o = body(ex)
            val ref = refOf(o)
            val reason = (o.str("reason") ?: "").replace(Regex("\\p{Cntrl}"), " ").trim()
            if (reason.length > 200) bad("사유는 200자까지입니다")
            reply(ex, license.setSuspended(m.id, true, reason, by, ref), m.id, "[운영] $who: ${m.name} 정지") {
                sessions.stopAll(m.id, "이용이 정지돼 클라우드 잠수를 멈췄습니다")
                sessions.roleChanged(m.id) // 관리자는 정지된 동안 일을 멈춘다
            }
        }

        a == "members" && b != null && c == "unsuspend" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            touch(op, m)
            reply(ex, license.setSuspended(m.id, false, null, by, refOf(body(ex))), m.id, "[운영] $who: ${m.name} 정지 풀기") { sessions.roleChanged(m.id) }
        }

        // 로그인할 수 없는 회원이 메일로 탈퇴를 요청했을 때 (3.11.2, 주인만): 본인이 탈퇴한 것과 똑같이 지운다. 되돌릴 수 없어 닉네임을 함께 받는다
        a == "members" && b != null && c == "leave" && d == null && method == "POST" -> {
            op.ownerOnly()
            val m = memberOrNotFound(b)
            if (roles.marked(m) != Role.NONE) throw ApiError(409, "staff_target", "주인과 관리자는 탈퇴시킬 수 없습니다. 관리자는 먼저 관리자 목록에서 빼 주세요")
            if (body(ex).str("name") != m.name) throw ApiError(400, "bad_name", "닉네임이 맞지 않습니다")
            members.leave(m)
            Log.i("[운영] $who: ${m.name} 대신 탈퇴시킴")
            ok(ex)
        }

        a == "deposits" && b == null && method == "GET" -> {
            val status = when (val s = queryOf(ex)["status"] ?: "pending") {
                "all" -> null
                "pending", "confirmed", "rejected", "cancelled" -> s
                else -> bad("status 는 pending 이나 all 이어야 합니다")
            }
            val rows = JsonArray().also { arr -> deposits.list(status, 200).forEach { arr.add(depositRow(it)) } }
            ok(ex, "deposits" to rows)
        }

        a == "deposits" && b != null && c == "confirm" && d == null && method == "POST" -> {
            val dep0 = deposits.find(b) ?: throw ApiError(404, "not_found", "입금 요청을 찾을 수 없습니다")
            touch(op, store.member(dep0.member))
            when (val r = deposits.confirm(b, by)) {
                is Confirm.Done -> {
                    val dep = r.deposit
                    Log.i("[입금] ${dep.id} 확인 — ${store.member(dep.member)?.name ?: dep.member} ${dep.days}일 ($who)")
                    licenseChanged(dep.member)
                    depositChanged(dep)
                    // 실제로 끝나는 때 (묻는 창을 띄워 둔 사이에 기간이 또 바뀌었을 수 있다). 무기한이면 없음
                    ok(ex, "deposit" to depositRow(dep), "until" to store.member(dep.member)?.licenseUntil?.takeIf { it != MemberRec.FOREVER })
                }
                Confirm.NotPending -> throw ApiError(409, "not_pending", "이미 처리한 입금입니다")
                Confirm.Conflict -> throw ApiError(409, "deposit_conflict", "이 입금 번호는 기록 파일에 다른 입금으로 이미 있습니다. 운영자 로그를 확인해 주세요")
                Confirm.MemberGone -> throw ApiError(409, "member_gone", "탈퇴한 회원의 입금입니다. 거절로 처리하고 환불해 주세요")
            }
        }

        a == "deposits" && b != null && c == "reject" && d == null && method == "POST" -> {
            val dep0 = deposits.find(b) ?: throw ApiError(404, "not_found", "입금 요청을 찾을 수 없습니다")
            touch(op, store.member(dep0.member))
            val reason = (body(ex).str("reason") ?: "").replace(Regex("\\p{Cntrl}"), " ").trim()
            if (reason.isEmpty() || reason.length > 100) bad("거절 사유를 1~100자로 적어 주세요")
            when (val r = deposits.reject(b, by, reason)) {
                is Decline.Done -> {
                    val dep = r.deposit
                    Log.i("[입금] ${dep.id} 거절 — ${store.member(dep0.member)?.name ?: dep0.member} ($who)")
                    depositChanged(dep)
                    ok(ex, "deposit" to depositRow(dep))
                }
                // 확인하다 기록 파일에 쓴 뒤 오류가 났던 입금: 기간은 이미 늘었다 (확인됨으로 맞춤)
                is Decline.AlreadyCredited -> {
                    licenseChanged(r.deposit.member)
                    depositChanged(r.deposit)
                    throw ApiError(409, "already_credited", "이 입금은 기간이 이미 반영돼 있어 거절할 수 없습니다. 확인된 것으로 맞췄습니다")
                }
                Decline.Conflict -> throw ApiError(409, "deposit_conflict", "이 입금 번호는 기록 파일에 다른 입금으로 이미 있습니다. 운영자 로그를 확인해 주세요")
                Decline.NotPending -> throw ApiError(409, "not_pending", "이미 처리한 입금입니다")
            }
        }

        a == "site" && b == null && method == "GET" -> {
            val o = gson.toJsonTree(site.get()).asJsonObject
            o.addProperty("ok", true)
            send(ex, 200, o)
        }

        a == "site" && b == null && method == "PUT" -> {
            op.ownerOnly() // 계좌번호가 있다 — 남이 바꾸면 입금이 다른 계좌로 간다
            val s = parseSite(body(ex))
            Site.validate(s)?.let { bad(it) }
            site.save(s)
            Log.i("[운영] $who: 판매 설정 저장")
            ok(ex)
        }

        // 관리자 (3.9.0, 주인만): 주인은 admins= 설정이라 여기서 넣거나 빼지 못한다. 이용권 장부(ledger)에는 적지 않는다 — 기간을 맞추는 파일이다
        a == "staff" && b == null && method == "GET" -> {
            op.ownerOnly()
            val marked = store.allMembers().filter { roles.marked(it) != Role.NONE }
            val sorted = marked.sortedWith(compareBy({ roles.marked(it) != Role.OWNER }, { it.staffSince ?: it.createdAt }))
            ok(ex, "staff" to JsonArray().also { arr -> sorted.forEach { arr.add(staffRow(it)) } })
        }

        a == "staff" && b == null && method == "POST" -> {
            op.ownerOnly()
            val m = memberOrNotFound(body(ex).str("member").orEmpty())
            when (roles.grant(m.id, by, System.currentTimeMillis())) {
                Grant.DONE -> Unit
                Grant.NO_MEMBER -> throw ApiError(404, "not_found", "회원을 찾을 수 없습니다")
                Grant.ALREADY -> throw ApiError(409, "already_staff", "이미 주인이거나 관리자입니다")
                Grant.SUSPENDED -> throw ApiError(409, "suspended", "정지된 회원은 관리자로 추가할 수 없습니다")
                Grant.NO_ACCOUNT -> throw ApiError(409, "no_account", "연결된 마인크래프트 계정이 없는 회원입니다")
            }
            Log.i("[운영] $who: 관리자 추가 — ${m.name}")
            store.clearOps(m.id) // 예전에 관리자였을 때 허용한 게임이 저절로 되살아나지 않게
            sessions.roleChanged(m.id)
            ok(ex)
        }

        a == "staff" && b != null && c == null && method == "DELETE" -> {
            op.ownerOnly()
            val m = roles.remove(b) ?: throw ApiError(404, "not_found", "관리자가 아닙니다")
            Log.i("[운영] $who: 관리자 뺌 — ${m.name}")
            sessions.roleChanged(m.id)
            ok(ex)
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}
