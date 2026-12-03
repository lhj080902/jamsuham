import kr.jamsuham.core.net.SafeUrls
import kr.jamsuham.core.pack.PackLimiter
import kr.jamsuham.core.text.ChatClick
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.text.ClickRules
import kr.jamsuham.core.text.CommandPrivacy

/**
 * 보안 강화(`harness hardening`): 서버가 보낸 것을 어디까지 믿을지의 판단.
 * - 누르는 글자(run_command): "/" 로 시작하는 명령어만 바로 보낸다. 아니면 내 이름으로 채팅이 나가므로 입력창에 넣기만 한다
 * - 비밀번호가 든 명령어(/login …): 화면·채팅 기록·입력 기록에 그대로 남기지 않는다
 * - 접속자 얼굴 그림: 마인크래프트 공식 스킨 서버 주소만 받는다 (서버가 적은 아무 주소로 요청을 보내지 않게)
 * - 리소스팩 요청: 한 접속에서 서로 다른 팩은 정한 수까지만 받는다
 * 화면 쪽(ChatPanel, Store, Images)은 여기서 시험하는 함수를 부르기만 한다.
 */
fun hardeningTest(): Boolean {
    val checks = ArrayList<Pair<String, Boolean>>()

    // ------------------------------------------------------------ 누르는 글자
    fun click(json: String): ChatClick? = ChatText.fromJson(json).spans.firstNotNullOfOrNull { it.click }
    checks += "명령어는 그대로 보낸다" to (ClickRules.commandToRun("/tpaccept") == "/tpaccept")
    checks += "앞뒤 빈칸은 뗀다" to (ClickRules.commandToRun("  /tpaccept ") == "/tpaccept")
    checks += "슬래시 두 개(//wand)도 명령어" to (ClickRules.commandToRun("//wand") == "//wand")
    checks += "/ 없는 글은 보내지 않는다" to (ClickRules.commandToRun("안녕하세요 저는 봇입니다") == null)
    checks += "빈 글은 보내지 않는다" to (ClickRules.commandToRun("   ") == null)
    val old = click("""{"text":"[확인]","clickEvent":{"action":"run_command","value":"say hi"}}""")
    checks += "옛 형식의 / 없는 값은 그대로 담기고, 보내지 않는다" to (old?.action == ChatClick.Action.RUN_COMMAND && old.value == "say hi" && ClickRules.commandToRun(old.value) == null)
    val oldSlash = click("""{"text":"[확인]","clickEvent":{"action":"run_command","value":"/tpaccept"}}""")
    checks += "옛 형식의 명령어는 그대로" to (oldSlash?.value == "/tpaccept")
    val new = click("""{"text":"[확인]","click_event":{"action":"run_command","command":"say hi"}}""")
    checks += "새 형식(1.21.5+)의 / 없는 명령어는 / 를 붙여 담는다" to (new?.value == "/say hi" && ClickRules.commandToRun(new.value) == "/say hi")
    val newSlash = click("""{"text":"[확인]","click_event":{"action":"run_command","command":"/say hi"}}""")
    checks += "새 형식의 / 있는 명령어는 그대로" to (newSlash?.value == "/say hi")
    val newValue = click("""{"text":"[확인]","click_event":{"action":"run_command","value":"say hi"}}""")
    checks += "새 형식에 옛 열쇠(value)로 온 값은 / 를 붙이지 않는다" to (newValue?.value == "say hi")
    val suggest = click("""{"text":"귓말","click_event":{"action":"suggest_command","command":"msg Steve "}}""")
    checks += "입력창에 넣기(suggest)는 건드리지 않는다" to (suggest?.action == ChatClick.Action.SUGGEST_COMMAND && suggest.value == "msg Steve ")

    // ------------------------------------------------------------ 비밀번호가 든 명령어
    val secret = listOf("/login pw", "/L pw", "/authme:login pw", "/register a a", "/reg a a", "/changepassword a b", "/로그인 pw", "/비번변경 a b", "/회원가입 pw pw", "   /login pw", "/login\tpw", "/pin 1234", "/2fa 123456")
    checks += "로그인·가입·비밀번호 변경은 가린다" to secret.all { CommandPrivacy.isSensitive(it) }
    for (c in secret) if (!CommandPrivacy.isSensitive(c)) println("    가려야 하는데 안 가림: '$c'")
    val plain = listOf("/login", "/login   ", "/tpaccept", "안녕 /login pw", "/loginx pw", "/msg Steve /login pw", "login pw", "", "/", "/ login pw", "/spawn", "/l")
    checks += "인자가 없거나 다른 명령어·채팅은 가리지 않는다" to plain.none { CommandPrivacy.isSensitive(it) }
    for (c in plain) if (CommandPrivacy.isSensitive(c)) println("    가리면 안 되는데 가림: '$c'")
    checks += "가리면 명령어 이름만 남는다" to (CommandPrivacy.mask("/login abc 123") == "/login ****")
    checks += "가려도 적은 그대로의 이름(대문자·네임스페이스)" to (CommandPrivacy.mask("  /AuthMe:LOGIN abc") == "/AuthMe:LOGIN ****")
    checks += "가릴 것이 아니면 그대로" to (CommandPrivacy.mask("/tpaccept") == "/tpaccept" && CommandPrivacy.mask("안녕") == "안녕" && CommandPrivacy.mask("/login") == "/login")
    // AuthMe 의 기본 별칭(/log, /cp)과 두 낱말 명령어(/authme register 이름 비밀번호, /email setpassword 비밀번호)
    val aliases = listOf("/log pw", "/cp old1 new1", "/LOG pw", "/authme register Steve pw", "/authme password Steve pw", "/authme cp Steve pw", "/email setpassword pw", "/AuthMe:authme register Steve pw")
    checks += "AuthMe 의 별칭과 두 낱말 명령어도 가린다" to aliases.all { CommandPrivacy.isSensitive(it) }
    for (c in aliases) if (!CommandPrivacy.isSensitive(c)) println("    가려야 하는데 안 가림: '$c'")
    val admin = listOf("/authme reload", "/authme register", "/authme forcelogin Steve", "/email show", "/email setpassword", "/log", "/cp", "/authme")
    checks += "비밀번호가 따라오지 않는 관리·메일 명령어는 그대로" to admin.none { CommandPrivacy.isSensitive(it) }
    for (c in admin) if (CommandPrivacy.isSensitive(c)) println("    가리면 안 되는데 가림: '$c'")
    checks += "두 낱말 명령어는 둘째 낱말까지 남긴다" to (CommandPrivacy.mask("/authme register Steve hunter2") == "/authme register ****" && CommandPrivacy.mask("/email setpassword hunter2") == "/email setpassword ****")
    checks += "가린 글에 비밀번호가 없다" to secret.none { c -> CommandPrivacy.mask(c).let { it.contains("pw") || it.contains("1234") || it.contains(" a") } }

    // ------------------------------------------------------------ 스킨 주소
    val hash = "3b60a1f6d562f52aaebbf1434f1de147933a3affe0e764fa49ea057536623cd3"
    val good = "https://textures.minecraft.net/texture/$hash"
    checks += "공식 스킨 주소(https)는 그대로" to (SafeUrls.skin(good) == good)
    checks += "http 는 https 로 바꾼다" to (SafeUrls.skin("http://textures.minecraft.net/texture/$hash") == good)
    checks += "대문자로 적어도 같은 주소로" to (SafeUrls.skin("HTTP://TEXTURES.MINECRAFT.NET/texture/$hash") == good)
    val bad = listOf(
        "HTTP://192.168.0.1/x",
        "http://192.168.0.1/texture/$hash",
        "https://textures.minecraft.net.evil.com/texture/$hash",
        "https://evil.com/textures.minecraft.net/texture/$hash",
        "https://user@textures.minecraft.net/texture/$hash",
        "https://textures.minecraft.net@evil.com/texture/$hash",
        "https://textures.minecraft.net:8080/texture/$hash",
        "https://textures.minecraft.net/texture/../x",
        "https://textures.minecraft.net/texture/$hash?x=1",
        "https://textures.minecraft.net/texture/$hash#f",
        "https://textures.minecraft.net/texture/$hash/..",
        "https://textures.minecraft.net/texture/",
        "https://textures.minecraft.net/skins/$hash",
        "ftp://textures.minecraft.net/texture/$hash",
        "https://textures.minecraft.net/texture/$hash\n.evil.com",
        " https://textures.minecraft.net/texture/$hash",
        "https://textures.minecraft.net/texture/" + "a".repeat(200),
        "file:///data/data/kr.jamsuham.app/files/accounts/x",
        "",
    )
    checks += "그 밖의 주소는 모두 거절" to (bad.none { SafeUrls.skin(it) != null } && SafeUrls.skin(null) == null)
    for (u in bad) if (SafeUrls.skin(u) != null) println("    거절해야 하는데 받음: '$u'")

    // ------------------------------------------------------------ 리소스팩 요청 수
    val limiter = PackLimiter()
    val first = (1..16).map { limiter.allow("https://example.com/pack$it.zip") }
    checks += "서로 다른 팩 16개까지 받는다" to first.all { it }
    checks += "17번째 새 팩은 받지 않는다" to !limiter.allow("https://example.com/pack17.zip")
    checks += "이미 받은 팩은 다시 와도 받는다" to (limiter.allow("https://example.com/pack3.zip") && limiter.allow("https://example.com/pack16.zip"))
    checks += "거절한 팩은 다시 와도 거절" to !limiter.allow("https://example.com/pack17.zip")
    val small = PackLimiter(2)
    checks += "같은 팩이 되풀이돼도 자리를 더 쓰지 않는다" to (small.allow("a") && small.allow("a") && small.allow("a") && small.allow("b") && !small.allow("c"))

    // 받지 못하는 팩을 서버가 되풀이해 보내면 그때마다 다시 받으러 가서 데이터를 쓴다
    val tries = kr.jamsuham.core.pack.PackAttempts(free = 3, restMs = 600_000L)
    var at = 0L
    var firstThree = true
    repeat(3) {
        if (!tries.mayTry("p", at)) firstThree = false
        tries.failed("p", at)
        at += 1000
    }
    checks += "받다가 실패해도 세 번까지는 바로 다시 받는다" to firstThree
    checks += "세 번 이어서 실패한 팩은 한동안 받으러 가지 않는다" to (!tries.mayTry("p", at) && !tries.mayTry("p", at + 500_000))
    val afterRest = tries.mayTry("p", at + 600_000)
    tries.failed("p", at + 600_000)
    checks += "쉬는 시간이 지나면 한 번만 다시 받는다" to (afterRest && !tries.mayTry("p", at + 600_001))
    checks += "다른 팩은 따로 센다" to tries.mayTry("q", at)
    tries.succeeded("p")
    checks += "받는 데 성공하면 처음부터 다시 센다" to tries.mayTry("p", at + 600_002)
    val many = kr.jamsuham.core.pack.PackAttempts(free = 1, restMs = 600_000L, maxKeys = 4)
    for (i in 0 until 10) many.failed("k$i", 0)
    checks += "기억하는 팩 수에는 한도가 있다" to (many.size in 1..4 && !many.mayTry("k9", 1))

    for ((name, pass) in checks) if (!pass) println("  실패  $name")
    val passed = checks.count { it.second }
    println("RESULT hardening $passed/${checks.size}")
    return passed == checks.size
}
