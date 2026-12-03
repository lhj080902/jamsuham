package kr.jamsuham.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.widget.ScrollView
import android.widget.Toast

/**
 * 오류 보내기: 앱에서 난 오류 내용을 개발자에게 알린다.
 * 신고([Reports])와 같은 방식 — 앱이 스스로 보내는 것은 없고, 내용을 채운 **메일 작성 화면**을 열어 이용자가 보낸다.
 * 보내기 전에 무엇이 담기는지 그대로 보여 준다. 내용은 [CrashLog] 가 기기에 모아 둔 것.
 */
object ErrorReports {
    /** 메일 본문에 싣는 길이. 메일 앱에 넘기는 글이 너무 길면 작성 화면이 안 열릴 수 있다 (전체는 [복사]) */
    private const val MAIL_CHARS = 6_000

    /** 화면에 보여 주는 길이 (아주 긴 글을 한 번에 그리면 창이 느려진다) */
    private const val SHOWN_CHARS = 20_000

    /**
     * [onChanged]: 꺼진 기록을 보냈거나 지웠을 때 (메인 화면이 배너를 다시 그린다).
     * 보낸 기록은 바로 지우지 않는다 — 메일 앱에서 취소했을 수도 있어서, 이 창을 다시 열면 얼마 동안은 다시 보낼 수 있다.
     */
    fun show(activity: Activity, ui: Ui, onChanged: () -> Unit = {}) {
        val box = ui.vertical().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(4)) }
        box.addView(ui.hint(tr(
            "아래 내용이 메일 작성 화면에 채워집니다. 앱이 스스로 보내는 것은 없고, 메일 앱에서 보내기를 눌러야 개발자에게 전달됩니다.\n" +
                "어떤 상황에서 생겼는지 메일에 한 줄 적어 주시면 큰 도움이 됩니다. 서버 주소가 들어 있을 수 있으니 보내기 전에 확인해 주세요.",
            "The text below is filled into an email draft. The app sends nothing by itself — it reaches the developer only when you press send in your mail app.\n" +
                "A line about what you were doing helps a lot. It may contain server addresses, so please check it before sending.",
        )))
        box.addView(ui.text(CrashLog.report(activity, SHOWN_CHARS), 11f, ui.p.text).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, ui.dp(10), 0, 0)
        })
        AlertDialog.Builder(activity)
            .setTitle(tr("오류 보내기", "Send error report"))
            .setView(ScrollView(activity).apply { addView(box) })
            .setPositiveButton(tr("메일로 보내기", "Send by email")) { _, _ ->
                Reports.send(
                    activity, CrashLog.subject(activity), CrashLog.report(activity, MAIL_CHARS),
                    title = tr("오류 보내기", "Send error report"),
                    copied = tr("메일 앱이 없어 오류 내용을 복사했습니다. 아래 주소로 보내 주세요:", "No mail app found, so the error report was copied. Please send it to:"),
                )
                CrashLog.markSent()
                onChanged()
            }
            .setNeutralButton(tr("복사", "Copy")) { _, _ ->
                try {
                    (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("error report", CrashLog.report(activity, 200_000)))
                    Toast.makeText(activity, tr("복사했습니다", "Copied"), Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
            }
            .setNegativeButton(tr("지우기", "Delete")) { _, _ ->
                CrashLog.clear()
                onChanged()
            }
            .show()
    }
}
