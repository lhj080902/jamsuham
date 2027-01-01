import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.cloud.PushBox
import kr.jamsuham.core.cloud.PushNote

/**
 * 폰 알림(구글 푸시) (`harness push`, 앱 2.13.0 · 클라우드 3.15.0 — 설계 2027-01-02-whisper-notification-design.md 5절):
 * 내용을 잠그고 푸는 것, 그리고 진짜 클라우드 서버가 누구에게 무엇을 보내는지 (구글은 시험 안의 가짜 서버).
 */
fun pushTest(): Boolean {
    val c = Checks("push")
    sealing(c)
    return c.done()
}

private fun sealing(c: Checks) {
    val key = PushBox.newKey()
    val note = PushNote("whisper", "srv1", "도스온라인", from = "Steve", text = "안녕하세요 \uD83D\uDE00", atMs = 1_767_000_000_000)
    val sealed = PushBox.seal(note, key)
    c.check("잠갔다가 풀면 그대로", PushBox.open(sealed, key) == note)
    val death = PushNote("death", "srv1", "도스온라인", death = DeathInfo(5, "좀비", "공격당함", null, "Steve was slain"), atMs = 5)
    c.check("사망도", PushBox.open(PushBox.seal(death, key), key) == death)
    c.check("내용이 그대로 보이지 않음 · 보낼 때마다 다름", listOf("Steve", "안녕", "whisper").none { it in sealed } && PushBox.seal(note, key) != sealed)
    c.check("다른 열쇠·망가진 글·빈 글·틀린 열쇠 → null", listOf(
        PushBox.open(sealed, PushBox.newKey()), PushBox.open(sealed.dropLast(4) + "AAAA", key), PushBox.open("", key), PushBox.open("????", key), PushBox.open(sealed, "짧음"), PushBox.open(sealed, ""),
    ).all { it == null })
    c.check("열쇠의 모양: 32바이트, 만들 때마다 다름", PushBox.validKey(key) && PushBox.newKey() != key && !PushBox.validKey("AAAA") && !PushBox.validKey("") && !PushBox.validKey(key + "A"))
    // FCM 은 data 를 모두 합쳐 4,096바이트까지 받는다. 이름과 글은 마인크래프트 서버가 정한다
    val huge = PushNote("death", "x".repeat(40), "가".repeat(5000), from = "가".repeat(5000), text = "가".repeat(5000), death = DeathInfo(5, "가".repeat(5000), "가".repeat(5000), "가".repeat(5000), "가".repeat(5000)), atMs = 5)
    val big = PushBox.seal(huge, key)
    c.check("가장 긴 것도 한도 안 (${big.length})", big.length < 3900 && PushBox.open(big, key)?.server?.startsWith("가가") == true)
}
