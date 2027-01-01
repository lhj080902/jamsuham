package kr.jamsuham.cloud

import com.sun.net.httpserver.HttpExchange
import kr.jamsuham.core.cloud.PushBox
import kr.jamsuham.core.cloud.bool
import kr.jamsuham.core.cloud.str

// 폰 알림 (3.15.0). 앱: push…, 주인: admin/push. 보내는 것은 [Push].

/** 앱만: 이 폰의 푸시 등록·지우기·시험 */
internal fun HttpApi.pushRoute(ex: HttpExchange, seg: List<String>, method: String) {
    val w = whoAgreed(ex)
    if (w.token.kind != "app") throw ApiError(403, "not_allowed", "폰 앱에서만 쓸 수 있습니다")
    when {
        seg.isEmpty() && method == "POST" -> {
            val o = body(ex)
            val fid = o.str("fid").orEmpty()
            val key = o.str("key").orEmpty()
            val whisper = o.bool("whisper")
            val death = o.bool("death")
            if (!Push.validFid(fid) || !PushBox.validKey(key) || whisper == null || death == null) throw ApiError(400, "bad_request", "등록 값이 올바르지 않습니다")
            store.setPush(w.token.hash, PushRec(fid, key, whisper, death))
            ok(ex)
        }

        seg.isEmpty() && method == "DELETE" -> {
            store.setPush(w.token.hash, null)
            ok(ex)
        }

        seg == listOf("test") && method == "POST" -> {
            limit("pushtest:${w.token.hash}", 10, 60, "잠시 뒤 다시 시도해 주세요")
            when (val why = push.test(w.token.hash)) {
                null -> ok(ex)
                "push_off" -> throw ApiError(409, why, "서버에서 아직 폰 알림을 켜지 않았습니다")
                "not_registered" -> throw ApiError(409, why, "이 폰은 아직 알림에 등록되지 않았습니다")
                else -> throw ApiError(502, why, "구글이 알림을 받아 주지 않았습니다. 잠시 뒤 다시 시도해 주세요")
            }
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}

/** 주인만 ([who] = 기록에 적을 이름): 구글의 두 파일을 넣고 뺀다 */
internal fun HttpApi.adminPushRoute(ex: HttpExchange, who: String, method: String) {
    fun answer() = ok(ex, "set" to push.on, "project" to push.project, "phones" to store.allTokens().count { it.push != null })
    when (method) {
        "GET" -> answer()

        "PUT" -> {
            val o = body(ex)
            try {
                push.setKeys(o.str("google").orEmpty(), o.str("service").orEmpty())
            } catch (e: PushKeyException) {
                throw ApiError(400, "bad_keys", e.message ?: "")
            }
            Log.i("[운영] $who: 폰 알림 열쇠 저장")
            answer()
        }

        "DELETE" -> {
            push.clearKeys()
            Log.i("[운영] $who: 폰 알림 열쇠 지움")
            answer()
        }

        else -> throw ApiError(404, "not_found", "없는 주소입니다")
    }
}
