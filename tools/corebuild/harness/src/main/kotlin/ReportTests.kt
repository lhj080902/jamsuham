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

    for ((name, pass) in checks) if (!pass) println("  실패  $name")
    val passed = checks.count { it.second }
    println("RESULT errorreport $passed/${checks.size}")
    return passed == checks.size
}
