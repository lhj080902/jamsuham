package kr.jamsuham.cloud

/** 운영 화면에서 할 수 있는 일의 크기 */
enum class Role { NONE, STAFF, OWNER }

/** 관리자 추가의 결과. [ALREADY] = 이미 주인이거나 관리자 */
enum class Grant { DONE, NO_MEMBER, ALREADY, SUSPENDED, NO_ACCOUNT }

/**
 * 누가 운영 화면을 쓰는지 정하는 유일한 곳 (3.9.0).
 * 주인 = 설정 파일의 admins= 에 적힌 계정이 하나라도 연결된 회원. 관리자 = 주인이 화면에서 추가한 회원([MemberRec.staffSince]).
 */
class Roles(private val config: Config, private val store: DataStore) {
    /** 지금 할 수 있는 일: 관리자는 정지된 동안, 연결된 계정이 하나도 없는 동안은 없음 (주인은 정지돼도 운영 화면을 쓴다) */
    fun of(m: MemberRec): Role {
        val uuids = store.accountsOf(m.id).map { it.uuid }
        return when {
            config.isAdmin(uuids) -> Role.OWNER
            m.staffSince != null && !m.suspended && uuids.isNotEmpty() -> Role.STAFF
            else -> Role.NONE
        }
    }

    /** 표시와 보호에 쓰는 권한: 지금 일을 못 하는 관리자도 관리자다 — 다른 관리자가 그 이용권에 손대지 못하게 */
    fun marked(m: MemberRec): Role = of(m).takeIf { it != Role.NONE } ?: if (m.staffSince != null) Role.STAFF else Role.NONE

    /** [id] 회원을 관리자로 추가한다. [by] = "admin:<uuid>" */
    fun grant(id: String, by: String, now: Long): Grant {
        var out = Grant.NO_MEMBER
        store.updateMember(id) { m ->
            out = when {
                marked(m) != Role.NONE -> Grant.ALREADY
                m.suspended -> Grant.SUSPENDED
                store.accountsOf(id).isEmpty() -> Grant.NO_ACCOUNT
                else -> Grant.DONE
            }
            if (out == Grant.DONE) m.copy(staffSince = now, staffBy = by) else m
        }
        return out
    }

    /** 관리자에서 뺀다. 관리자로 추가한 회원이 아니면 null */
    fun remove(id: String): MemberRec? {
        var was = false
        val m = store.updateMember(id) { was = it.staffSince != null; if (was) it.copy(staffSince = null, staffBy = null) else it }
        return m?.takeIf { was }
    }
}

/** 기록에 적힌 처리한 사람([by])의 이름: admin:<uuid> = 그 계정의 닉네임(지워졌으면 uuid 앞 8자), member:<id> = 회원 이름, system = null */
fun nameOfBy(store: DataStore, by: String?): String? = when {
    by == null -> null
    by.startsWith("admin:") -> by.removePrefix("admin:").let { store.account(it)?.name ?: it.take(8) }
    by.startsWith("member:") -> store.member(by.removePrefix("member:"))?.name
    else -> null
}
