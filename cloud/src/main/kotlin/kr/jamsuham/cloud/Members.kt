package kr.jamsuham.cloud

/**
 * 회원: 로그인한 사람 하나. 로그인한 마인크래프트 계정이 붙어 있는 회원으로 들어가고, 없으면 새 회원을 만든다.
 * 서버 목록·기기는 회원 것이고, 계정 파일(로그인 정보)은 계정마다 따로 있다.
 */
class Members(
    private val config: Config,
    private val store: DataStore,
    private val auth: MsAuth,
    private val sessions: SessionManager,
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
     * 회원 탈퇴: 계정들의 로그인 정보 → 회원·서버 목록·기기 → 잠수·실시간 연결 순서로 지운다
     * (지우는 사이에 온 시작 요청이 로그인 정보를 다시 쓰지 못하게 로그인 정보부터).
     */
    fun leave(member: MemberRec) {
        synchronized(this) {
            val accounts = store.accountsOf(member.id)
            for (acc in accounts) auth.deleteAccount(acc.uuid)
            store.deleteMember(member.id)
            sessions.dropMember(member.id)
            for (acc in accounts) sessions.presence.forgetAccount(acc.uuid)
        }
        Log.i("회원 탈퇴: ${member.name} (${member.id})")
    }
}
