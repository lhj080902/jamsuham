package kr.jamsuham.app

import android.app.Activity
import kr.jamsuham.core.update.PlayUpdateInfo

/**
 * GitHub 판: 아무것도 하지 않는다 (업데이트는 [Updater] 가 GitHub 릴리스로 한다).
 * Google Play 의 앱 안 업데이트는 Play 판에만 있다 — 같은 이름의 `app/src/play/.../PlayUpdate.kt`.
 * Google 라이브러리가 GitHub 판에 들어가지 않게 판마다 따로 둔다.
 */
object PlayUpdate {
    @Suppress("UNUSED_PARAMETER")
    fun attach(activity: Activity, onInfo: (PlayUpdateInfo?) -> Unit) {}

    @Suppress("UNUSED_PARAMETER")
    fun detach(activity: Activity) {}

    @Suppress("UNUSED_PARAMETER")
    fun prompt(activity: Activity) {}

    fun install() {}
}
