package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.SpannableString
import android.text.style.BulletSpan
import android.text.style.LeadingMarginSpan
import android.widget.ScrollView
import kr.jamsuham.core.update.PatchNote
import kr.jamsuham.core.update.PatchNotes

/**
 * 패치노트 창 (2.8.0). 메인 화면 [⚙ 설정] 옆의 📜 = 지금까지의 모든 버전, 업데이트하고 처음 열면 그동안 바뀐 것만 한 번 저절로.
 * 글은 `assets/patchnotes.json`, 무엇을 띄울지는 core 의 [PatchNotes].
 */
object Notes {
    /** 마지막으로 본 버전 (예: "2.8.0") */
    private const val KEY = "notes_seen"

    private fun all(activity: Activity) = PatchNotes.parse(activity.assets.open("patchnotes.json").bufferedReader().use { it.readText() }, Flavor.PLAY)

    /** 📜: 모든 버전 */
    fun show(activity: Activity, ui: Ui) = open(activity, ui, all(activity), null)

    /**
     * 메인 화면을 열 때: 못 본 버전이 있으면 팝업으로. 띄우는 순간 본 것으로 적는다 — 어떻게 닫아도(단추·바깥·뒤로 가기·앱을 꺼도) 다시 뜨지 않게.
     * 새로 설치한 사람에게는 띄우지 않고 적기만 한다.
     */
    fun showNew(activity: Activity, ui: Ui) {
        val prefs = activity.getSharedPreferences(Terms.PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getString(KEY, null)
        val notes = all(activity)
        val app = activity.packageManager.getPackageInfo(activity.packageName, 0)
        val fresh = PatchNotes.unseen(notes, seen, updated = app.lastUpdateTime > app.firstInstallTime)
        if (seen != null && fresh.isEmpty()) return
        val now = notes.first().version
        prefs.edit().putString(KEY, now).apply()
        if (fresh.isNotEmpty()) open(activity, ui, fresh, tr("v$now 으로 업데이트됐습니다", "Updated to v$now"))
    }

    /** [updated] = 팝업일 때 맨 위의 말. 글이 길면 글만 스크롤되고 단추는 늘 보인다 */
    private fun open(activity: Activity, ui: Ui, notes: List<PatchNote>, updated: String?) {
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), ui.dp(8)) }
        if (updated != null) box.addView(ui.text(updated, 13f, ui.p.muted))
        for (n in notes) {
            box.addView(ui.text("v${n.version}" + if (n.date.isEmpty()) "" else " · ${n.date}", 15f, bold = true), ui.gap(14))
            for ((title, lines) in n.groups) {
                box.addView(ui.text(title, 12f, ui.p.accent, bold = true), ui.gap(6))
                for (line in lines) box.addView(ui.text(SpannableString(line).apply { setSpan(BulletSpan(ui.dp(8), ui.p.text), 0, length, 0) }, 14f), ui.gap(2))
            }
            for ((title, steps) in n.how) {
                box.addView(ui.text(title, 12f, ui.p.accent, bold = true), ui.gap(10))
                for ((i, step) in steps.withIndex()) {
                    box.addView(ui.text(SpannableString("${i + 1}. $step").apply { setSpan(LeadingMarginSpan.Standard(0, ui.dp(16)), 0, length, 0) }, 14f), ui.gap(3))
                }
            }
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(tr("패치노트", "Patch notes"))
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("닫기", "Close"), null)
        if (updated != null) dialog.setNegativeButton(tr("지난 패치노트", "Earlier notes")) { _, _ -> show(activity, ui) }
        dialog.show()
    }
}
