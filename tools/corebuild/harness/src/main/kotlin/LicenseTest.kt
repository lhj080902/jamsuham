import com.google.gson.Gson
import com.google.gson.JsonParser
import kr.jamsuham.cloud.AccountRec
import kr.jamsuham.cloud.BlockRec
import kr.jamsuham.cloud.Config
import kr.jamsuham.cloud.Credit
import kr.jamsuham.cloud.DataStore
import kr.jamsuham.cloud.Keys
import kr.jamsuham.cloud.Ledger
import kr.jamsuham.cloud.LedgerEntry
import kr.jamsuham.cloud.License
import kr.jamsuham.cloud.LicenseKeys
import kr.jamsuham.cloud.MemberRec
import kr.jamsuham.cloud.Premium
import kr.jamsuham.cloud.Redeem
import kr.jamsuham.cloud.StartResult
import kr.jamsuham.cloud.Subscriber
import kr.jamsuham.cloud.isActive
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.cloud.CloudEntry
import java.io.File
import java.util.concurrent.CountDownLatch

// 라이센스(이용권) 시험 — 기록 파일·키·이용 기간·기간 끝 처리. 서버 없이 (잠수가 걸린 항목은 가짜 실행기로). 실행: harness license

private const val D = 86_400_000L

/** 임시 폴더의 저장소·기록 파일·키·이용권 판단 (잠수 관리부 없이). 같은 폴더로 다시 만들면 서버를 다시 켠 것과 같다 */
private class Shop(val dir: File) {
    val config = Config(File(dir, "cloud.properties"))
    val store = DataStore(config.dataDir)
    val ledger = Ledger(File(config.dataDir, "ledger.jsonl"))
    val keys = Keys(File(config.dataDir, "keys.json"))
    val license = License(config, store, Premium(config), ledger, keys)

    /** 회원 하나 + 그 회원의 정품 계정 하나 */
    fun member(id: String, name: String): MemberRec {
        val m = MemberRec(id = id, createdAt = 1L, lastLoginAt = 1L, name = name)
        store.saveMember(m)
        store.saveAccount(AccountRec(uuid = "uuid-$id", name = name, createdAt = 1L, lastLoginAt = 1L, auth = "v1:x", dev = false, memberId = id))
        return m
    }

    /** 키 하나를 만든다 (요금제 없이 일수·동시 수만) */
    fun key(days: Int?, sessions: Int, forever: Boolean = false): String =
        keys.create(1, null, days, forever, sessions, null, "admin:test", 1L).single().key
}

/** 새 폴더에 설정 파일(+ premium.txt)을 쓰고 연다 */
private fun shop(root: File, name: String, conf: String = "premiumMode=allowlist\n", premiumTxt: String? = null): Shop {
    val dir = File(root, name).also { it.deleteRecursively(); it.mkdirs() }
    File(dir, "cloud.properties").writeText(conf)
    if (premiumTxt != null) File(dir, "data").also { it.mkdirs() }.resolve("premium.txt").writeText(premiumTxt)
    return Shop(dir)
}

/** 기록 파일 시험용 한 줄 */
private fun entry(seq: Long, ref: String) = LedgerEntry(
    seq = seq, at = 1L, member = "m", kind = "admin_extend", ref = ref, by = "system", days = 1,
    untilBefore = null, untilAfter = D, sessionsBefore = 0, sessionsAfter = 1, suspendedBefore = false, suspendedAfter = false,
)

private fun brokenCopies(dir: File): List<File> = dir.listFiles { f -> f.name.startsWith("ledger.jsonl.broken-") }?.toList() ?: emptyList()

fun licenseTest(): Boolean {
    // 시간 값은 SessionManager 가 처음 쓰이기 전에 정해야 한다 (끊긴 잠수가 자리를 기다리다 멈춰 두기까지 3초)
    System.setProperty("jamsu.devLogin", "true")
    System.setProperty("jamsu.replaceDelayMs", "300")
    System.setProperty("jamsu.queueRetryMs", "500")
    System.setProperty("jamsu.queueMaxMs", "3000")
    val c = Checks("license")
    val root = File(TMP, "license").also { it.deleteRecursively(); it.mkdirs() }
    val now0 = 1_800_000_000_000L // 고정 시각

    // ---------------- 키 ----------------
    val made = shop(root, "keys").keys.create(1000, null, 30, false, 2, "시험", "admin:test", now0).map { it.key }
    c.check("키 모양·겹치지 않음 (1000개)", made.size == 1000 && made.all { it.matches(Regex("^JAMSU(-[0-9A-HJKMNP-TV-Z]{4}){3}$")) } && made.toSet().size == 1000)
    val norm = LicenseKeys::normalize
    c.check(
        "키 정리",
        norm(" jamsu-abcd-efgh-jkmn ") == "JAMSU-ABCD-EFGH-JKMN" && norm("ABCDEFGHJKMN") == "JAMSU-ABCD-EFGH-JKMN" &&
            norm("JAMSU-ABCD-EFGH-JKMO") == "JAMSU-ABCD-EFGH-JKM0" && norm("JAMSU-ABCD-EFGH-JKMU") == null && norm("ABCDEFGHJKM") == null &&
            norm("jamsu abcd efgh jkmi") == "JAMSU-ABCD-EFGH-JKM1" && norm("JAMSU-ABCD-EFGH-JKML") == "JAMSU-ABCD-EFGH-JKM1",
    )

    // ---------------- 키 넣기·기간 ----------------
    val s = shop(root, "basic")
    val m = s.member("m1", "Alpha")
    val before = s.license.allowance(m, now0)
    val k1 = s.key(30, 2)
    val r1 = s.license.redeem(m.id, k1, now0)
    val a = s.license.allowance(s.store.member(m.id)!!, now0)
    c.check("키 넣기 → 30일·동시 2", !before.active && before.source == "none" && r1 is Redeem.Ok && a.active && a.until == now0 + 30 * D && a.sessions == 2 && a.source == "license")
    s.license.redeem(m.id, s.key(30, 2), now0 + 5 * D)
    val until2 = s.store.member(m.id)!!.licenseUntil
    c.check("이어 붙이기", until2 == now0 + 60 * D)
    val later = now0 + 100 * D
    s.license.redeem(m.id, s.key(30, 2), later)
    val until3 = s.store.member(m.id)!!.licenseUntil
    c.check("끝난 뒤 넣으면 지금부터", until3 == later + 30 * D)

    val m2 = s.member("m2", "Beta")
    s.license.redeem(m2.id, s.key(null, 1, forever = true), now0)
    val f = s.license.allowance(s.store.member(m2.id)!!, now0)
    s.license.redeem(m2.id, s.key(30, 3), now0 + D)
    val afterTimed = s.store.member(m2.id)!!
    c.check(
        "무기한 → 무기한, 뒤의 30일 키는 기간 그대로·동시 수만",
        f.active && f.forever && f.until == null && f.sessions == 1 && afterTimed.licenseUntil == MemberRec.FOREVER && afterTimed.sessions == 3,
    )

    // 같은 회원이 자기가 쓴 키를 다시 넣으면 성공으로 답한다 (기록 뒤 오류가 나서 다시 누른 경우 — 기간은 그대로), 다른 회원은 used
    val untilBeforeAgain = s.store.member(m.id)!!.licenseUntil
    val again1 = s.license.redeem(m.id, k1, now0)
    val again2 = s.license.redeem(m2.id, k1, now0)
    c.check(
        "쓴 키 다시 → 같은 회원은 성공(기간 그대로), 다른 회원은 used, 기록 줄 하나",
        again1 is Redeem.Ok && s.store.member(m.id)!!.licenseUntil == untilBeforeAgain && again2 is Redeem.Used && s.ledger.entries().count { it.ref == "key:$k1" } == 1,
    )
    val kr = s.key(30, 2)
    val revoked = s.keys.revoke(kr, now0)
    val r = s.license.redeem(m.id, kr, now0)
    c.check(
        "취소한 키 → revoked, 쓴 키 취소 → false",
        revoked && r is Redeem.Revoked && !s.ledger.has("key:$kr") && !s.keys.revoke(k1, now0) && s.keys.find(k1)!!.revokedAt == null,
    )
    c.check("없는 키 → invalid", s.license.redeem(m.id, "JAMSU-0000-0000-0000", now0) is Redeem.Invalid && s.license.redeem(m.id, "아무 글자", now0) is Redeem.Invalid)

    val ledgerFile = File(s.config.dataDir, "ledger.jsonl")
    val text = ledgerFile.readText()
    val lines = text.split("\n").dropLast(1)
    val e = s.ledger.entries().first()
    c.check(
        "기록 파일: 한 줄씩, 전·후 값",
        text.endsWith("\n") && lines.size == 5 && lines.all { JsonParser.parseString(it).isJsonObject } && Ledger(ledgerFile).entries() == s.ledger.entries() &&
            e.ref == "key:$k1" && e.kind == "key" && e.member == m.id && e.by == "member:${m.id}" &&
            e.untilBefore == null && e.untilAfter == now0 + 30 * D && e.sessionsBefore == 0 && e.sessionsAfter == 2,
    )

    val m3 = s.member("m3", "Gamma")
    val c1 = s.license.credit(m3.id, 7, false, 1, "admin_extend", "admin:ext-0001", "admin:uuid-op")
    val until1 = s.store.member(m3.id)!!.licenseUntil
    val c2 = s.license.credit(m3.id, 7, false, 1, "admin_extend", "admin:ext-0001", "admin:uuid-op")
    c.check(
        "같은 근거 두 번 → Duplicate, 기간 그대로",
        c1 is Credit.Done && until1 != null && c2 is Credit.Duplicate && s.store.member(m3.id)!!.licenseUntil == until1 && s.ledger.entries().count { it.ref == "admin:ext-0001" } == 1,
    )
    c.check("없는 회원 → NoMember, 기록 없음", s.license.credit("nobody", 7, false, 1, "admin_extend", "admin:ext-0002", "admin:uuid-op") is Credit.NoMember && !s.ledger.has("admin:ext-0002"))

    // ---------------- 기록 파일에 쓴 직후 꺼짐 (Review Focus 3) ----------------
    val cs = shop(root, "crash")
    val cm = cs.member("c1", "Crash")
    val ck = cs.key(30, 2)
    cs.license.crashAfterLedgerForTest = true
    val threw = try {
        cs.license.redeem(cm.id, ck, now0)
        false
    } catch (_: Exception) {
        true
    }
    c.check(
        "기록 뒤 꺼짐: 회원 파일·키는 그대로",
        threw && cs.ledger.has("key:$ck") && cs.store.member(cm.id)!!.licenseUntil == null && cs.keys.find(ck)!!.usedBy == null &&
            DataStore(cs.config.dataDir).member(cm.id)!!.licenseUntil == null && Keys(File(cs.config.dataDir, "keys.json")).find(ck)!!.usedBy == null,
    )
    // 꺼지지 않고 이어서 돈 경우: 같은 키를 다른 회원이 넣어도 기록 파일이 막고, 키는 기록에 적힌 회원이 쓴 것으로 표시한다
    val cb = cs.member("c2", "CrashB")
    val cc = cs.member("c3", "CrashC")
    val ck2 = cs.key(30, 2)
    try {
        cs.license.redeem(cb.id, ck2, now0)
    } catch (_: Exception) {
    }
    cs.license.crashAfterLedgerForTest = false
    val dup = cs.license.redeem(cc.id, ck2, now0)
    c.check(
        "기록에 있고 키 파일에 없는 키 → 다른 회원도 used, 키는 기록의 회원 것으로",
        dup is Redeem.Used && cs.keys.find(ck2)!!.usedBy == cb.id && cs.store.member(cc.id)!!.licenseUntil == null && cs.ledger.entries().count { it.ref == "key:$ck2" } == 1,
    )
    // 기록을 쓴 그 회원이 다시 넣으면 (오류가 나서 다시 누름) 성공으로 답한다 — 기록은 한 줄 그대로
    val retryOwn = cs.license.redeem(cb.id, ck2, now0)
    c.check(
        "기록 뒤 오류 (꺼지지 않음): 기록의 회원이 다시 넣으면 성공, 기록 한 줄",
        retryOwn is Redeem.Ok && cs.keys.find(ck2)!!.usedBy == cb.id && cs.ledger.entries().count { it.ref == "key:$ck2" } == 1,
    )
    // 정지 중인 회원의 연장이 기록 뒤 꺼짐: 다시 켜면 기간은 기록대로, 정지 사유는 정지할 때의 것 그대로
    val cd = cs.member("c4", "CrashD")
    cs.license.setSuspended(cd.id, true, "도배", "admin:uuid-op", "admin:sus-cd01")
    cs.license.crashAfterLedgerForTest = true
    try {
        cs.license.credit(cd.id, 7, false, 1, "admin_extend", "admin:ext-cd01", "admin:uuid-op", note = "보상")
    } catch (_: Exception) {
    }
    cs.license.crashAfterLedgerForTest = false

    val cs2 = Shop(cs.dir) // 다시 켬
    cs2.license.recover()
    val mm = cs2.store.member(cm.id)!!
    val ce = cs2.ledger.entries().single { it.ref == "key:$ck" }
    c.check(
        "기록 뒤 꺼짐: 다시 켜면 기록대로, 키는 쓴 것으로",
        mm.licenseUntil == ce.untilAfter && ce.untilAfter == now0 + 30 * D && mm.sessions == 2 && mm.ledgerSeq == ce.seq && cs2.keys.find(ck)!!.usedBy == cm.id &&
            DataStore(cs.config.dataDir).member(cm.id)!!.licenseUntil == now0 + 30 * D && Keys(File(cs.config.dataDir, "keys.json")).find(ck)!!.usedBy == cm.id,
    )
    c.check(
        "기록 뒤 꺼짐: 다시 켠 뒤 같은 회원이 다시 넣으면 성공으로 답하고 두 번 안 들어감",
        cs2.license.redeem(cm.id, ck, now0) is Redeem.Ok && cs2.ledger.entries().count { it.ref == "key:$ck" } == 1 && cs2.store.member(cm.id)!!.licenseUntil == now0 + 30 * D,
    )
    // 키 파일 저장이 실패한 뒤 (기간은 늘었고 키는 메모리에서만 쓴 것으로 적힘): 같은 회원이 다시 넣으면 성공, 기간은 한 번만
    val kss = shop(root, "keysave")
    val ksm = kss.member("k1", "KeySave")
    val ksk = kss.key(30, 2)
    val ksTmp = File(kss.config.dataDir, "keys.json.tmp").also { it.mkdirs() }
    val ksThrew = try {
        kss.license.redeem(ksm.id, ksk, now0)
        false
    } catch (_: Exception) {
        true
    }
    ksTmp.delete()
    val ksAgain = kss.license.redeem(ksm.id, ksk, now0)
    c.check(
        "키 파일 저장 실패 뒤 같은 회원이 다시 넣음 → 성공, 기간 30일 한 번, 기록 한 줄",
        ksThrew && ksAgain is Redeem.Ok && kss.store.member(ksm.id)!!.licenseUntil == now0 + 30 * D && kss.ledger.entries().count { it.ref == "key:$ksk" } == 1,
    )
    // 키 파일을 읽는 것 자체가 안 되면 (권한·디스크 — 여기서는 파일 자리에 폴더) 빈 목록으로 켜지 않고 멈춘다: 켜지면 다음 저장이 팔린 키가 빠진 파일로 덮어쓴다
    val kdir = File(root, "keysdir").also { it.deleteRecursively(); it.mkdirs() }
    File(kdir, "keys.json").mkdirs()
    val readStops = try {
        Keys(File(kdir, "keys.json"))
        false
    } catch (_: Exception) {
        true
    }
    c.check("키 파일을 읽을 수 없으면 (파일 자리에 폴더) 멈춤, 옆 복사본도 만들지 않음", readStops && kdir.listFiles { f -> f.name.startsWith("keys.json.broken-") }.isNullOrEmpty())
    // 내용이 망가진 것이면 예전처럼 옆에 복사해 두고 빈 목록으로 켠다
    val kbad = File(root, "keysbad").also { it.deleteRecursively(); it.mkdirs() }
    File(kbad, "keys.json").writeText("[{ 깨진 파일")
    val badKeys = Keys(File(kbad, "keys.json"))
    c.check("키 파일 내용이 망가졌으면 옆에 복사해 두고 빈 목록으로 (예전 그대로)", badKeys.list().isEmpty() && kbad.listFiles { f -> f.name.startsWith("keys.json.broken-") }?.size == 1)
    val md = cs2.store.member(cd.id)!!
    val de = cs2.ledger.entries().single { it.ref == "admin:ext-cd01" }
    c.check("기록 뒤 꺼짐: 정지 중인 회원 — 기간은 기록대로, 정지 사유는 그대로", md.licenseUntil == de.untilAfter && md.suspended && md.suspendReason == "도배" && md.ledgerSeq == de.seq)

    // ---------------- 기록 파일 열기: 끝이 잘림 / 가운데 깨짐 ----------------
    val tdir = File(root, "tail").also { it.mkdirs() }
    val tfile = File(tdir, "ledger.jsonl")
    Ledger(tfile).let { lg -> for (i in 1..3) lg.append { seq -> entry(seq, "t$i") } }
    tfile.appendText("""{"seq":4,"at":1,"member":"m","kind":"adm""") // 쓰다가 꺼짐 (줄바꿈 없음)
    val brokenText = tfile.readText()
    val ledger3 = Ledger(tfile)
    val size3 = ledger3.entries().size
    val brokenCopy = brokenCopies(tdir).singleOrNull()
    val appended = ledger3.append { seq -> entry(seq, "t-after") }
    c.check(
        "끝이 잘린 기록 파일 → 정리하고 이어 씀",
        size3 == 3 && brokenCopy != null && brokenCopy.exists() && brokenCopy.readText() == brokenText && appended.seq == 4L &&
            Ledger(tfile).entries().map { it.seq } == listOf(1L, 2L, 3L, 4L) && brokenCopies(tdir).size == 1,
    )
    val mdir = File(root, "middle").also { it.mkdirs() }
    val mfile = File(mdir, "ledger.jsonl")
    val gson = Gson()
    mfile.writeText(gson.toJson(entry(1, "a")) + "\n" + gson.toJson(entry(2, "b")) + "\n" + "{깨진 줄\n" + gson.toJson(entry(3, "c")) + "\n")
    val mtext = mfile.readText()
    val lm = Ledger(mfile)
    val mseq = lm.entries().map { it.seq }
    val untouched = mfile.readText() == mtext && brokenCopies(mdir).isEmpty()
    c.check("가운데 깨진 줄은 건너뜀 (파일은 그대로), 번호는 이어서", mseq == listOf(1L, 2L, 3L) && untouched && lm.append { seq -> entry(seq, "d") }.seq == 4L)

    // ---------------- 두 회원이 같은 키를 동시에 (Review Focus 4) ----------------
    val rs = shop(root, "race")
    val racers = listOf(rs.member("ra", "RaceA"), rs.member("rb", "RaceB"))

    class Round(val oks: Int, val useds: Int, val lines: Int, val consistent: Boolean)
    val rounds = (1..50).map {
        val k = rs.key(30, 1)
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val out = arrayOfNulls<Redeem>(2)
        val threads = racers.mapIndexed { i, who ->
            Thread {
                ready.countDown()
                go.await()
                out[i] = rs.license.redeem(who.id, k)
            }
        }
        threads.forEach { it.start() }
        ready.await()
        go.countDown()
        threads.forEach { it.join(10_000) }
        val winner = out.indexOfFirst { it is Redeem.Ok }
        val keyLines = rs.ledger.entries().filter { it.ref == "key:$k" }
        Round(
            out.count { it is Redeem.Ok }, out.count { it is Redeem.Used }, keyLines.size,
            winner >= 0 && keyLines.singleOrNull()?.member == racers[winner].id && rs.keys.find(k)?.usedBy == racers[winner].id,
        )
    }
    val fileLines = File(rs.config.dataDir, "ledger.jsonl").readLines().count { it.isNotBlank() }
    c.check("동시에 같은 키 (50번): 한 명만, 기록 줄 하나", rounds.all { it.oks == 1 && it.useds == 1 && it.lines == 1 && it.consistent } && fileLines == 50)

    // ---------------- 무료 명단·open·정지·운영자 기간 지정 ----------------
    val fs = shop(root, "free", "premiumMode=allowlist\nmaxSessionsPerMember=4\n", premiumTxt = "FreeOne\n")
    val fm = fs.member("f1", "FreeOne")
    val af = fs.license.allowance(fm, now0)
    c.check("무료 명단 → free, 동시 수는 설정값", af.active && af.source == "free" && af.sessions == 4 && af.forever && af.until == null)
    fs.license.redeem(fm.id, fs.key(30, 1), now0)
    val both = fs.license.allowance(fs.store.member(fm.id)!!, now0)
    c.check("이용권 + 무료 명단 → 기간은 이용권, 동시 수는 큰 쪽", both.active && both.source == "license" && both.until == now0 + 30 * D && both.sessions == 4)
    val os = shop(root, "open", "premiumMode=open\n")
    val ao = os.license.allowance(os.member("o1", "OpenOne"), now0)
    c.check("open → open", ao.source == "open" && ao.active && ao.sessions == 2)

    val sc = s.license.setSuspended(m.id, true, "규칙 위반", "admin:uuid-op", "admin:sus-0001")
    val sus = s.license.allowance(s.store.member(m.id)!!, now0)
    c.check(
        "정지 → 이용권이 있어도 못 씀",
        sc is Credit.Done && sc.entry.kind == "suspend" && sc.entry.suspendedAfter && !sus.active && sus.source == "suspended" && sus.reason == "규칙 위반" && sus.sessions == 0,
    )
    val un = s.license.setSuspended(m.id, false, null, "admin:uuid-op", "admin:sus-0002")
    val back = s.store.member(m.id)!!
    c.check("정지 풀기 → 다시 씀, 사유 지움", un is Credit.Done && un.entry.kind == "unsuspend" && !back.suspended && back.suspendReason == null && s.license.allowance(back, now0).active)
    val se = (s.license.setLicense(m3.id, now0 + D, 1, "admin:uuid-op", "admin:set-0001", "환불") as? Credit.Done)?.entry
    c.check(
        "운영자 기간 지정 → admin_set 기록",
        se != null && se.kind == "admin_set" && se.untilBefore == until1 && se.untilAfter == now0 + D && se.note == "환불" && s.store.member(m3.id)!!.licenseUntil == now0 + D,
    )

    // ---------------- 기간 끝: 잠수 중·자리 대기·멈춰 둠 (Review Focus 5) ----------------
    Rig("license", "premiumMode=allowlist\nlapseDeleteDays=7\n").let { rig ->
        val lic = rig.license
        val w1 = FakeRunner("w1", capacity = 1)
        val w2 = FakeRunner("w2", capacity = 1)
        val w3 = FakeRunner("w3", capacity = 1)
        for (w in listOf(w1, w2, w3)) rig.scheduler.add(w)

        /** 시험 계정을 정품 계정처럼 (7일 정리가 로그인 정보를 지우는 대상). 그 uuid */
        fun genuine(who: MemberRec): String = rig.store.accountsOf(who.id).single().let { rig.store.saveAccount(it.copy(auth = "v1:x", dev = false)); it.uuid }
        fun <T> locked(who: MemberRec, f: () -> T): T = synchronized(rig.sessions.hub(who.id)) { f() }
        fun newKey(days: Int, sessions: Int, at: Long): String = lic.keys.create(1, null, days, false, sessions, null, "admin:test", at).single().key
        val now = System.currentTimeMillis()

        // A: 1일 이용권. h1 은 w1 에서 잠수 중, h2 는 w2 에서 시작했다가 w2 가 끊겨 자리 대기
        val ma = rig.user("Lapse_A")
        val uuidA = genuine(ma)
        rig.sessions.putEntry(ma.id, CloudEntry(id = "h2", name = "시험 2", address = "mc2.example.org"), null)
        val k = newKey(1, 2, now)
        lic.redeem(ma.id, k)
        // P: 1일 이용권. h1 은 w3 에서 시작했다가 w3 가 끊긴 뒤 자리가 없어 멈춰 둠
        val mp = rig.user("Lapse_P")
        genuine(mp)
        lic.redeem(mp.id, newKey(1, 1, now))
        // 가입만 한 회원 (이용권 없음), 정지된 회원
        val nb = MemberRec(id = "newbie01", createdAt = now, lastLoginAt = now, name = "Newbie").also { rig.store.saveMember(it) }
        rig.store.saveAccount(AccountRec(uuid = "uuid-newbie01", name = "Newbie", createdAt = now, lastLoginAt = now, auth = "v1:x", dev = false, memberId = nb.id))
        val ms = MemberRec(id = "suspend01", createdAt = now, lastLoginAt = now, name = "Paused").also { rig.store.saveMember(it) }
        rig.store.saveAccount(AccountRec(uuid = "uuid-suspend01", name = "Paused", createdAt = now, lastLoginAt = now, auth = "v1:x", dev = false, memberId = ms.id))
        lic.setSuspended(ms.id, true, "시험 정지", "admin:test", "admin:sus-rig1")

        rig.sessions.start(rig.store.member(ma.id)!!, "h1", false)
        rig.sessions.start(rig.store.member(ma.id)!!, "h2", false)
        rig.sessions.start(rig.store.member(mp.id)!!, "h1", false)
        val h1Run = w1.runs.single()
        h1Run.online()
        w2.runs.single().online()
        w3.runs.single().online()
        rig.lose("w3", graceful = false)
        val parked = waitFor(10_000) { locked(mp) { rig.box(mp).parked } }
        rig.lose("w2", graceful = false)
        val box1 = rig.box(ma)
        val box2 = rig.sessions.hub(ma.id).boxes["h2"]!!
        val boxP = rig.box(mp)
        val ready = parked && locked(ma) { box1.status.state == SessionState.ONLINE && box2.queued } &&
            rig.store.servers(ma.id).running == setOf("h1", "h2") && rig.store.servers(mp.id).running == setOf("h1")
        val t = now + 2 * D // 1일 이용권이 끝난 뒤
        rig.sessions.sweepLicenses(t)
        println("        → 준비=$ready, h1 ${box1.status.state.name} / h2 ${box2.status.state.name} queued=${box2.queued} / P ${boxP.status.state.name} parked=${boxP.parked}")
        c.check(
            "기간 끝 — 잠수·대기·멈춤: 모두 멈춤, 잠수 중 표시 없음",
            ready && h1Run.stops == 1 &&
                locked(ma) { !box1.status.state.isActive() && !box2.status.state.isActive() && !box2.queued && !box2.parked } &&
                locked(mp) { !boxP.queued && !boxP.parked } &&
                rig.store.servers(ma.id).running.isEmpty() && rig.store.servers(mp.id).running.isEmpty() && DataStore(rig.config.dataDir).runningAtBoot().isEmpty(),
        )

        // 개인정보처리방침 2판 (3.3.0): 7일 정리는 서버마다의 채팅 기록도 지우고, 차단 목록은 남긴다
        rig.sessions.chatLogs.append(ma.id, "h1", t, LogLine.Kind.CHAT, "<Steve> 기록")
        rig.sessions.chatLogs.flush()
        val maLog = File(rig.config.dataDir, "chatlogs/${ma.id}/h1")
        val maSf = rig.store.servers(ma.id)
        synchronized(maSf) { maSf.blocks.add(BlockRec("Griefer", null, t)) }
        rig.store.saveServers(ma.id)
        // 웨이포인트 (3.4.0): 서버와 함께 지운다
        val wpPut = rig.sessions.putWaypoint(ma.id, "h1", null, "집", "", 1, 64, 2, 0xFF0000)
        rig.sessions.sweepLicenses(t + 6 * D)
        val log6 = maLog.isDirectory
        val wp6 = wpPut == null && rig.store.servers(ma.id).waypoints["h1"]?.size == 1
        val acc = rig.store.account(uuidA)
        val newbie6 = rig.store.account("uuid-newbie01")?.auth
        c.check("기간 끝: 6일 뒤에는 그대로", acc?.auth != null && rig.store.servers(ma.id).entries.size == 2 && rig.store.member(ma.id)?.lapsedAt == t)

        rig.sessions.sweepLicenses(t + 7 * D + 1)
        val acc7 = rig.store.account(uuidA)
        c.check(
            "기간 끝: 7일 뒤 로그인 정보·서버 목록만 지움",
            acc7 != null && acc7.auth == null && rig.store.servers(ma.id).entries.isEmpty() && DataStore(rig.config.dataDir).servers(ma.id).entries.isEmpty() &&
                rig.store.member(ma.id) != null && lic.ledger.of(ma.id, 10).isNotEmpty() && lic.keys.find(k) != null,
        )
        c.check(
            "기간 끝: 7일 뒤 채팅 기록도 지우고 차단 목록은 남김 (방침 2판)",
            log6 && !maLog.exists() && DataStore(rig.config.dataDir).servers(ma.id).blocks.map { it.name } == listOf("Griefer"),
        )
        c.check("기간 끝: 7일 뒤 웨이포인트도 지움",
            wp6 && rig.store.servers(ma.id).waypoints.isEmpty() && DataStore(rig.config.dataDir).servers(ma.id).waypoints.isEmpty())

        val t2 = t + 8 * D
        val off = !lic.allowance(rig.store.member(ma.id)!!, t2).active
        val again = lic.redeem(ma.id, newKey(30, 2, t2), t2)
        val m2a = rig.store.member(ma.id)!!
        rig.sessions.sweepLicenses(t2 + 1)
        c.check(
            "다시 키를 넣으면 쓸 수 있음, 다음 정리에서 lapsedAt 지움",
            off && again is Redeem.Ok && lic.allowance(m2a, t2 + 1).active && rig.store.member(ma.id)!!.lapsedAt == null,
        )
        c.check("가입만 한 회원도 7일 뒤 로그인 정보 지움", newbie6 != null && rig.store.account("uuid-newbie01")?.auth == null && rig.store.member(nb.id) != null)
        rig.sessions.sweepLicenses(t + 30 * D)
        val suspended30 = rig.store.account("uuid-suspend01")
        c.check("정지 중에는 7일 삭제 시계가 안 돎", suspended30?.auth != null && rig.store.member(ms.id)!!.lapsedAt == null)
        rig.close()
    }

    // ---------------- 이미 돌던 삭제 시계 + 정지: 정지 중에는 시계를 지우고, 풀면 새로 7일 ----------------
    Rig("license-pause", "premiumMode=allowlist\nlapseDeleteDays=7\n").let { rig ->
        val lic = rig.license
        val mx = rig.user("Pause_A")
        val uuid = rig.store.accountsOf(mx.id).single().let { rig.store.saveAccount(it.copy(auth = "v1:x", dev = false)); it.uuid }
        val now = System.currentTimeMillis()
        lic.redeem(mx.id, lic.keys.create(1, null, 1, false, 1, null, "admin:test", now).single().key)
        val t1 = now + 2 * D // 1일 이용권이 끝난 뒤 → 삭제 시계 시작
        rig.sessions.sweepLicenses(t1)
        val started = rig.store.member(mx.id)?.lapsedAt == t1
        lic.setSuspended(mx.id, true, "시험 정지", "admin:test", "admin:sus-pause1")
        val t2 = t1 + 30 * D
        rig.sessions.sweepLicenses(t2)
        c.check(
            "이미 돌던 7일 시계도 정지하면 지움 (30일 뒤에도 로그인 정보 그대로)",
            started && rig.store.account(uuid)?.auth != null && rig.store.member(mx.id)?.lapsedAt == null,
        )
        lic.setSuspended(mx.id, false, null, "admin:test", "admin:sus-pause2")
        val t3 = t2 + 1
        rig.sessions.sweepLicenses(t3)
        val fresh = rig.store.account(uuid)?.auth != null && rig.store.member(mx.id)?.lapsedAt == t3
        rig.sessions.sweepLicenses(t3 + 7 * D)
        val kept7 = rig.store.account(uuid)?.auth != null && rig.store.servers(mx.id).entries.isNotEmpty()
        rig.sessions.sweepLicenses(t3 + 7 * D + 1)
        c.check(
            "정지를 풀면 새로 7일: 바로 안 지우고, 7일이 더 지나야 지움",
            fresh && kept7 && rig.store.account(uuid)?.auth == null && rig.store.servers(mx.id).entries.isEmpty(),
        )
        rig.close()
    }

    // ---------------- 시작 규칙: 이용권 없음·동시 잠수 수·정지 ----------------
    Rig("license-cap", "premiumMode=allowlist\n").let { rig ->
        rig.scheduler.add(FakeRunner("w1"))
        val mc = rig.user("Cap_A")
        rig.sessions.putEntry(mc.id, CloudEntry(id = "h2", name = "시험 2", address = "mc2.example.org"), null)
        val none = rig.sessions.start(mc, "h1", false)
        rig.license.redeem(mc.id, rig.license.keys.create(1, null, 30, false, 1, null, "admin:test", System.currentTimeMillis()).single().key)
        val m1 = rig.store.member(mc.id)!!
        val first = rig.sessions.start(m1, "h1", false)
        val second = rig.sessions.start(m1, "h2", false)
        println("        → 이용권 없음: ${none.javaClass.simpleName}, 둘째: ${(second as? StartResult.Limit)?.message ?: second.javaClass.simpleName}")
        c.check(
            "이용권 없으면 시작 거절, 동시 잠수는 이용권의 수까지 (1개 → 둘째 거절)",
            none is StartResult.NotLicensed && none.reason == null && first is StartResult.Ok && second is StartResult.Limit && second.message.contains("1개"),
        )
        val sub = Subscriber("test-device")
        rig.sessions.attach(m1, sub, null)
        val hello = generateSequence { sub.queue.poll() }.firstOrNull { it.type == "hello" }?.let { JsonParser.parseString(it.data).asJsonObject }
        val acct = hello?.getAsJsonObject("account")
        c.check(
            "hello: limits.sessions·계정의 premium 은 이용권대로",
            hello?.getAsJsonObject("limits")?.get("sessions")?.asInt == 1 && acct != null && acct.get("premium")?.asBoolean == true && acct.get("premiumUntil")?.asLong == m1.licenseUntil,
        )
        rig.license.setSuspended(mc.id, true, "규칙 위반", "admin:test", "admin:sus-cap1")
        val susStart = rig.sessions.start(rig.store.member(mc.id)!!, "h2", false)
        c.check("정지면 시작 거절에 사유", susStart is StartResult.NotLicensed && susStart.reason == "규칙 위반")
        rig.close()
    }

    // ---------------- 이용 기간이 시간으로 끝나면 열려 있는 화면에 license 소식 한 번 ----------------
    Rig("license-notify", "premiumMode=allowlist\n").let { rig ->
        val lic = rig.license
        val now = System.currentTimeMillis()
        val ma = rig.user("Notify_A")
        lic.redeem(ma.id, lic.keys.create(1, null, 1, false, 1, null, "admin:test", now).single().key, now)
        val mb = rig.user("Notify_B") // 이용권이 없던 회원
        rig.sessions.sweepLicenses(now) // 정리가 A 를 "쓸 수 있음"으로 본다
        val subA = Subscriber("notify-a")
        val subB = Subscriber("notify-b")
        rig.sessions.attach(rig.store.member(ma.id)!!, subA, null)
        rig.sessions.attach(rig.store.member(mb.id)!!, subB, null)
        fun licenseEvents(sub: Subscriber) =
            generateSequence { sub.queue.poll() }.filter { it.type == "license" }.map { JsonParser.parseString(it.data).asJsonObject }.toList()
        licenseEvents(subA)
        licenseEvents(subB)
        val t = now + 2 * D // 1일 이용권이 끝난 뒤
        rig.sessions.sweepLicenses(t)
        val first = licenseEvents(subA)
        rig.sessions.sweepLicenses(t + 1)
        rig.user("Notify_A") // 다시 로그인 (lapsedAt 이 지워진다)
        rig.sessions.sweepLicenses(t + 2)
        val later = licenseEvents(subA)
        val newbie = licenseEvents(subB)
        println("        → A: 끝날 때 ${first.size}번 ${first.firstOrNull() ?: ""}, 그 뒤 ${later.size}번 / 이용권 없던 B: ${newbie.size}번")
        c.check(
            "이용 기간이 시간으로 끝나면 열려 있는 화면에 license 소식 한 번 (active=false), 다음 정리·다시 로그인 뒤에는 다시 안 보냄, 이용권 없던 회원에게는 안 보냄",
            first.size == 1 && first[0].get("active")?.asBoolean == false && first[0].get("source")?.asString == "none" && later.isEmpty() && newbie.isEmpty(),
        )
        rig.close()
    }
    return c.done()
}
