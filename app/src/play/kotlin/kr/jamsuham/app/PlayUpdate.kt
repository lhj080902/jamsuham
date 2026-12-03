package kr.jamsuham.app

import android.app.Activity
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import kr.jamsuham.core.update.PlayUpdateInfo

/**
 * Play 판: Google Play 의 앱 안 업데이트(유연 방식)를 부르는 얇은 층.
 * 무엇을 보여 줄지는 여기서 정하지 않는다 — Play 가 알려 준 값을 [PlayUpdateInfo] 로 옮겨 넘기기만 하고, 판단은 core 의 `UpdatePrompt`.
 * Play 스토어가 없거나 Play 로 설치하지 않은 기기에서는 Play 가 오류로 답한다 → null 을 넘기고 조용히 끝낸다.
 * GitHub 판에는 같은 이름의 빈 구현이 있다 (`app/src/github/.../PlayUpdate.kt`).
 */
object PlayUpdate {
    private var manager: AppUpdateManager? = null
    private var listener: InstallStateUpdatedListener? = null
    private var callback: ((PlayUpdateInfo?) -> Unit)? = null

    // 받는 동안 오는 소식에는 설치 상태만 들어 있어서, 새 버전 여부·빌드 번호는 마지막으로 물었을 때의 값을 쓴다
    private var available = false
    private var availableBuild = 0

    /** Play 에 상태를 묻고, 답과 그 뒤의 변화마다 [onInfo] 를 메인 스레드에서 부른다. Play 가 답하지 않으면 null 을 한 번 */
    fun attach(activity: Activity, onInfo: (PlayUpdateInfo?) -> Unit) {
        detach()
        val m = AppUpdateManagerFactory.create(activity.applicationContext)
        val l = InstallStateUpdatedListener { state ->
            callback?.invoke(PlayUpdateInfo(available, availableBuild, state.installStatus(), state.bytesDownloaded(), state.totalBytesToDownload()))
        }
        manager = m
        listener = l
        callback = onInfo
        m.registerListener(l)
        m.appUpdateInfo
            .addOnSuccessListener { info ->
                // 그 사이에 화면이 물러났거나 다시 붙었으면(다른 관리자) 버린다
                if (manager !== m) return@addOnSuccessListener
                remember(info)
                callback?.invoke(PlayUpdateInfo(available, availableBuild, info.installStatus(), info.bytesDownloaded(), info.totalBytesToDownload()))
            }
            .addOnFailureListener { e ->
                Log.i("Jamsuham", "Play 업데이트 확인을 건너뜁니다: ${e.message}")
                if (manager === m) callback?.invoke(null)
            }
    }

    /** 듣기를 푼다. 그 뒤에 온 답은 버린다 */
    fun detach() {
        val m = manager
        val l = listener
        if (m != null && l != null) m.unregisterListener(l)
        manager = null
        listener = null
        callback = null
    }

    /**
     * Google Play 의 업데이트 창을 띄운다. 받기 시작하면 [attach] 의 듣기가 알려 준다.
     * 한 번 쓴 AppUpdateInfo 로는 창을 다시 띄울 수 없어서 누를 때마다 새로 묻는다.
     */
    fun prompt(activity: Activity) {
        val m = manager ?: return
        m.appUpdateInfo
            .addOnSuccessListener { info ->
                if (manager !== m || activity.isFinishing || activity.isDestroyed) return@addOnSuccessListener
                remember(info)
                if (!available) return@addOnSuccessListener
                m.startUpdateFlow(info, activity, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build())
                    .addOnFailureListener { e -> Log.i("Jamsuham", "Play 업데이트 창을 띄우지 못했습니다: ${e.message}") }
            }
            .addOnFailureListener { e -> Log.i("Jamsuham", "Play 업데이트 확인을 건너뜁니다: ${e.message}") }
    }

    /** 받아 둔 업데이트를 설치한다 (앱이 다시 시작된다) */
    fun install() {
        manager?.completeUpdate()
    }

    private fun remember(info: AppUpdateInfo) {
        available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)
        availableBuild = info.availableVersionCode()
    }
}
