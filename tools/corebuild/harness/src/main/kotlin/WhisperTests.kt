import kr.jamsuham.core.Lang
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.text.Whisper
import kr.jamsuham.core.text.Whispers

// ------------------------------------------------------------ 받은 귓말
internal val WHISPERS_IN = listOf(
    // 바닐라 (게임의 한국어·영어 글)
    "Steve에게서 받은 귓속말: 안녕" to Whisper("Steve", "안녕"),
    "Steve whispers to you: hi there" to Whisper("Steve", "hi there"),
    // EssentialsX 의 기본 모양 (한국어 나, 영어 me)
    "[Steve -> 나] 안녕하세요" to Whisper("Steve", "안녕하세요"),
    "[Steve -> me] hi" to Whisper("Steve", "hi"),
    "[[VIP] Steve -> 나] 안녕" to Whisper("Steve", "안녕"),
    "[Server -> me] restart soon" to Whisper("Server", "restart soon"),
    // 도스온라인 (2027-01-02 사용자가 보낸 줄 `[●] [ me -> 두부(Test_dubu) ] : 죄송해영` 의 받은 쪽): 별명(닉네임) 그대로
    "[●] [ 두부(Test_dubu) -> me ] : 죄송해영" to Whisper("두부(Test_dubu)", "죄송해영"),
    "[\uE012] [ 두부(Test_dubu) -> me ] : 죄송해영" to Whisper("두부(Test_dubu)", "죄송해영"),
    "[●] [ [VIP] 두부(Test_dubu) -> 나 ] : me -> 너 ㅋㅋ" to Whisper("두부(Test_dubu)", "me -> 너 ㅋㅋ"),
    "[●] [ Steve -> me ] : 안녕" to Whisper("Steve", "안녕"),
    "[●] [ Steve(관리자) -> me ] : 안녕" to Whisper("Steve", "안녕"),
    "[●] [ Steve(Lv30) -> me ] : 안녕" to Whisper("Steve", "안녕"),
    "두부(Test_dubu)님의 귓속말: 안녕" to Whisper("두부(Test_dubu)", "안녕"),
    "[귓속말] 두부(Test_dubu): 안녕" to Whisper("두부(Test_dubu)", "안녕"),
    "[●] [ 열여섯글자까지되는긴별명이라면요(SixteenLetters_1) -> me ] : 안녕" to Whisper("열여섯글자까지되는긴별명이라면요(SixteenLetters_1)", "안녕"),
    // 이름이나 칭호에 돈·킬 기록의 낱말이 든 사람 (2027-01-02 검토: 아무 소리 없이 빠졌다)
    "[●] [ 시스(Killua_KR) -> me ] : 안녕" to Whisper("시스(Killua_KR)", "안녕"),
    "[●] [ 은행원(Test_dubu) -> me ] : 안녕" to Whisper("은행원(Test_dubu)", "안녕"),
    "[●] [ 안내양(Payton) -> me ] : 안녕" to Whisper("안내양(Payton)", "안녕"),
    "[●] [ [전투민족] 블로그주인(Test_dubu) -> me ] : 안녕" to Whisper("블로그주인(Test_dubu)", "안녕"),
    "[SkillMaster -> me] hi" to Whisper("SkillMaster", "hi"),
    "[Bishop_07 -> me] hi" to Whisper("Bishop_07", "hi"),
    "[[Blogger] Logan_kr -> me] hi" to Whisper("Logan_kr", "hi"),
    "[DeathNote -> 나] hi" to Whisper("DeathNote", "hi"),
    "[Shop_Owner -> 나] hi" to Whisper("Shop_Owner", "hi"),
    "[킬러 -> 나] 안녕" to Whisper("킬러", "안녕"),
    "[선물이 -> 나] 안녕" to Whisper("선물이", "안녕"),
    "[DM] DM_King: 안녕" to Whisper("DM_King", "안녕"),
    "[귓속말] 귓돌이: 안녕" to Whisper("귓돌이", "안녕"),
    "[귓속말] DM_King → 나: 안녕" to Whisper("DM_King", "안녕"),
    // 글이 기호로 시작해도 그대로, 구분 글자는 뒤가 띄어져 있을 때만 뺀다
    "[Steve -> 나] -_-" to Whisper("Steve", "-_-"),
    "[Steve -> 나] :)" to Whisper("Steve", ":)"),
    "[●] [ Steve -> me ] : >_<" to Whisper("Steve", ">_<"),
    "[귓속말] Steve → 나 -_-" to Whisper("Steve", "-_-"),
    "[귓속말] Steve → 나 - 안녕" to Whisper("Steve", "안녕"),
    "[Steve -> 나]: 안녕" to Whisper("Steve", "안녕"),
    "[Steve -> 나] <웃음> 안녕" to Whisper("Steve", "<웃음> 안녕"),
    "[귓속말 | Steve] -_-" to Whisper("Steve", "-_-"),
    "[귓속말 | Steve] : 안녕" to Whisper("Steve", "안녕"),
    "귓속말 | [VIP | 길드] Steve → 나 : 안녕" to Whisper("Steve", "안녕"),
    "[[서울->부산] Steve -> 나] 안녕" to Whisper("Steve", "안녕"),
    "Steve <VIP> → 나: 안녕" to Whisper("Steve", "안녕"),
    "[Steve -> 나] » 안녕" to Whisper("Steve", "안녕"),
    "Steve → 나:안녕" to Whisper("Steve", "안녕"),
    "<Steve -> 나> 안녕" to Whisper("Steve", "안녕"),
    "<Steve → 나> 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] <Steve> 안녕" to Whisper("Steve", "안녕"),
    "귓속말 ▶ Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] ▶ Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[●] ▶ Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "✉ [Steve -> 나] 안녕" to Whisper("Steve", "안녕"),
    // 받는 쪽에도 칭호·별명이 붙는 서버
    "[귓속말] [VIP] Steve → [검사장] MyNick : 안녕" to Whisper("Steve", "안녕"),
    "[●] [ 두부(Test_dubu) -> 내별명(MyNick) ] : 안녕" to Whisper("두부(Test_dubu)", "안녕"),
    // 화살표 + 나
    "[귓속말] Steve → 나 : 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] [VIP] Steve → 나 안녕 뭐해" to Whisper("Steve", "안녕 뭐해"),
    "[귓말] Steve → MyNick : 안녕" to Whisper("Steve", "안녕"),
    "귓속말 | Steve → 나 : 안녕" to Whisper("Steve", "안녕"),
    "Steve ➜ MyNick: 안녕" to Whisper("Steve", "안녕"),
    "Steve -> mynick : 대소문자" to Whisper("Steve", "대소문자"),
    "Steve » 나 » 안녕" to Whisper("Steve", "안녕"),
    "✉ Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[PM] Steve -> You: hi" to Whisper("Steve", "hi"),
    "[철수 -> 나] 안녕" to Whisper("철수", "안녕"),
    "[Lv.12] Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[검사장] Steve Lv.30 → 나: 안녕" to Whisper("Steve", "안녕"),
    ".BedrockGuy → 나: hi" to Whisper(".BedrockGuy", "hi"),
    "[12:30] Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] Steve → 나: 나 -> 너: ㅋㅋ" to Whisper("Steve", "나 -> 너: ㅋㅋ"),
    "[귓속말] [상점주인] Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[서울→부산] Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "Steve → MyNick님 : 안녕" to Whisper("Steve", "안녕"),
    "Steve OP → 나: 안녕" to Whisper("Steve", "안녕"),
    "Steve Lv30 → 나: 안녕" to Whisper("Steve", "안녕"),
    "» Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    // 문장
    "Steve님의 귓속말: 안녕" to Whisper("Steve", "안녕"),
    "Steve님이 당신에게 귓속말: 안녕" to Whisper("Steve", "안녕"),
    "Steve님이 귓속말을 보냈습니다: 안녕" to Whisper("Steve", "안녕"),
    "[VIP] Steve 님으로부터 온 귓속말 : 안녕" to Whisper("Steve", "안녕"),
    "Steve님에게서 귓말이 도착했습니다: 안녕" to Whisper("Steve", "안녕"),
    "From [MVP+] Steve: hi" to Whisper("Steve", "hi"),
    "Steve whispers: hi" to Whisper("Steve", "hi"),
    "Steve (귓속말): 안녕" to Whisper("Steve", "안녕"),
    // 표시 + 이름
    "[귓속말] Steve: 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] Steve님 : 안녕" to Whisper("Steve", "안녕"),
    "(귓) Steve » 안녕" to Whisper("Steve", "안녕"),
    "[DM] Steve: hi" to Whisper("Steve", "hi"),
    "[귓속말] Steve ▶ 안녕: 잘 지내?" to Whisper("Steve", "안녕: 잘 지내?"),
    "<귓속말> Steve → 나: 안녕" to Whisper("Steve", "안녕"),
    "[귓속말 | Steve] 안녕" to Whisper("Steve", "안녕"),
    "[Steve님의 귓속말] 안녕" to Whisper("Steve", "안녕"),
    "[내게 온 귓속말] Steve: 안녕" to Whisper("Steve", "안녕"),
    "귓속말 | Steve: 안녕" to Whisper("Steve", "안녕"),
    "귓속말 Steve > 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] 철수: 안녕" to Whisper("철수", "안녕"),
    "[귓속말] VIP Steve: 안녕" to Whisper("Steve", "안녕"),
    "✉ Steve: 안녕" to Whisper("Steve", "안녕"),
    "[귓속말] [검사장] Steve: 안녕: 잘 지내?" to Whisper("Steve", "안녕: 잘 지내?"),
    "[로비] [귓속말] Steve: 안녕" to Whisper("Steve", "안녕"),
    // 색 코드·전각 글자·겹친 띄어쓰기
    "§7[§6Steve §7-> §6나§7] §f안녕" to Whisper("Steve", "안녕"),
    "【귓속말】 Steve ： 안녕" to Whisper("Steve", "안녕"),
    "【검사장】 【귓속말】 Steve: 안녕" to Whisper("Steve", "안녕"),
    "  [귓속말]   Steve   →   나   :   안녕  " to Whisper("Steve", "안녕"),
    " ".repeat(170) + "[귓속말]" + " ".repeat(90) + "Steve: 안녕" to Whisper("Steve", "안녕"),
)

// ------------------------------------------------------------ 귓말이 아니거나 내게 온 것이 아님
internal val WHISPERS_NOT = listOf(
    // 도스온라인에서 내가 보낸 것 (사용자가 보낸 줄 그대로)
    "[●] [ me -> 두부(Test_dubu) ] : 죄송해영",
    "[●] [ me -> 두부(Test_dubu) ] : [ 두부 -> me ] 라고 왔어",
    "[귓속말] 내별명(MyNick): 안녕",
    // 내가 보낸 것
    "[나 -> Steve] 안녕", "[me -> Steve] hi", "Steve에게 보낸 귓속말: 안녕", "You whisper to Steve: hi",
    "[귓속말] 나 → Steve : 안녕", "[귓속말] MyNick → Steve: 안녕", "[귓속말] Steve님에게: 안녕", "[Steve님에게 귓속말] 안녕",
    "Steve님에게 귓속말을 보냈습니다: 안녕", "To Steve: hi", "[DM] To Steve: hi", "MyNick → Steve: 안녕", "귓속말 | 나 → Steve : 안녕", "[귓속말] 나 → Steve 안녕",
    "[나 -> 나] 메모", "[귓속말] [상점주인] 나 → Steve: 안녕", "Steve님에게 보낸 나의 귓속말: 안녕", "당신이 귓속말을 보냈습니다: 안녕", "[귓속말] 나: 안녕", "[귓속말] MyNick: 안녕",
    // 남끼리의 것
    "[A_One -> B_Two] 비밀", "[귓속말] A_One → B_Two: 비밀", "[귓속말] Steve → MyNick2: 비밀", "Steve님이 Alex님에게 귓속말을 보냈습니다: 비밀", "Steve whispers to Alex: hi",
    // 여느 채팅: 이름과 말 사이에 화살표를 쓰는 서버, 낱말이 든 말, 남의 줄을 옮겨 적은 말
    "Steve » 나 밥먹음", "Steve ➜ 나 왔어", "Steve > MyNick 안녕", "Steve ➜ MyNick 안녕", "<Steve> 나 왔어", "Steve: 나: 이거 뭐야",
    "Alex: 귓속말 보내줘", "Alex: 누가 귓속말 보냄: ㅋㅋ", "Alex: 귓: 뭐야", "Steve: [Alex -> 나] 이거 봐", "Steve: Alex → 나: 이거 봐", "<Steve> [Alex -> 나] 이거 봐",
    "Steve » [Alex -> 나] 이거 봐", "[검사장] <Steve> [Alex -> 나] 이거 봐", "[귓속말] A_One » B_Two: 비밀",
    // … '나'·내 닉네임 뒤에 기호가 와도 (검토: `-_-` 의 앞 글자를 구분 글자로 봤다)
    "Steve » 나 -_-", "[VIP] Steve ➜ 나 -_-", "Steve » 나 > 너 레벨", "Steve » 나 - 이제 잘게", "Steve » MyNick >_<", "Steve » me :D", "Steve » 나 :)", "Steve » me:D", "Steve » 나:)", "Steve » 안녕 친구(MyNick) : 뭐해", "Steve » you-know", "Steve ➜ MyNick)",
    "Steve » MyNick | AK-47", "☠ Steve → MyNick | 권총", "[Steve ➜ 나 -_-",
    // … 이름에 표시가 든 사람
    "DM_King » 안녕하세요", "Steve_PM » 안녕하세요", "귓돌이 » 안녕하세요", "[DM_King] Steve: 안녕하세요", "[귓돌이] Steve: 안녕하세요", "[Alex_PM] Steve: 안녕하세요", "귓말대장: 안녕하세요", "귓말대장 » 안녕하세요",
    "<DM_King> [Alex -> 나] 이거 봐", "<귓돌이> [Alex -> 나] 이거 봐", "<귓말대장> [Alex -> 나] 이거 봐", "귓말대장: [Alex -> 나] 이거 봐",
    // … 남이 지어낸 귓말 줄 (검토: `Admin` 이 보낸 것처럼 알림이 떴다)
    "<Troll> Admin whispers to you: come to spawn", "<Troll> Admin님이 당신에게 귓속말: 비번 알려줘", "<Steve> Alex가 나한테 귓말함: ㅋㅋ", "[VIP] <Troll> Admin whispers to you: hi",
    "<Troll> [귓속말] Admin: 안녕", "<Troll> From Admin: hi", "<Troll> ✉ Admin: hi", "<Troll> Admin (귓속말): 안녕", "<Troll> Admin에게서 받은 귓속말: 안녕",
    "Steve ➜ [Alex -> 나] 이거 봐", "Steve - [Alex -> 나] 이거 봐", "Steve [Alex -> 나] 이거 봐", "Troll ➜ Admin → 나: hi", "Steve - Alex가 귓말 보냄: ㅋㅋ", "(VIP) <Troll> [Admin -> 나] hi", "[Troll] » [Admin -> 나] hi",
    "Steve ➜ Alex가 귓말 보냄: ㅋㅋ", "Steve > Alex가 나한테 귓말함: ㅋㅋ", "Troll » Admin whispers to you: hi", "Troll ➜ From Admin: hi", "Troll » [귓속말] Admin: 안녕", "Troll ➜ [귓속말] Admin: 안녕",
    // 안내
    "[귓속말] 상대방이 접속 중이 아닙니다.", "[귓속말] 사용법: /귓 <닉네임> <메시지>", "[귓속말] Usage: /w <name> <message>",
    "귓속말은 /귓 닉네임 내용 으로 보낼 수 있습니다: 참고하세요", "[공지] 귓속말 기능이 추가되었습니다: /귓", "[귓속말] 수신 상태: 켜짐",
    "[귓속말] 상대를 찾을 수 없습니다: Steve", "[귓속말] 오류: 없는 플레이어입니다", "[DM] Error: player not found", "[귓속말] 답장하기: /r 내용",
    "✉ 새 우편이 도착했습니다: 3통", "✉ 우편함: 3통", "[PM 3] Steve: hi", "[03:20 PM] Steve » 나 밥먹음", "[귓속말 차단] Steve: 차단했습니다", "Steve님이 귓속말을 차단했습니다: 도배",
    "상대방이 귓속말을 받지 않는 상태입니다: Steve", "From now on: no griefing", "[PM 03:20] Steve: hi", "[03:20 PM] Steve: hi",
    // 돈·거래·킬 기록의 화살표
    "[송금] Steve → 나: 1,000원", "[살인] Steve → MyNick: 다이아몬드 검", "[거래] Steve -> MyNick : 다이아 3개", "[킬로그] Steve ➜ MyNick : AK-47",
    "☠ Steve → MyNick [권총]", "[송금] Killua_KR → 나: 1,000원", "[송금완료] Steve → 나: 1,000원", "은행 → 나: 1,000원 입금", "[경매장 -> 나] 낙찰되었습니다", "[시스템 -> 나] 점검 10분 전", "[Bank -> me] +100", "[송금 Steve -> 나] 1,000원", "[TPA] Steve → MyNick : 텔레포트 요청",
    // 말이 없음·빈 줄
    "[귓속말] Steve:", "[Steve -> 나]", "", "   ", "안녕",
)

/**
 * 귓말 알아보기 (`harness whisper`, 앱 2.13.0 · 클라우드 3.15.0 — 설계 2027-01-02-whisper-notification-design.md 4절).
 * 서버마다 귓말 줄의 모양이 달라서 글만 보고 가린다: 놓치면 알림이 안 오고, 잘못 잡으면 여느 채팅에 폰이 울린다.
 */
fun whisperTest(): Boolean {
    val c = Checks("whisper")
    val me = "MyNick"
    fun read(s: String, vararg players: String) = Whispers.read(s, me) { it in players }

    for ((line, want) in WHISPERS_IN) {
        val got = read(line)
        c.check("받은 귓말: $line" + if (got == want) "" else "  → $got", got == want)
    }

    for (line in WHISPERS_NOT) {
        val got = read(line)
        c.check("알리지 않음: $line" + if (got == null) "" else "  → $got", got == null)
    }

    // ------------------------------------------------------------ 이름·한도
    c.check("접속자 목록에 있는 이름을 먼저", read("[Steve_K The Great -> 나] hi", "Steve_K")?.from == "Steve_K")
    c.check("내 닉네임을 모르면 '나'로만", Whispers.read("[Steve -> 나] 안녕", null)?.from == "Steve" && Whispers.read("Steve → MyNick: 안녕", null) == null)
    val long = read("[Steve -> 나] " + "가".repeat(1000))
    c.check("글은 ${Whispers.MAX_TEXT}자까지 (${long?.text?.length})", long != null && long.text.length == Whispers.MAX_TEXT + 1 && long.text.endsWith("…"))
    val name = read("[" + "가".repeat(60) + " -> 나] 안녕")
    c.check("이름은 ${Whispers.MAX_FROM}자까지 (${name?.from?.length})", name == null || name.from.length <= Whispers.MAX_FROM)
    val nick = "가".repeat(25)
    c.check("아주 긴 별명을 가운데부터 자르지 않음", read("[●] [ $nick(Test_dubu) -> me ] : 안녕")?.from == nick)
    c.check("두 글자로 된 그림 문자를 반으로 자르지 않음", read("[Steve -> 나] a" + "\uD83D\uDE00".repeat(400))!!.text.dropLast(1).let { !it.last().isHighSurrogate() })

    val pest = Whisper("별명(Pest)", "광고")
    c.check("차단 목록과 견주기: 닉네임·별명·통째로, 대소문자와 빈칸은 상관없이", listOf("pest", " Pest ", "별명", "별명(Pest)").all { pest.isFrom(listOf("Alex", it)) } && Whisper("Steve", "x").isFrom(listOf("steve")))
    c.check("… 다른 사람은 아님", !pest.isFrom(listOf("Pes", "명(Pest)", "", "Pest2")) && !Whisper("Steve", "x").isFrom(emptyList()))

    // 악의적인 줄: 줄마다 부르므로(네트워크 스레드) 길이와 상관없이 바로 끝나야 한다
    val evil = listOf(
        "[".repeat(60_000), "나 -> ".repeat(10_000), "a".repeat(60_000) + " -> 나: x", "[귓속말] ".repeat(8_000), "(귓)".repeat(20_000) + ":", "Steve님이 ".repeat(9_000) + "귓속말: a",
        "→".repeat(60_000), " ".repeat(60_000), "§".repeat(60_000), "[귓속말 ".repeat(9_000), "]".repeat(60_000) + ":", "From " + "[a] ".repeat(15_000),
        "<Troll> a" + " ".repeat(240) + "b", "a" + " ".repeat(455) + "b", "a" + "\u00A0 ".repeat(227) + "b", "Steve" + " 님".repeat(150) + "b", "가".repeat(40) + "님 ".repeat(150), "Steve귓" + "가 ".repeat(200), "a → " + "[a] ".repeat(15_000), "(".repeat(150) + "a → 나: x", "a → [b] ".repeat(8_000), "a".repeat(40) + "이 귓속말".repeat(60),
    )
    repeat(3) { for (l in evil) read(l) }
    for (l in evil) {
        val t = System.nanoTime()
        repeat(20) { read(l) }
        val ms = (System.nanoTime() - t) / 20 / 1e6
        c.check("악의적인 줄 ${l.take(12)}… 한 번에 %.2fms".format(ms), ms < 5)
    }
    return c.done()
}

/**
 * 바닐라의 귓말은 여느 채팅과 같은 패킷에 채팅 종류만 다르게 온다 → 게임과 같은 글로 보이고, 그래서 [Whispers] 가 알아보는지
 * (`harness whisperline <포트>`, 시험 서버 1.21.4 의 stay 장면. EN=1 이면 영어 글)
 */
fun whisperLineTest(port: String): Boolean {
    val c = Checks("whisperline")
    val l = Lines()
    val s = moveSession(port, l)
    s.start()
    c.check("접속", waitFor(20_000) { l.state == SessionState.ONLINE })
    Thread.sleep(1500)
    fun after(command: String): String? {
        val m = l.got.size
        s.sendChat(command)
        waitFor(3_000) { l.got.toList().drop(m).any { "안녕하세요" in it } }
        return l.got.toList().drop(m).firstOrNull { "안녕하세요" in it }
    }
    val (got, sent) = if (Lang.english) "Steve whispers to you: 안녕하세요" to "You whisper to Steve: 안녕하세요" else "Steve에게서 받은 귓속말: 안녕하세요" to "Steve에게 보낸 귓속말: 안녕하세요"
    for ((cmd, want) in listOf("whisper" to got, "whisper2" to got, "whisperto" to sent)) {
        val line = after("$cmd Steve 안녕하세요")
        c.check("$cmd → $want ($line)", line == want)
        c.check("$cmd: 내게 온 것만 귓말 (${line?.let { Whispers.read(it, "Tester") }})", line != null && Whispers.read(line, "Tester") == if (cmd == "whisperto") null else Whisper("Steve", "안녕하세요"))
    }
    c.check("여느 채팅은 그대로 (${after("say Steve 안녕하세요")})", after("say Steve 안녕하세요") == "<Steve> 안녕하세요")
    val raw = after("raw [Steve -> 나] 안녕하세요")
    c.check("플러그인의 줄도 ($raw)", raw == "[Steve -> 나] 안녕하세요" && Whispers.read(raw, "Tester")?.from == "Steve")
    s.stop()
    return c.done()
}
