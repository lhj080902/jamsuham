import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.jamsuham.cloud.AccountRec
import kr.jamsuham.cloud.DataStore
import kr.jamsuham.cloud.MemberRec
import kr.jamsuham.cloud.Migration
import kr.jamsuham.core.cloud.CloudEntry
import kr.jamsuham.core.cloud.Wire
import java.io.File

// 회원 저장소와 v2 → v3 옮기기 시험 — 서버 없이. 실행: harness members

private fun tree(dir: File): Map<String, String> =
    dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path.replace('\\', '/') to it.readText() }

private fun writeAccount(dir: File, uuid: String, name: String, createdAt: Long, lapsedAt: Long? = null, memberId: String? = null) {
    val o = JsonObject()
    o.addProperty("uuid", uuid)
    o.addProperty("name", name)
    o.addProperty("createdAt", createdAt)
    o.addProperty("lastLoginAt", createdAt + 5)
    o.addProperty("auth", "enc")
    o.addProperty("dev", false)
    lapsedAt?.let { o.addProperty("lapsedAt", it) }
    memberId?.let { o.addProperty("memberId", it) }
    File(dir, "accounts").mkdirs()
    File(dir, "accounts/$uuid.json").writeText(o.toString())
}

private fun writeServers(dir: File, key: String, ids: List<String>, running: List<String>, account: String? = null) {
    val o = JsonObject()
    val es = JsonArray()
    for (id in ids) {
        val e = Wire.entry(CloudEntry(id = id, name = "서버 $id", address = "$id.example.com"))
        account?.let { e.addProperty("account", it) }
        es.add(e)
    }
    val rs = JsonArray()
    running.forEach { rs.add(it) }
    o.add("entries", es)
    o.add("running", rs)
    File(dir, "servers").mkdirs()
    File(dir, "servers/$key.json").writeText(o.toString())
}

private fun writeTokens(dir: File, rows: List<Triple<String, String, String>>) {
    val arr = JsonArray()
    for ((hash, uuid, kind) in rows) {
        val o = JsonObject()
        o.addProperty("hash", hash)
        o.addProperty("uuid", uuid)
        o.addProperty("kind", kind)
        o.addProperty("label", "기기")
        o.addProperty("createdAt", 1L)
        o.addProperty("lastSeenAt", System.currentTimeMillis())
        arr.add(o)
    }
    File(dir, "tokens.json").writeText(arr.toString())
}

fun membersTest(): Boolean {
    val c = Checks("members")
    val root = File(TMP, "members-${System.nanoTime()}").also { it.deleteRecursively(); it.mkdirs() }

    // ---- 저장소 기본
    val dir1 = File(root, "basic").also { it.mkdirs() }
    val store1 = DataStore(dir1)
    val a1 = "11111111-1111-1111-1111-111111111111"
    val a2 = "22222222-2222-2222-2222-222222222222"
    val a3 = "33333333-3333-3333-3333-333333333333"
    val m = MemberRec(id = "mem1", createdAt = 10, lastLoginAt = 20, name = "Alpha", termsVersion = 1, termsAt = 30, ageGroup = "adult", ageAt = 31, licenseUntil = MemberRec.FOREVER, sessions = 2, ledgerSeq = 7)
    store1.saveMember(m)
    c.check("회원 저장·다시 읽기", DataStore(dir1).member(m.id) == m && DataStore(dir1).allMembers() == listOf(m))
    store1.saveAccount(AccountRec(a2, "Two", 200, 201, "x", memberId = m.id))
    store1.saveAccount(AccountRec(a1, "One", 100, 101, "x", memberId = m.id))
    store1.saveAccount(AccountRec(a3, "Three", 50, 51, "x", memberId = "other"))
    c.check("accountsOf: 그 회원 계정만, 만든 순서", DataStore(dir1).accountsOf(m.id).map { it.uuid } == listOf(a1, a2))

    val entry = CloudEntry(id = "h1", name = "하나", address = "a.example.com", joinCommands = listOf("/login"))
    val sf = store1.servers(m.id)
    sf.entries["h1"] = entry
    sf.accounts["h1"] = a1
    store1.saveServers(m.id)
    val saved = DataStore(dir1).servers(m.id)
    c.check("서버 파일의 서버별 계정 저장·읽기", saved.accounts["h1"] == a1)
    c.check("서버별 계정을 적어도 항목은 그대로", Wire.parseEntry(Wire.entry(saved.entries["h1"]!!)) == entry)

    // ---- v2 → v3
    val dir = File(root, "v2").also { it.mkdirs() }
    val uuidA = "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"
    val uuidB = "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"
    writeAccount(dir, uuidA, "Alpha", 1000)
    writeAccount(dir, uuidB, "Beta", 2000, lapsedAt = 123)
    File(dir, "accounts/C.json").writeText("{ 깨진")
    writeServers(dir, uuidA, listOf("h1", "h2"), listOf("h1"))
    writeTokens(dir, listOf(Triple("hashA", uuidA, "web"), Triple("hashB", uuidB, "app"), Triple("hashZ", "99999999-9999-9999-9999-999999999999", "web")))
    File(dir, "premium.txt").writeText("Alpha 2027-01-31\n")
    val premiumBefore = File(dir, "premium.txt").readText()

    val store = DataStore(dir)
    val r = Migration.run(store, dir)
    val after = DataStore(dir)
    val accA = after.account(uuidA)!!
    val accB = after.account(uuidB)!!
    val memberA = after.member(accA.memberId ?: "-")
    val memberB = after.member(accB.memberId ?: "-")
    c.check("옮기기: 계정마다 회원 하나", r.members == 2 && accA.memberId != null && accA.memberId != accB.memberId && memberA?.name == "Alpha" && memberB?.name == "Beta" && after.allMembers().size == 2)
    c.check("옮기기: lapsedAt 이 회원으로", memberB?.lapsedAt == 123L && memberA?.lapsedAt == null)
    val msf = after.servers(accA.memberId!!)
    c.check(
        "옮기기: 서버 목록이 회원 파일로",
        msf.entries.keys == setOf("h1", "h2") && msf.accounts == mapOf("h1" to uuidA, "h2" to uuidA) && msf.running == setOf("h1") && r.serverFiles == 1,
    )
    c.check("옮기기: 옛 서버 파일 없음", !File(dir, "servers/$uuidA.json").exists())
    val tokens = after.allTokens()
    c.check("옮기기: 앱 토큰·주인 없는 토큰 지움, 웹 토큰은 회원으로", tokens.size == 1 && tokens[0].hash == "hashA" && tokens[0].memberId == memberA?.id && r.tokensDropped == 1)
    val backup = r.backupDir
    c.check("옮기기: backup-v2-* 에 원래 파일", backup != null && backup.name.startsWith("backup-v2-") &&
        File(backup, "accounts/$uuidA.json").exists() && File(backup, "tokens.json").exists() && File(backup, "servers/$uuidA.json").exists() &&
        !File(backup, "accounts/$uuidA.json").readText().contains("memberId"))
    c.check("옮기기: 깨진 계정 파일이 있어도 끝까지", r.members == 2 && File(dir, "accounts/C.json").exists())

    val filesBefore = tree(dir)
    val store2 = DataStore(dir)
    c.check("다시 돌려도 그대로", Migration.run(store2, dir) == Migration.Report(0, 0, 0, null) && filesBefore == tree(dir))

    // ---- 중간에 꺼진 뒤: A 는 memberId 있음 + 회원 파일에 h1 만 + 옛 servers/A.json 에 h1·h2
    val dirP = File(root, "partial").also { it.mkdirs() }
    writeAccount(dirP, uuidA, "Alpha", 1000, memberId = "memP")
    DataStore(dirP).also {
        it.saveMember(MemberRec(id = "memP", createdAt = 1000, lastLoginAt = 1005, name = "Alpha"))
        val s = it.servers("memP")
        s.entries["h1"] = Wire.parseEntry(Wire.entry(CloudEntry(id = "h1", name = "서버 h1", address = "h1.example.com")))!!
        s.accounts["h1"] = uuidA
        s.running.add("h1")
        it.saveServers("memP")
    }
    writeServers(dirP, uuidA, listOf("h1", "h2"), listOf("h1", "h2"))
    // 앞선 실행이 남긴 다 만든 백업 (이름을 바꾼 것)
    File(dirP, "backup-v2-20260101-000000/accounts").mkdirs()
    File(dirP, "backup-v2-20260101-000000/accounts/$uuidA.json").writeText(File(dirP, "accounts/$uuidA.json").readText())
    val rp = Migration.run(DataStore(dirP), dirP)
    val pStore = DataStore(dirP)
    val psf = pStore.servers("memP")
    c.check(
        "중간에 꺼진 뒤 다시: 중복 없이 마저",
        psf.entries.keys == setOf("h1", "h2") && psf.accounts == mapOf("h1" to uuidA, "h2" to uuidA) && psf.running == setOf("h1", "h2") &&
            !File(dirP, "servers/$uuidA.json").exists() && pStore.allMembers().size == 1 && rp.members == 0 && rp.backupDir == null,
    )

    // ---- 만들다 만 백업(.tmp)은 백업이 아님
    val dirT = File(root, "tmpbackup").also { it.mkdirs() }
    writeAccount(dirT, uuidA, "Alpha", 1000)
    writeAccount(dirT, uuidB, "Beta", 2000)
    writeServers(dirT, uuidA, listOf("h1"), listOf("h1"))
    File(dirT, "backup-v2-20260101-000000.tmp/accounts").mkdirs()
    File(dirT, "backup-v2-20260101-000000.tmp/accounts/$uuidA.json").writeText("{}")
    val rt = Migration.run(DataStore(dirT), dirT)
    val tb = rt.backupDir
    c.check(
        "만들다 만 .tmp 백업은 건너뛰지 않고 다시 만듦",
        tb != null && !tb.name.endsWith(".tmp") && File(tb, "accounts/$uuidB.json").exists() && File(tb, "servers/$uuidA.json").exists() &&
            dirT.listFiles { f -> f.name.endsWith(".tmp") }.isNullOrEmpty() && File(dirT, "backup-v2-20260101-000000.tmp").exists().not(),
    )

    // ---- 회원 파일만 쓰고 꺼진 뒤: 계정에는 memberId 없음 + 정해진 번호의 회원 파일 있음
    val dirO = File(root, "orphan").also { it.mkdirs() }
    writeAccount(dirO, uuidA, "Alpha", 1000)
    val oid = Migration.memberIdFor(uuidA)
    DataStore(dirO).saveMember(MemberRec(id = oid, createdAt = 1000, lastLoginAt = 1005, name = "Alpha"))
    val ro = Migration.run(DataStore(dirO), dirO)
    val oStore = DataStore(dirO)
    c.check(
        "회원만 쓰고 꺼진 뒤 다시: 회원은 하나, 계정이 가리킴",
        oStore.allMembers().size == 1 && File(dirO, "members").listFiles { f -> f.name.endsWith(".json") }!!.size == 1 &&
            oStore.account(uuidA)?.memberId == oid && ro.members == 1,
    )

    c.check("premium.txt 는 건드리지 않음", File(dir, "premium.txt").readText() == premiumBefore)
    return c.done()
}
