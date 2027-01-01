package kr.jamsuham.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import kr.jamsuham.core.text.Whisper

/**
 * 귓말 알림 (2.13.0): 보낸 사람이 제목, 글이 내용이고 같은 사람의 것은 한 알림에 쌓인다. 누르면 그 서버의 채팅이 열리고, 그 채팅을 보면 지워진다.
 * 폰 잠수의 것은 [SessionHub] 가, 클라우드 잠수의 것은 푸시([Push])가 부른다 — 둘 다 앱을 안 보고 있을 때만.
 */
object WhisperNotifier {
    private const val CHANNEL = "whisper"
    private const val ID = 3
    /** 한 알림에 쌓아 보여 주는 글 수 */
    private const val KEEP = 8
    /** 같은 사람이 이 안에 또 보내면 소리 없이 글만 더한다 (여러 줄로 나눠 치는 사람) */
    private const val QUIET_MS = 4_000L

    private fun prefix(serverId: String) = "$CHANNEL:$serverId:"

    private fun manager(context: Context) = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).also {
        it.createNotificationChannel(NotificationChannel(CHANNEL, tr("귓말 알림", "Whisper alerts"), NotificationManager.IMPORTANCE_HIGH).apply {
            description = tr("잠수 중 귓말이 왔을 때", "When someone whispers to you while AFK")
        })
    }

    private fun icon(context: Context) =
        context.resources.getIdentifier("ic_stat_afk", "drawable", context.packageName).takeIf { it != 0 } ?: android.R.drawable.stat_notify_chat

    /** 설정의 [시험 알림 보내기] */
    fun test(context: Context) = post(
        manager(context), CHANNEL,
        NotificationCompat.Builder(context, CHANNEL).setSmallIcon(icon(context)).setAutoCancel(true).setGroup("test")
            .setContentTitle(tr("시험 알림", "Test alert")).setContentText(tr("귓말이 오면 이렇게 알려 드립니다", "This is how whispers will alert you")),
    )

    private fun post(nm: NotificationManager, tag: String, b: NotificationCompat.Builder) {
        try {
            nm.notify(tag, ID, b.build())
        } catch (_: SecurityException) {
        }
    }

    fun show(context: Context, serverId: String, serverName: String, whisper: Whisper, atMs: Long) {
        val nm = manager(context)
        val tag = prefix(serverId) + whisper.from
        // 떠 있는 알림에서 앞의 글을 꺼내 잇는다 (푸시는 앱이 꺼져 있을 때도 와서 기억해 둘 곳이 없다)
        val shown = nm.activeNotifications.firstOrNull { it.tag == tag }
            ?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it.notification) }?.messages.orEmpty().takeLast(KEEP - 1)
        val sender = Person.Builder().setName(whisper.from).build()
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName(tr("나", "Me")).build())
        // 푸시는 보낸 차례대로 온다는 보장이 없다
        for (m in (shown + NotificationCompat.MessagingStyle.Message(whisper.text, atMs, sender)).sortedBy { it.timestamp }) style.addMessage(m)
        val request = 400_000 + (serverId.hashCode() and 0xffff) // 메뉴·사망 알림과 겹치지 않게
        val open = PendingIntent.getActivities(
            context, request,
            arrayOf(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                Intent(context, ChatActivity::class.java).putExtra(ChatActivity.EXTRA_ID, serverId),
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // 서버마다 한 묶음. 안 묶으면 안드로이드가 앱의 알림을 모두 한 묶음으로 만들고, 그것을 누르면 이 채팅이 아니라 서버 목록이 열린다
        fun base() = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon(context)).setSubText(serverName).setContentIntent(open).setAutoCancel(true).setGroup(prefix(serverId))
        post(nm, tag, base()
            .setStyle(style)
            .setWhen(atMs)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setOnlyAlertOnce(shown.lastOrNull()?.let { atMs - it.timestamp < QUIET_MS } == true))
        post(nm, prefix(serverId), base().setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN))
    }

    /** 이 서버의 채팅을 보고 있다 → 그 서버의 귓말 알림을 지운다 */
    fun clear(context: Context, serverId: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        for (n in nm.activeNotifications) if (n.tag?.startsWith(prefix(serverId)) == true) nm.cancel(n.tag, n.id)
    }
}
