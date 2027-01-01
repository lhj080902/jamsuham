package kr.jamsuham.core.cloud

import com.google.gson.JsonObject
import kr.jamsuham.core.tr

/** 내가 보낸 건의·문의 하나 (클라우드 3.13.0). 한도와 이름은 서버의 Feedback.kt·웹의 feedback.js 와 같게 */
data class FeedbackItem(val id: String, val kind: String, val status: String, val createdAt: Long, val unread: Boolean, val pics: Int, val messages: List<Message>) {
    class Message(val staff: Boolean, val at: Long, val text: String)

    /** 끝나지 않아서 덧붙일 수 있다 */
    val open: Boolean get() = status != "done" && status != "rejected"

    /** 기각된 것은 보낸 사람이 지울 수 없다 */
    val canDelete: Boolean get() = status != "rejected"

    companion object {
        const val TEXT_MAX = 2000
        const val PICS_MAX = 3
        const val PIC_BYTES = 2 * 1024 * 1024

        /** [have] 장이 있을 때 더 붙일 수 있는 사진 수 (읽는 중인 것도 있는 것이다) */
        fun room(have: Int): Int = maxOf(0, PICS_MAX - have)

        /** 앱에서 고르는 종류. 웹에 있는 '이용권·입금' 은 앱 어디에도 없다 (서버도 앱에는 주지 않는다) */
        val KINDS = listOf("idea", "bug", "ask")

        fun kindName(kind: String): String = when (kind) {
            "idea" -> tr("건의", "Suggestion")
            "bug" -> tr("버그", "Bug")
            "ask" -> tr("문의", "Question")
            else -> kind
        }

        fun statusName(status: String): String = when (status) {
            "new" -> tr("접수됨", "Received")
            "working" -> tr("처리중", "In progress")
            "done" -> tr("처리완료", "Done")
            "rejected" -> tr("기각", "Declined")
            else -> status
        }

        /** 모자라거나 이상하면 null */
        fun parse(o: JsonObject?): FeedbackItem? {
            val messages = o?.arr("messages").orEmpty().map { m ->
                val j = m as? JsonObject ?: return null
                Message(j.bool("staff") == true, j.long("at") ?: 0, j.str("text") ?: return null)
            }
            if (o == null || messages.isEmpty()) return null
            return FeedbackItem(o.str("id") ?: return null, o.str("kind") ?: return null, o.str("status") ?: return null, o.long("createdAt") ?: 0, o.bool("unread") == true, o.arr("pics").size, messages)
        }

        /** 사진을 몇 배로 줄일지: 보통은 긴 변 1,600 까지, 그러면 글자를 못 읽게 되는 긴 캡처는 짧은 변을 720 까지 남긴다 (긴 변은 서버의 한도 4,096 까지) */
        fun scale(w: Int, h: Int): Double {
            val long = maxOf(w, h).toDouble()
            return minOf(1.0, maxOf(1600 / long, 720.0 / minOf(w, h)), 4096 / long)
        }
    }
}
