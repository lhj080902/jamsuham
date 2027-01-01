package kr.jamsuham.core.cloud

import com.google.gson.JsonObject

/** 서버가 hello 로 알려 주는 푸시 값 (3.15.0): 구글에 등록할 때 쓰는 것(비밀 아님)과, 서버가 아는 이 폰의 등록([mine]) */
data class PushServer(val project: String, val sender: String, val app: String, val key: String, val mine: Mine?) {
    data class Mine(val fid: String, val whisper: Boolean, val death: Boolean)

    companion object {
        /** 없거나 모자라면 null = 그 서버는 아직 푸시를 켜지 않았다 (예전 서버 포함) */
        fun parse(o: JsonObject?): PushServer? {
            fun s(k: String) = o?.str(k)?.takeIf { it.isNotBlank() }
            val m = o?.obj("mine")
            return PushServer(
                s("project") ?: return null, s("sender") ?: return null, s("app") ?: return null, s("key") ?: return null,
                m?.str("fid")?.let { Mine(it, m.bool("whisper") == true, m.bool("death") == true) },
            )
        }
    }
}

/** 이 폰의 푸시 등록을 언제 하고, 서버에 다시 알리고, 지울지 (앱 2.13.0). 연결할 때마다·스위치를 바꿀 때마다·구글이 번호를 줄 때마다 묻는다 */
object PushDesk {
    enum class Do { NOTHING, REGISTER, UPLOAD, FORGET }

    /**
     * [fid] = 구글이 이 프로젝트에서 이 폰에 준 번호 (아직 없으면 null), [whisper]·[death] = 설정의 스위치.
     * [asked] = 이번에 앱을 켜고 나서 구글에 등록을 물어봤는지. 번호가 있어도 켤 때마다 한 번은 묻는다 — 구글은 오래 안 켠 앱의 등록을 지운다
     */
    fun next(server: PushServer?, fid: String?, asked: Boolean, whisper: Boolean, death: Boolean): Do = when {
        server == null -> Do.NOTHING
        !whisper && !death -> if (server.mine != null) Do.FORGET else Do.NOTHING
        fid == null || !asked -> Do.REGISTER
        server.mine != PushServer.Mine(fid, whisper, death) -> Do.UPLOAD
        else -> Do.NOTHING
    }
}
