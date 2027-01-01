package kr.jamsuham.cloud

/** 계정 연결의 결과. [Linked.movedFrom] = 다른 회원에게서 옮겨 왔으면 그 회원 id */
sealed class LinkResult {
    class Linked(val account: AccountRec, val movedFrom: String?) : LinkResult()
    object TooMany : LinkResult()
}

/** 계정 연결 해제의 결과 */
sealed class UnlinkResult {
    object Done : UnlinkResult()
    object NotFound : UnlinkResult()
    object LastAccount : UnlinkResult()
}

/** 이용 약관·개인정보처리방침의 버전. 글을 고치면 올린다 → 모든 회원이 다시 동의해야 한다 */
const val TERMS_VERSION = 2 // 2 = 3.3.0 개인정보처리방침 2판 (채팅 기록·차단·신고)

/** 동의할 때 받는 나이 ([Members.agree]) */
internal val AGES = setOf("over14", "adult", "minor_consent", "under14")

/** 약관 동의의 결과. [Deleted] = 만 14세 미만이라 회원과 받은 정보를 지웠다 (또는 그 사이 이미 지워졌다) */
sealed class Agree {
    object Saved : Agree()
    object Outdated : Agree()
    object Deleted : Agree()
}

/**
 * 회원: 로그인한 사람 하나. 로그인한 마인크래프트 계정이 붙어 있는 회원으로 들어가고, 없으면 새 회원을 만든다.
 * 서버 목록·기기는 회원 것이고, 계정 파일(로그인 정보)은 계정마다 따로 있다.
 */
class Members(
    private val config: Config,
    private val store: DataStore,
    private val auth: MsAuth,
    private val sessions: SessionManager,
    private val feedback: Feedback? = null,
) {
    /**
     * 로그인: [profile] 계정이 붙어 있는 회원 (없으면 새 회원). [sealed] = 암호화한 로그인 정보 (시험 계정은 쓰지 않음).
     * 이용 기간이 없어도 로그인은 된다 (잠수 시작에서 막는다).
     * 이용 기간이 끝난 뒤의 7일 시계(lapsedAt)는 지운다 → 다음 정리 때 새로 잰다 (방금 저장한 로그인 정보를 바로 지우지 않게).
     */
    fun signin(profile: MsAuth.Profile, sealed: String?, dev: Boolean): MemberRec {
        val member = synchronized(this) {
            auth.withAccountLock(profile.uuid) {
                val now = System.currentTimeMillis()
                val acc = store.account(profile.uuid)
                val m = acc?.memberId?.let { id -> store.updateMember(id) { it.copy(lastLoginAt = now, lapsedAt = null) } }
                    ?: MemberRec(id = randomId(), createdAt = now, lastLoginAt = now, name = profile.name).also { store.saveMember(it) }
                val saved = if (dev) null else sealed
                store.saveAccount(
                    acc?.copy(name = profile.name, lastLoginAt = now, auth = saved, dev = dev, memberId = m.id)
                        ?: AccountRec(profile.uuid, profile.name, now, now, saved, dev = dev, memberId = m.id),
                )
                m
            }
        }
        Log.i("로그인: ${profile.name} (${profile.uuid})")
        return member
    }

    /**
     * 계정 연결: [profile] 계정을 [member] 에 붙인다 ([sealed] = 암호화한 로그인 정보, 시험 계정은 쓰지 않음).
     * 이미 이 회원 것이면 로그인 정보·이름만 새로 저장한다. 다른 회원 것이면 옮긴다 (마이크로소프트 로그인에 성공했다 = 그 계정의 주인):
     * 계정 파일의 회원을 바꾼 뒤 옛 회원 쪽에서 그 계정의 잠수를 끝낸다 (그 뒤의 저장이 실패해도). 옛 회원과 그 기기는 그대로 둔다.
     */
    @Throws(LoginException::class)
    fun link(member: MemberRec, profile: MsAuth.Profile, sealed: String?, dev: Boolean): LinkResult {
        val result = synchronized(this) {
            // 그 사이 탈퇴한 회원에 로그인 정보를 남기지 않는다 (탈퇴도 이 잠금 안에서 한다)
            if (store.member(member.id) == null) throw LoginException("login_required", "로그인이 풀렸습니다. 다시 로그인한 뒤 계정을 추가해 주세요")
            // 다른 회원에게서 옮겨 올 때 그 회원 (계정을 저장하기 바로 전에 적는다)
            var oldOwner: String? = null
            try {
                auth.withAccountLock(profile.uuid) {
                    val now = System.currentTimeMillis()
                    val acc = store.account(profile.uuid)
                    val saved = if (dev) null else sealed
                    val res = when {
                        acc != null && acc.memberId == member.id -> {
                            val next = acc.copy(name = profile.name, lastLoginAt = now, auth = saved, dev = dev)
                            store.saveAccount(next)
                            LinkResult.Linked(next, null)
                        }
                        store.accountsOf(member.id).size >= config.maxAccountsPerMember -> LinkResult.TooMany
                        else -> {
                            val next = acc?.copy(name = profile.name, lastLoginAt = now, auth = saved, dev = dev, memberId = member.id)
                                ?: AccountRec(profile.uuid, profile.name, now, now, saved, dev = dev, memberId = member.id)
                            oldOwner = acc?.memberId
                            store.saveAccount(next)
                            LinkResult.Linked(next, acc?.memberId)
                        }
                    }
                    // 다시 로그인한 것과 같다 (signin 과 같게): 이용 기간이 끝난 뒤의 7일 시계를 지운다.
                    // 이 잠금 안에서 해야 7일 정리가 방금 저장한 로그인 정보를 지우지 않는다 (정리도 이 잠금 안에서 다시 확인한다).
                    // 파일 저장이 실패해도 연결은 끝난 것이다: 메모리의 회원은 이미 바뀌어 있고, 정리도 메모리를 본다
                    if (res is LinkResult.Linked) {
                        try {
                            store.updateMember(member.id) { it.copy(lastLoginAt = now, lapsedAt = null) }
                        } catch (e: Exception) {
                            Log.w("계정을 연결한 회원의 파일을 저장하지 못했습니다 (${member.id.take(8)})", e)
                        }
                    }
                    res
                }
            } finally {
                // 계정 잠금을 놓은 뒤(회원 잠금 안에서): 주인이 실제로 바뀌었으면 뒤의 단계가 실패했어도 옛 회원의 그 계정 잠수를 끝낸다.
                // 옛 실행은 이제 로그인 정보를 받지 못하지만, 남겨 두면 다음에 로그인 정보가 필요할 때까지 남의 계정으로 계속 돈다.
                // (DataStore.saveAccount 는 메모리를 먼저 바꾸므로 계정 파일 저장이 실패해도 주인은 바뀌어 있다)
                val old = oldOwner
                if (old != null && store.account(profile.uuid)?.memberId != old) {
                    sessions.accountGone(old, profile.uuid, "다른 회원이 이 계정을 연결해서 이 계정의 잠수를 멈췄습니다")
                    sessions.roleChanged(old)
                }
            }
        }
        if (result is LinkResult.Linked) {
            sessions.roleChanged(member.id) // 주인의 계정을 연결했으면 이 회원이 주인이다
            Log.i("계정 연결: ${profile.name} (${profile.uuid}) → 회원 ${member.id}" + (result.movedFrom?.let { " (회원 $it 에게서 옮김)" } ?: ""))
        }
        return result
    }

    /**
     * 계정 연결 해제: 계정 파일(로그인 정보)을 지우고 그 계정의 잠수를 끝낸다. 그 계정을 쓰던 서버는 계정이 비어 "계정 연결 필요" 가 된다.
     * 이 회원의 계정이 아니면 [UnlinkResult.NotFound], 마지막 계정은 해제하지 않는다(회원 탈퇴로).
     */
    fun unlink(member: MemberRec, uuid: String): UnlinkResult {
        val acc = synchronized(this) {
            // 계정의 회원이 바뀌는 일(연결·로그인)은 모두 이 잠금 안에서 하므로, 여기서 읽은 주인은 지울 때까지 그대로다
            val mine = store.accountsOf(member.id)
            val acc = mine.firstOrNull { it.uuid == uuid } ?: return UnlinkResult.NotFound
            if (mine.size <= 1) return UnlinkResult.LastAccount
            // 로그인 정보부터 지운다 (leave 와 같은 이유): 그 사이에 서버에 이 계정을 골라 시작해도 접속하지 못한다
            auth.deleteAccount(uuid)
            sessions.accountGone(member.id, uuid, "계정 연결을 해제해서 잠수를 멈췄습니다")
            acc
        }
        sessions.roleChanged(member.id)
        Log.i("계정 연결 해제: ${acc.name} (${acc.uuid}) ← 회원 ${member.id}")
        return UnlinkResult.Done
    }

    /**
     * 약관 동의: [age] = over14(만 14세 이상이고 미성년자면 보호자 동의 — 3.11.2 부터 웹이 보내는 것) | under14(만 14세 미만) |
     * adult(만 19세 이상)·minor_consent(만 14~18세, 보호자 동의)는 나이를 고르던 예전 화면의 것.
     * 만 14세 미만은 가입하지 않고 회원과 받은 정보를 바로 지운다. 지금 약관 버전이 아니면 [Agree.Outdated].
     * 회원 파일은 [DataStore.updateMember] 로만 쓴다 (밖에서 읽어 둔 값으로 덮어쓰지 않게).
     */
    fun agree(member: MemberRec, version: Int, age: String): Agree {
        if (age == "under14") {
            leave(member)
            Log.i("만 14세 미만 선택 → 회원과 받은 정보를 지웠습니다: ${member.name}")
            return Agree.Deleted
        }
        if (version != TERMS_VERSION) return Agree.Outdated
        val now = System.currentTimeMillis()
        store.updateMember(member.id) { it.copy(termsVersion = TERMS_VERSION, termsAt = now, ageGroup = age, ageAt = now) }
            ?: return Agree.Deleted
        return Agree.Saved
    }

    /**
     * 회원 탈퇴: 계정들의 로그인 정보 → 회원·서버 목록·기기 → 잠수·실시간 연결 → 건의·문의 순서로 지운다
     * (지우는 사이에 온 시작 요청이 로그인 정보를 다시 쓰지 못하게 로그인 정보부터).
     */
    fun leave(member: MemberRec) {
        synchronized(this) {
            val accounts = store.accountsOf(member.id)
            for (acc in accounts) auth.deleteAccount(acc.uuid)
            store.deleteMember(member.id)
            sessions.dropMember(member.id)
            feedback?.dropMember(member.id)
        }
        Log.i("회원 탈퇴: ${member.name} (${member.id})")
    }
}
