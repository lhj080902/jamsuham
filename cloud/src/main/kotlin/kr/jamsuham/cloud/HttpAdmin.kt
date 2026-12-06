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

// 운영자 경로 (/api/admin/…). 약관에 동의한 회원 가운데 admins= 에 계정이 있는 사람만, 아니면 403 forbidden.
// 기간을 바꾸는 요청(연장·지정·정지·풀기)은 화면이 만든 요청 번호(ref)를 붙인다: 같은 ref 를 다시 보내면 한 번만 반영되고 duplicate 로 답한다.

private val gson = Gson()
private val REF = Regex("[A-Za-z0-9_-]{8,64}")

private fun bad(message: String): Nothing = throw ApiError(400, "bad_request", message)

/** 운영자만: 약관 동의까지 확인한 뒤 계정 가운데 admins= 에 있는 것. (요청한 사람, 기록에 적을 "admin:<uuid>") */
private fun HttpApi.admin(ex: HttpExchange): Pair<Who, String> {
    val w = whoAgreed(ex)
    if (!isAdmin(w.member)) throw ApiError(403, "forbidden", "운영자만 쓸 수 있습니다")
    val uuids = store.accountsOf(w.member.id).map { it.uuid }.filter { config.isAdmin(listOf(it)) }
    val uuid = w.account?.uuid?.takeIf { it in uuids } ?: uuids.first()
    return w to "admin:$uuid"
}

/** 요청 번호: 모양이 맞아야 하고 기록의 근거는 admin:<번호> */
private fun refOf(o: JsonObject): String {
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

private fun HttpApi.memberRow(m: MemberRec): JsonObject {
    val accounts = JsonArray().also { arr -> store.accountsOf(m.id).forEach { arr.add(jsonOf("uuid" to it.uuid, "name" to it.name)) } }
    val forever = m.licenseUntil == MemberRec.FOREVER
    return jsonOf(
        "id" to m.id, "name" to m.name, "accounts" to accounts, "createdAt" to m.createdAt, "lastLoginAt" to m.lastLoginAt,
        "until" to (m.licenseUntil?.takeIf { !forever }?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE), "forever" to forever,
        "sessions" to m.sessions, "suspended" to m.suspended, "suspendReason" to (m.suspendReason?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE),
        "lapsedAt" to (m.lapsedAt?.let { JsonPrimitive(it) } ?: JsonNull.INSTANCE), "active" to license.allowance(m).active,
    )
}

/** 기록 한 줄. 웹에서는 무기한(Long.MAX_VALUE 는 자바스크립트가 못 다룸)을 until=null + forever 로 */
private fun ledgerRow(e: LedgerEntry): JsonObject {
    val o = gson.toJsonTree(e).asJsonObject
    for ((key, flag) in listOf("untilBefore" to "foreverBefore", "untilAfter" to "foreverAfter")) {
        val v = o.get(key)
        val forever = v != null && !v.isJsonNull && v.asLong == MemberRec.FOREVER
        if (forever) o.add(key, JsonNull.INSTANCE)
        o.addProperty(flag, forever)
    }
    return o
}

private fun HttpApi.keyRow(k: KeyRec): JsonObject = jsonOf(
    "key" to k.key, "plan" to k.plan, "days" to k.days, "forever" to k.forever, "sessions" to k.sessions, "createdAt" to k.createdAt,
    "createdBy" to k.createdBy, "memo" to k.memo, "usedBy" to k.usedBy, "usedAt" to k.usedAt,
    "usedByName" to k.usedBy?.let { store.member(it)?.name }, "revokedAt" to k.revokedAt,
)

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
    val (w, by) = admin(ex)
    val who = w.member.name
    val a = seg.getOrNull(0)
    val b = seg.getOrNull(1)
    val c = seg.getOrNull(2)
    val d = seg.getOrNull(3)
    when {
        a == "summary" && b == null && method == "GET" -> {
            val all = store.allMembers()
            ok(
                ex, "members" to all.size, "activeMembers" to all.count { license.allowance(it).active },
                "pendingDeposits" to deposits.list("pending", Int.MAX_VALUE).size,
            )
        }

        a == "keys" && b == null && method == "GET" -> {
            val rows = JsonArray().also { arr -> license.keys.list().asReversed().take(500).forEach { arr.add(keyRow(it)) } }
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
            ok(ex, "keys" to JsonArray().also { arr -> made.forEach { arr.add(keyRow(it)) } })
        }

        a == "keys" && b != null && c == "revoke" && d == null && method == "POST" -> {
            val key = LicenseKeys.normalize(b)?.takeIf { license.keys.find(it) != null } ?: throw ApiError(404, "not_found", "키를 찾을 수 없습니다")
            // 키를 넣는 일과 같은 잠금 안에서 (없는 키는 위에서 걸렀으므로 false 는 이미 쓴 키)
            if (!license.revoke(key, System.currentTimeMillis())) throw ApiError(409, "key_used", "이미 사용한 키는 취소할 수 없습니다")
            Log.i("[운영] $who: 키 취소")
            ok(ex)
        }

        a == "members" && b == null && method == "GET" -> {
            val q = queryOf(ex)["q"]?.trim()?.lowercase().orEmpty()
            val qUuid = Config.canonUuid(q)
            val rows = JsonArray()
            store.allMembers().sortedByDescending { it.lastLoginAt }.asSequence().filter { m ->
                q.isEmpty() || m.id.lowercase().contains(q) || m.name.lowercase().contains(q) ||
                    store.accountsOf(m.id).any { it.name.lowercase().contains(q) || (qUuid.isNotEmpty() && Config.canonUuid(it.uuid).contains(qUuid)) }
            }.take(200).forEach { rows.add(memberRow(it)) }
            ok(ex, "members" to rows)
        }

        a == "members" && b != null && c == "ledger" && d == null && method == "GET" -> {
            memberOrNotFound(b)
            ok(ex, "entries" to JsonArray().also { arr -> license.ledger.of(b, 200).forEach { arr.add(ledgerRow(it)) } })
        }

        a == "members" && b != null && c == "extend" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            val o = body(ex)
            val ref = refOf(o)
            val days = intIn(o, "days", 1..3650, "일수") ?: bad("일수가 없습니다")
            val sessions = intIn(o, "sessions", 1..10, "동시 잠수 수") ?: m.sessions.takeIf { it > 0 } ?: config.maxSessionsPerMember
            val note = noteOf(o)
            reply(ex, license.credit(m.id, days, false, sessions, "admin_extend", ref, by, null, note), m.id, "[운영] $who: ${m.name} ${days}일 연장")
        }

        a == "members" && b != null && c == "set" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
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
            val o = body(ex)
            val ref = refOf(o)
            val reason = (o.str("reason") ?: "").replace(Regex("\\p{Cntrl}"), " ").trim()
            if (reason.length > 200) bad("사유는 200자까지입니다")
            reply(ex, license.setSuspended(m.id, true, reason, by, ref), m.id, "[운영] $who: ${m.name} 정지") {
                sessions.stopAll(m.id, "이용이 정지돼 클라우드 잠수를 멈췄습니다")
            }
        }

        a == "members" && b != null && c == "unsuspend" && d == null && method == "POST" -> {
            val m = memberOrNotFound(b)
            reply(ex, license.setSuspended(m.id, false, null, by, refOf(body(ex))), m.id, "[운영] $who: ${m.name} 정지 풀기")
        }

        a == "deposits" && b == null && method == "GET" -> {
            val status = when (val s = queryOf(ex)["status"] ?: "pending") {
                "all" -> null
                "pending", "confirmed", "rejected", "cancelled" -> s
                else -> bad("status 는 pending 이나 all 이어야 합니다")
            }
            val rows = JsonArray().also { arr -> deposits.list(status, 200).forEach { arr.add(depositJson(it, true, store.member(it.member)?.name)) } }
            ok(ex, "deposits" to rows)
        }

        a == "deposits" && b != null && c == "confirm" && d == null && method == "POST" -> {
            deposits.find(b) ?: throw ApiError(404, "not_found", "입금 요청을 찾을 수 없습니다")
            when (val r = deposits.confirm(b, by)) {
                is Confirm.Done -> {
                    val dep = r.deposit
                    Log.i("[입금] ${dep.id} 확인 — ${store.member(dep.member)?.name ?: dep.member} ${dep.days}일 ($who)")
                    licenseChanged(dep.member)
                    ok(ex, "deposit" to depositJson(dep, true, store.member(dep.member)?.name))
                }
                Confirm.NotPending -> throw ApiError(409, "not_pending", "이미 처리한 입금입니다")
                Confirm.Conflict -> throw ApiError(409, "deposit_conflict", "이 입금 번호는 기록 파일에 다른 입금으로 이미 있습니다. 운영자 로그를 확인해 주세요")
                Confirm.MemberGone -> throw ApiError(409, "member_gone", "탈퇴한 회원의 입금입니다. 거절로 처리하고 환불해 주세요")
            }
        }

        a == "deposits" && b != null && c == "reject" && d == null && method == "POST" -> {
            val dep0 = deposits.find(b) ?: throw ApiError(404, "not_found", "입금 요청을 찾을 수 없습니다")
            val reason = (body(ex).str("reason") ?: "").replace(Regex("\\p{Cntrl}"), " ").trim()
            if (reason.isEmpty() || reason.length > 100) bad("거절 사유를 1~100자로 적어 주세요")
            when (val r = deposits.reject(b, by, reason)) {
                is Decline.Done -> {
                    val dep = r.deposit
                    Log.i("[입금] ${dep.id} 거절 — ${store.member(dep0.member)?.name ?: dep0.member} ($who)")
                    ok(ex, "deposit" to depositJson(dep, true, store.member(dep.member)?.name))
                }
                // 확인하다 기록 파일에 쓴 뒤 오류가 났던 입금: 기간은 이미 늘었다 (확인됨으로 맞춤)
                is Decline.AlreadyCredited -> {
                    licenseChanged(r.deposit.member)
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
            val s = parseSite(body(ex))
            Site.validate(s)?.let { bad(it) }
            site.save(s)
            Log.i("[운영] $who: 판매 설정 저장")
            ok(ex)
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}
