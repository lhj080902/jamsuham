package kr.jamsuham.cloud

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

/**
 * v2 → v3 데이터 옮기기: 계정마다 회원 하나를 만들고, 서버 목록을 회원 파일로, 웹 기기를 회원으로 옮긴다.
 * 다시 돌려도(중간에 꺼진 뒤 포함) 같은 결과가 나오도록 아래 순서를 지킨다.
 * premium.txt 의 기간은 옮기지 않는다 (v3 에서도 무료 이용권 명단으로 그대로 통한다).
 */
object Migration {
    data class Report(val members: Int, val serverFiles: Int, val tokensDropped: Int, val backupDir: File?)

    /** 옮기기가 만드는 회원 번호: randomId() 와 같은 모양(12바이트 base64url), 계정 uuid 에서 정해진다 */
    fun memberIdFor(accountUuid: String): String {
        val h = java.security.MessageDigest.getInstance("SHA-256").digest("jamsu-member:$accountUuid".toByteArray(Charsets.UTF_8))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(h.copyOf(12))
    }

    fun run(store: DataStore, dataDir: File): Report {
        val accounts = store.allAccounts().sortedBy { it.createdAt }
        val needMember = accounts.filter { it.memberId == null }
        val oldServers = accounts.filter { store.hasServersFile(it.uuid) }
        val tokensTodo = store.allTokens().any { it.memberId == null }
        if (needMember.isEmpty() && oldServers.isEmpty() && !tokensTodo) return Report(0, 0, 0, null)

        // 2. 백업 (이미 있으면 처음 돌렸을 때 만든 것을 그대로 둔다)
        var backup: File? = null
        // 만들다 만 것(.tmp)은 백업이 아니다: 지우고 다시 만든 뒤, 다 만들어서 이름을 바꾼다
        dataDir.listFiles { f -> f.isDirectory && f.name.startsWith("backup-v2-") && f.name.endsWith(".tmp") }?.forEach { it.deleteRecursively() }
        if (dataDir.listFiles { f -> f.isDirectory && f.name.startsWith("backup-v2-") }.isNullOrEmpty()) {
            val name = "backup-v2-" + SimpleDateFormat("yyyyMMdd-HHmmss").format(Date())
            val tmp = File(dataDir, "$name.tmp")
            for (n in listOf("accounts", "servers", "tokens.json")) {
                val src = File(dataDir, n)
                if (src.exists()) src.copyRecursively(File(tmp, n), overwrite = true)
            }
            tmp.mkdirs()
            backup = File(dataDir, name)
            check(tmp.renameTo(backup)) { "백업 폴더 이름을 바꾸지 못했습니다" }
        }

        // 3. 계정마다 회원 (번호는 계정에서 정함 → 회원 파일만 쓰고 꺼진 뒤 다시 돌려도 같은 회원을 덮어씀)
        for (a in needMember) {
            val m = MemberRec(id = memberIdFor(a.uuid), createdAt = a.createdAt, lastLoginAt = a.lastLoginAt, name = a.name, lapsedAt = a.lapsedAt)
            store.saveMember(m)
            store.saveAccount(a.copy(memberId = m.id))
        }

        // 4. 서버 목록을 회원 파일로 (회원 파일에 없는 항목만)
        var serverFiles = 0
        for (a0 in accounts) {
            if (!store.hasServersFile(a0.uuid)) continue
            val memberId = store.account(a0.uuid)?.memberId ?: continue
            val old = store.servers(a0.uuid)
            val dst = store.servers(memberId)
            synchronized(dst) {
                for ((id, e) in old.entries) {
                    if (dst.entries.containsKey(id)) continue
                    dst.entries[id] = e
                    dst.accounts[id] = a0.uuid
                    if (id in old.running) dst.running.add(id)
                }
            }
            store.saveServers(memberId)
            store.dropServers(a0.uuid)
            serverFiles++
        }

        // 5. 기기: 앱은 지우고, 웹은 회원으로, 계정이 없으면 지움
        val dropped = if (tokensTodo) {
            store.rewriteTokens { t ->
                if (t.memberId != null) t
                else if (t.kind == "app") null
                else store.account(t.uuid)?.memberId?.let { t.copy(memberId = it) }
            }
        } else 0

        Log.i("v3 데이터 옮기기: 회원 ${needMember.size}명, 서버 목록 ${serverFiles}개, 지운 기기 ${dropped}개 (백업: ${backup ?: "이미 있음"})")
        return Report(needMember.size, serverFiles, dropped, backup)
    }
}
