package kr.jamsuham.core.update

/**
 * Play 가 알려 준 업데이트 상태 (앱의 `PlayUpdate` 가 Google 라이브러리 값을 옮겨 담는다).
 * [available] 새 버전이 있고 앱 안에서 받을 수 있는지, [availableBuild] 그 버전의 빌드 번호(versionCode),
 * [installStatus] 라이브러리의 InstallStatus 숫자 그대로, [downloaded]/[total] 받은 바이트 / 전체 바이트(모르면 0).
 */
data class PlayUpdateInfo(val available: Boolean, val availableBuild: Int, val installStatus: Int, val downloaded: Long, val total: Long)

/**
 * Play 판의 앱 안 업데이트 알림에서 "무엇을 보여 줄지"만 정한다 (화면·Google 라이브러리와 떼어 두어 PC 에서 시험한다 — `harness playupdate`).
 * 새 버전이 있으면 Google Play 의 창을 그 버전마다 한 번 자동으로 띄우고, 그 뒤로는 메인 화면 배너로 남긴다.
 */
object UpdatePrompt {
    enum class Stage { NONE, DOWNLOADING, READY, FAILED }

    sealed class Banner {
        object None : Banner()
        data class Available(val build: Int) : Banner()
        data class Downloading(val percent: Int?) : Banner()
        object Ready : Banner()
    }

    /** [autoPrompt] Google Play 의 업데이트 창을 지금 자동으로 띄울지 */
    data class Decision(val banner: Banner, val autoPrompt: Boolean)

    // 라이브러리(app-update 2.1.0)의 InstallStatus 숫자. 설치 중(3)·설치됨(4)·모름(0)·화면 필요(10)는 보여 줄 것이 없다
    private const val PENDING = 1
    private const val DOWNLOADING = 2
    private const val FAILED = 5
    private const val CANCELED = 6
    private const val DOWNLOADED = 11

    fun stage(installStatus: Int): Stage = when (installStatus) {
        PENDING, DOWNLOADING -> Stage.DOWNLOADING
        DOWNLOADED -> Stage.READY
        FAILED, CANCELED -> Stage.FAILED
        else -> Stage.NONE
    }

    /**
     * [info] 가 null 이면 Play 가 답하지 않은 것(스토어 없음, Play 로 설치하지 않음, 통신 오류) → 아무것도 보여 주지 않는다.
     * [promptedBuild] 창을 자동으로 띄운 마지막 빌드 번호. 약관 동의 전([termsAccepted] = false)과 스크린샷 모드에서는 아무것도 없다.
     */
    fun decide(info: PlayUpdateInfo?, promptedBuild: Int, termsAccepted: Boolean, screenshots: Boolean): Decision {
        if (info == null || !termsAccepted || screenshots) return Decision(Banner.None, false)
        val stage = stage(info.installStatus)
        return when {
            stage == Stage.READY -> Decision(Banner.Ready, false)
            stage == Stage.DOWNLOADING -> {
                val percent = if (info.total > 0) (info.downloaded * 100 / info.total).coerceIn(0, 100).toInt() else null
                Decision(Banner.Downloading(percent), false)
            }
            // 받다가 실패·취소한 직후에는 창을 다시 밀어 올리지 않고 배너만 남긴다
            info.available -> Decision(Banner.Available(info.availableBuild), stage == Stage.NONE && info.availableBuild > promptedBuild)
            else -> Decision(Banner.None, false)
        }
    }

    /**
     * 새 버전을 앱 안에서 받을 수 있는지. [offered] Play 가 "새 버전 있음"이라고 답함, [inProgress] "이미 받는 중"이라고 답함,
     * [flexibleAllowed] 유연 방식으로 받을 수 있음.
     * 받는 중에 다시 물으면 Play 는 "새 버전 있음"이 아니라 "받는 중"이라고만 답한다 — 그것도 새 버전이 있는 것으로 봐야
     * 받다가 실패했을 때 배너가 사라지지 않는다.
     */
    fun available(offered: Boolean, inProgress: Boolean, flexibleAllowed: Boolean): Boolean = inProgress || (offered && flexibleAllowed)

    /** 받는 중이다가 실패·취소로 바뀐 그 순간인지 (안내를 한 번만 하려고) */
    fun failedNow(before: Stage, after: Stage): Boolean = before == Stage.DOWNLOADING && after == Stage.FAILED
}
