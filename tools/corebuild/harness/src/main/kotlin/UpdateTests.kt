import kr.jamsuham.core.update.PlayUpdateInfo
import kr.jamsuham.core.update.UpdatePrompt
import kr.jamsuham.core.update.UpdatePrompt.Banner
import kr.jamsuham.core.update.UpdatePrompt.Decision
import kr.jamsuham.core.update.UpdatePrompt.Stage

/**
 * Play 판 앱 안 업데이트 알림(`harness playupdate`): Play 가 알려 준 상태에서 무엇을 보여 줄지.
 * 실제 Play 와의 통신은 여기서 볼 수 없다 — 앱의 `PlayUpdate` 가 라이브러리 값을 [PlayUpdateInfo] 로 옮겨 담고, 판단은 모두 [UpdatePrompt] 가 한다.
 * 설치 상태 숫자는 라이브러리의 InstallStatus: 1 기다림, 2 받는 중, 3 설치 중, 4 설치됨, 5 실패, 6 취소, 10 화면 필요, 11 다 받음.
 */
fun playUpdateTest(): Boolean {
    fun info(available: Boolean = true, build: Int = 81, status: Int = 0, got: Long = 0, total: Long = 0) =
        PlayUpdateInfo(available, build, status, got, total)
    fun d(i: PlayUpdateInfo?, prompted: Int = 0, terms: Boolean = true, shots: Boolean = false) =
        UpdatePrompt.decide(i, prompted, terms, shots)
    val nothing = Decision(Banner.None, false)
    val checks = ArrayList<Pair<String, Boolean>>()
    checks += "Play 가 답하지 않으면 아무것도 없다" to (d(null) == nothing)
    checks += "새 버전이 없으면 아무것도 없다" to (d(info(available = false)) == nothing)
    checks += "새 버전을 처음 보면 창 + 배너" to (d(info(build = 81), prompted = 80) == Decision(Banner.Available(81), true))
    checks += "이미 창을 띄운 버전이면 배너만" to (d(info(build = 81), prompted = 81) == Decision(Banner.Available(81), false))
    checks += "더 새 버전이 나오면 다시 한 번" to d(info(build = 82), prompted = 81).autoPrompt
    checks += "기억한 번호가 더 크면 창 없이 배너만" to (d(info(build = 81), prompted = 90) == Decision(Banner.Available(81), false))
    checks += "약관 동의 전에는 아무것도 없다" to (d(info(), terms = false) == nothing)
    checks += "스크린샷 모드에서는 아무것도 없다" to (d(info(), shots = true) == nothing)
    checks += "받기를 기다리는 중" to (d(info(status = 1)) == Decision(Banner.Downloading(null), false))
    checks += "받는 중 37%" to (d(info(status = 2, got = 37, total = 100)) == Decision(Banner.Downloading(37), false))
    checks += "전체 크기를 모르면 퍼센트 없이" to (d(info(status = 2, got = 500, total = 0)) == Decision(Banner.Downloading(null), false))
    checks += "받은 양이 전체보다 커도 100 을 넘지 않는다" to (d(info(status = 2, got = 150, total = 100)).banner == Banner.Downloading(100))
    checks += "다 받으면 다시 시작 배너" to (d(info(available = false, status = 11)) == Decision(Banner.Ready, false))
    checks += "다 받은 것이 새 버전 알림보다 먼저" to (d(info(available = true, status = 11), prompted = 0) == Decision(Banner.Ready, false))
    checks += "실패하면 배너로 돌아가고 창은 다시 안 띄운다" to (d(info(status = 5), prompted = 0) == Decision(Banner.Available(81), false))
    checks += "취소도 실패와 같다" to (d(info(status = 6), prompted = 0) == Decision(Banner.Available(81), false))
    checks += "설치 중·설치됨·모름은 단계 없음" to listOf(0, 3, 4, 10, 99).all { UpdatePrompt.stage(it) == Stage.NONE }
    checks += "단계: 기다림·받는 중 / 다 받음 / 실패·취소" to
        (UpdatePrompt.stage(1) == Stage.DOWNLOADING && UpdatePrompt.stage(2) == Stage.DOWNLOADING &&
            UpdatePrompt.stage(11) == Stage.READY && UpdatePrompt.stage(5) == Stage.FAILED && UpdatePrompt.stage(6) == Stage.FAILED)
    checks += "받다가 실패했을 때만 안내" to
        (UpdatePrompt.failedNow(Stage.DOWNLOADING, Stage.FAILED) && !UpdatePrompt.failedNow(Stage.NONE, Stage.FAILED) &&
            !UpdatePrompt.failedNow(Stage.FAILED, Stage.FAILED) && !UpdatePrompt.failedNow(Stage.DOWNLOADING, Stage.READY))
    checks += "새 버전이 있고 유연 방식이 되면 받을 수 있다" to
        (UpdatePrompt.available(offered = true, inProgress = false, flexibleAllowed = true) &&
            !UpdatePrompt.available(offered = true, inProgress = false, flexibleAllowed = false) &&
            !UpdatePrompt.available(offered = false, inProgress = false, flexibleAllowed = true))
    checks += "이미 받는 중이면 새 버전이 있는 것으로 본다" to UpdatePrompt.available(offered = false, inProgress = true, flexibleAllowed = false)
    checks += "받는 중에 다시 물은 뒤 실패해도 배너가 남는다" to
        (d(info(available = UpdatePrompt.available(offered = false, inProgress = true, flexibleAllowed = false), status = 5), prompted = 81) ==
            Decision(Banner.Available(81), false))
    for ((name, pass) in checks) if (!pass) println("  실패  $name")
    val passed = checks.count { it.second }
    println("RESULT playupdate $passed/${checks.size}")
    return passed == checks.size
}
