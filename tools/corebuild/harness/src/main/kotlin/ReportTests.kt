import kr.jamsuham.core.report.ErrorReport

/**
 * 오류 보내기(`harness errorreport`): 개발자에게 보낼 글을 만드는 부분.
 * 화면과 메일 앱은 여기서 볼 수 없다 — 앱의 `CrashLog`·`ErrorReports` 는 여기서 시험하는 [ErrorReport] 를 부르기만 한다.
 * 보는 것: 로그인 정보·메일 주소가 가려지는지, 원인이 겹친 오류가 다 담기는지, 길이 한도 안에서 무엇이 남는지.
 */
fun errorReportTest(): Boolean {
    val checks = ArrayList<Pair<String, Boolean>>()
    val s = ErrorReport::scrub

    // ------------------------------------------------------------ 가리기
    checks += "메일 주소를 가린다" to (s("로그인 실패: steve.kim+mc@example.co.kr 계정") == "로그인 실패: ***@*** 계정")
    val jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c"
    checks += "JWT 를 가린다" to (s("받은 값 $jwt 끝") == "받은 값 **** 끝")
    val long = "Cg5f8Xk2a9Lm3Qp7Rt1Vw4Yz6Bn8Dc0Ef2Gh4Jk6Mn8Pq0" // 46자, 숫자 섞임
    checks += "숫자가 섞인 40자 이상 글자열을 가린다" to (s("값 $long 끝") == "값 **** 끝")
    checks += "마이크로소프트 토큰 모양(! * 포함)을 가린다" to !s("M.C507_BAY.2.U.-Cg5f8Xk2a9Lm3!Qp7Rt1Vw4Yz6*Bn8Dc0Ef2Gh4Jk6Mn8").contains("Qp7Rt1Vw4Yz6")
    checks += "Bearer 뒤를 가린다" to (s("Authorization: Bearer abc123") .let { !it.contains("abc123") && it.contains("****") })
    checks += "refresh_token= 의 값을 가린다" to (s("grant=x&refresh_token=abc.def&scope=y") == "grant=x&refresh_token=****&scope=y")
    checks += "JSON 의 access_token 값을 가린다" to (s("""{"access_token":"abc","n":1}""") == """{"access_token":"****","n":1}""")
    checks += "password: 의 값을 가린다" to (s("password: hunter2 틀림") == "password: **** 틀림")
    checks += "client_secret 도 가린다" to !s("client_secret=s3cr3t").contains("s3cr3t")
    val uuid = "069a79f4-44e9-4726-a5be-fca90e38aaf5"
    checks += "UUID 는 그대로" to (s("UUID: $uuid") == "UUID: $uuid")
    val frame = "    at kr.jamsuham.core.net.McConnection\$handler\$1.channelRead(McConnection.kt:123)"
    checks += "오류 위치 줄은 그대로" to (s(frame) == frame)
    checks += "서버 주소는 그대로" to (s("접속 실패 play.example.kr:25565 (시간 초과)") == "접속 실패 play.example.kr:25565 (시간 초과)")
    val ident = "invokeExceptionCaughtFromChannelHandlerContextAndRethrow" // 40자 이상, 숫자 없음
    checks += "숫자 없는 긴 이름은 그대로" to (s("at a.B.$ident(B.kt:1)") == "at a.B.$ident(B.kt:1)")
    val path = "/data/user/0/kr.jamsuham.app/files/errors/crash.txt"
    checks += "파일 경로는 그대로" to (s("open failed: $path") == "open failed: $path")
    checks += "객체 표시(Object@1b6d3586)는 메일 주소가 아니다" to (s("java.lang.Object@1b6d3586") == "java.lang.Object@1b6d3586")

    // ------------------------------------------------------------ 오류를 글로
    val nested = IllegalStateException("바깥", RuntimeException("가운데", java.io.IOException("안쪽")))
    val d = ErrorReport.describe(nested, framesPerCause = 3)
    checks += "원인이 세 겹이면 셋 다 담긴다" to (d.contains("IllegalStateException: 바깥") && d.contains("RuntimeException: 가운데") && d.contains("IOException: 안쪽"))
    checks += "Caused by 가 두 번" to (Regex("Caused by: ").findAll(d).count() == 2)
    checks += "겹마다 위치 줄은 정한 수까지" to (d.lines().count { it.startsWith("    at ") } <= 9)
    // 시험 함수는 main 바로 아래라 위치 줄이 두세 개뿐이다 → 한 줄만 남기게 해서 본다
    val d1 = ErrorReport.describe(nested, framesPerCause = 1)
    checks += "남은 줄 수를 적는다" to (d1.lines().count { it.startsWith("    at ") } == 3 && d1.lines().count { it.trim().startsWith("...") && it.endsWith(" more") } == 3)
    checks += "첫 줄은 오류 종류와 메시지" to (d.lines().first() == "java.lang.IllegalStateException: 바깥")
    val a = RuntimeException("a")
    val b = RuntimeException("b")
    a.initCause(b); b.initCause(a)
    val loop = ErrorReport.describe(a)
    checks += "원인이 돌고 돌면 한 바퀴에서 끝난다" to (Regex("Caused by: ").findAll(loop).count() == 1)
    var deep: Throwable = RuntimeException("0")
    for (i in 1..9) deep = RuntimeException("$i", deep)
    checks += "겹이 아주 많으면 정한 수까지만" to (Regex("Caused by: ").findAll(ErrorReport.describe(deep, maxCauses = 4)).count() == 3)

    // ------------------------------------------------------------ 최근 기록 통
    val ring = ErrorReport.Ring(3)
    for (i in 1..5) ring.add("줄 $i")
    checks += "용량을 넘으면 마지막 것들만, 순서대로" to (ring.snapshot() == listOf("줄 3", "줄 4", "줄 5"))
    ring.add("가".repeat(1000))
    checks += "아주 긴 항목은 잘린다" to (ring.snapshot().last().length <= 601)
    ring.clear()
    checks += "비우기" to ring.snapshot().isEmpty()
    val shared = ErrorReport.Ring(50)
    val threads = (1..8).map { t -> Thread { for (i in 1..1000) shared.add("t$t-$i") } }
    threads.forEach { it.start() }
    threads.forEach { it.join() }
    checks += "여러 스레드에서 넣어도 용량을 넘지 않는다" to (shared.snapshot().size == 50)

    // ------------------------------------------------------------ 보낼 글
    val header = "잠수크래프트 2.5.0 (빌드 81, play)\n안드로이드 14"
    val crash = "java.lang.X: 꽝\n" + (1..100).joinToString("\n") { "    at a.B.c$it(B.kt:$it)" }
    val all = ErrorReport.compose(header, "java.lang.X: 꽝\n    at a.B.c(B.kt:1)", listOf("첫 줄", "둘째 줄"), 10_000)
    val order = listOf("잠수크래프트 2.5.0", "[앱이 꺼졌을 때의 오류]", "java.lang.X: 꽝", "[최근 오류 기록]", "첫 줄", "둘째 줄").map { all.indexOf(it) }
    checks += "머리말 → 꺼진 오류 → 최근 기록 순" to (order.all { it >= 0 } && order == order.sorted())
    val recent = (0 until 200).map { "기록 %03d 접속 실패 play.example.kr".format(it) }
    val cut = ErrorReport.compose(header, crash, recent, 1500)
    checks += "한도를 넘지 않는다" to (cut.length <= 1500)
    checks += "잘라도 머리말·오류 첫 줄은 남는다" to (cut.contains("잠수크래프트 2.5.0") && cut.contains("java.lang.X: 꽝"))
    checks += "최근 기록은 마지막 것이 남고 처음 것이 빠진다" to (cut.contains("기록 199") && !cut.contains("기록 000"))
    checks += "잘랐다는 표시가 있다" to cut.contains("…")
    val noCrash = ErrorReport.compose(header, null, listOf("첫 줄"), 10_000)
    checks += "꺼진 오류가 없으면 그 구획이 없다" to (!noCrash.contains("[앱이 꺼졌을 때의 오류]") && noCrash.contains("첫 줄"))
    checks += "최근 기록이 없으면 (없음)" to ErrorReport.compose(header, null, emptyList(), 10_000).contains("(없음)")
    val masked = ErrorReport.compose("계정 a@b.kr", "오류 refresh_token=xyz", listOf("Bearer qqq111"), 10_000)
    checks += "보낼 글 전체에 가리기가 적용된다" to (!masked.contains("a@b.kr") && !masked.contains("xyz") && !masked.contains("qqq111"))
    checks += "머리말만으로 한도를 넘어도 한도 안" to (ErrorReport.compose("가".repeat(500), crash, recent, 200).length <= 200)
    checks += "오류만 길 때는 오류가 한도를 채운다" to (ErrorReport.compose(header, crash, emptyList(), 800).let { it.length in 600..800 })

    // ------------------------------------------------------------ 원인이 여러 겹인 오류를 메일 길이에 실을 때
    var layered: Throwable = java.io.IOException("맨안쪽원인표시 연결이 끊겼습니다")
    for (i in 1..5) layered = IllegalStateException("겹 $i " + "가나다라".repeat(170), layered)
    val deepCrash = "Build 84 (v2.5.0, Play)\nTime 2026-12-03 10:00:00 +0900\nThread main\n" + ErrorReport.describe(layered)
    val deepRecent = (0 until 40).map { "12-03 10:00:%02d W 경고 ".format(it) + "x".repeat(80) }
    val mail = ErrorReport.compose("잠수크래프트 v2.5.0", deepCrash, deepRecent, 6_000)
    println("    여러 겹 오류 ${deepCrash.length}자 → 메일 ${mail.length}자, 맨 안쪽 ${mail.contains("맨안쪽원인표시")}, 머리 ${mail.contains("Build 84")}, 바깥 ${mail.contains("겹 5")}")
    checks += "원인이 여러 겹이어도 메일 길이에 맨 안쪽 원인이 남는다" to
        (deepCrash.length > 4_000 && mail.length <= 6_000 && mail.contains("맨안쪽원인표시") && mail.contains("Build 84") && mail.contains("겹 5"))
    checks += "맨 안쪽 원인을 남겨도 최근 기록의 자리는 남는다" to mail.contains("12-03 10:00:39")

    // 안쪽 원인이 앞쪽에 있고 그 글이 길면 남긴 머리와 꼬리가 겹칠 수 있다: 같은 원인이 두 번 실리고 그 위치 줄이 빠지면 안 된다
    val longInner = java.io.IOException("긴안쪽원인 " + "마바사아".repeat(600))
    longInner.stackTrace = Array(14) { StackTraceElement("kr.jamsuham.core.net.McConnectionInnerHandlerForTheTest", "innerStepWithAVeryLongMethodName$it", "McConnection.kt", 1000 + it) }
    val shortOuter = IllegalStateException("바깥 오류", longInner)
    shortOuter.stackTrace = Array(5) { StackTraceElement("kr.jamsuham.core.net.McConnectionOuterHandlerForTheTest", "outerStepWithAVeryLongMethodName$it", "McConnection.kt", 2000 + it) }
    val overlapCrash = "Build 84 (v2.5.0, Play)\nTime 2026-12-03 10:00:00 +0900\nThread main\n" + ErrorReport.describe(shortOuter)
    val overlapMail = ErrorReport.compose("잠수크래프트 v2.5.0", overlapCrash, deepRecent, 6_000)
    val causedCount = overlapMail.split("Caused by: ").size - 1
    val innerLines = overlapMail.split("innerStepWithAVeryLongMethodName").size - 1
    println("    안쪽 원인이 긴 오류 ${overlapCrash.length}자 → 메일 ${overlapMail.length}자, Caused by ${causedCount}번, 안쪽 위치 ${innerLines}줄")
    checks += "안쪽 원인이 앞쪽에 있으면 겹쳐 싣지 않고 그 위치 줄도 남긴다" to
        (overlapCrash.length > 3_700 && overlapMail.length <= 6_000 && causedCount == 1 && innerLines >= 1)

    // ------------------------------------------------------------ 가리기: 이름이 조금 다른 것들
    checks += "주소의 ?code= 값을 가린다" to
        (s("https://login.example/cb?code=M.C507_abc-123&state=xy").let { !it.contains("M.C507_abc-123") && it.contains("state=xy") })
    checks += "pass= · pwd: 의 값을 가린다" to
        (s("pass=hunter2 끝") == "pass=**** 끝" && s("pwd: hunter2") == "pwd: ****" && !s("user_pass=hunter2").contains("hunter2"))
    checks += "sessionid 의 값을 가린다" to
        (s("sessionid=abc123 끝") == "sessionid=**** 끝" && !s("JSESSIONID=abc123").contains("abc123") && !s("session_id: abc123").contains("abc123"))
    checks += "쿠키 줄은 둘째 쿠키부터도 가린다" to
        (s("Cookie: a=1x; b=2y; c=3z\n다음 줄").let { !it.contains("2y") && !it.contains("3z") && it.endsWith("\n다음 줄") })
    checks += "bypass·compass 는 비밀번호가 아니다" to (s("bypass=true compass: north") == "bypass=true compass: north")
    checks += "오류 번호(code=404)는 그대로" to (s("HTTP error code=404") == "HTTP error code=404")

    // ------------------------------------------------------------ 꺼진 기록을 두는 곳
    val crashDir = java.io.File("" + TMP + "/crashstore-" + System.nanoTime())
    var clock = 1_000_000_000_000L
    val cs = kr.jamsuham.core.report.CrashStore(crashDir, keepSentMs = 1000L) { clock }
    checks += "처음에는 꺼진 기록이 없다" to (!cs.hasNew() && cs.text() == null)
    cs.write("첫 오류")
    checks += "꺼진 기록을 적으면 새 기록으로 보인다" to (cs.hasNew() && cs.text() == "첫 오류")
    cs.markSent()
    checks += "보낸 뒤에는 알림은 없어도 다시 보낼 수 있게 남는다" to (!cs.hasNew() && cs.text() == "첫 오류")
    cs.write("둘째 오류")
    checks += "그 뒤에 또 꺼지면 새 기록이 먼저" to (cs.hasNew() && cs.text() == "둘째 오류")
    cs.markSent()
    clock += 999
    val stillThere = cs.text() == "둘째 오류"
    clock += 2
    checks += "보낸 기록은 정한 기간이 지나면 사라진다" to (stillThere && cs.text() == null && !cs.hasNew())
    cs.write("셋째 오류")
    cs.markSent()
    cs.clear()
    checks += "지우면 보낸 기록도 없다" to (!cs.hasNew() && cs.text() == null)
    cs.write("넷째 오류")
    cs.clear()
    checks += "지우면 새 기록도 없다" to (!cs.hasNew() && cs.text() == null)
    cs.write("다섯째 오류")
    cs.markSent()
    clock += 1001
    cs.purge()
    checks += "앱을 켤 때 기한이 지난 보낸 기록은 파일도 지운다" to !java.io.File(crashDir, "crash-sent.txt").exists()
    crashDir.deleteRecursively()

    // ------------------------------------------------------------ 긴 글 (화면을 여는 스레드에서 돌므로 오래 걸리면 앱이 멈춘 것처럼 보인다)
    fun millis(body: () -> Unit): Long {
        val t0 = System.nanoTime()
        body()
        return (System.nanoTime() - t0) / 1_000_000
    }
    // 서버가 보낸 긴 글(끊김 사유 등)이 기록에 들어올 수 있다
    val run16k = millis { s("a".repeat(16_000)) }
    val mixed16k = millis { s("eyJ".repeat(5_333)) }
    val lines = (0 until 150).map { "12-03 10:00:00 [W] " + "Ab_".repeat(383) }
    val ring150 = millis { ErrorReport.compose(header, null, lines, 200_000) }
    println("    가리는 데 걸린 시간: 한 덩어리 16,000자 ${run16k}ms, eyJ 반복 ${mixed16k}ms, 1,150자 줄 150개 ${ring150}ms")
    checks += "끊기지 않는 16,000자도 1.5초 안에 가린다" to (run16k < 1500)
    checks += "eyJ 가 이어진 16,000자도 1.5초 안에 가린다" to (mixed16k < 1500)
    checks += "긴 줄 150개도 1.5초 안에 가린다" to (ring150 < 1500)
    checks += "길이를 묶어도 메일 주소는 가린다" to (s("x".repeat(100) + "@example.com 끝").let { !it.contains("@example.com") && it.endsWith(" 끝") })
    checks += "길이를 묶어도 이름 붙은 값은 가린다" to !s("very_long_prefix_for_the_refresh_token=abc123").contains("abc123")
    val huge = ErrorReport.describe(IllegalStateException("m".repeat(100_000)), framesPerCause = 1)
    checks += "오류 메시지가 아주 길면 앞부분만 적는다" to (huge.length < 4_000 && huge.startsWith("java.lang.IllegalStateException: mmm"))

    for ((name, pass) in checks) if (!pass) println("  실패  $name")
    val passed = checks.count { it.second }
    println("RESULT errorreport $passed/${checks.size}")
    return passed == checks.size
}
