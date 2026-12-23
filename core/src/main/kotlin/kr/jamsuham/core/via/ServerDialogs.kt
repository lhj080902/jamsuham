package kr.jamsuham.core.via

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.ListTag
import com.viaversion.nbt.tag.StringTag
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.provider.DialogViewProvider
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.storage.RegistryAndTags
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.storage.ServerLinks
import com.viaversion.viaversion.api.Via
import com.viaversion.viaversion.api.connection.UserConnection
import kr.jamsuham.core.tr

/**
 * 1.21.6+ 서버의 "서버 메뉴" — 게임에서는 빠른 동작 키(`#minecraft:quick_actions`)와 일시 정지 화면의 버튼
 * (`#minecraft:pause_screen_additions`)으로 여는 다이얼로그다. 앱은 1.21.4 로 말해서 그 키·버튼이 없으므로 앱·웹의 버튼으로 연다.
 *
 * 다이얼로그 자체는 ViaBackwards 가 받아 두고(`RegistryAndTags`) 보여 주는 것도 ViaBackwards 의 공급자(`DialogViewProvider` —
 * 기본은 상자 메뉴로 흉내 내는 `ChestDialogViewProvider`)가 한다 → 서버가 띄우는 다이얼로그와 똑같이 메뉴 창으로 열린다.
 * 모두 그 연결의 네티 스레드에서 부를 것.
 */
object ServerDialogs {
    private val TAGS = listOf("quick_actions", "pause_screen_additions")

    /** 두 태그에 든 다이얼로그 (같은 것은 한 번). 1.21.6 이전 서버이거나 서버가 태그를 보내지 않았으면 빈 목록 */
    fun list(user: UserConnection): List<CompoundTag> {
        val registry = user.get(RegistryAndTags::class.java) ?: return emptyList()
        val out = ArrayList<CompoundTag>()
        for (tag in TAGS) {
            // 서버가 다이얼로그 태그를 하나도 보내지 않았으면 ViaBackwards 의 태그 표가 null 이라 NullPointerException 이 난다
            val dialogs = try {
                registry.fromRegistryKey(tag)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            for (d in dialogs) if (d != null && out.none { it === d }) out += d
        }
        return out
    }

    /** 하나면 그것을, 여럿이면 [title] 목록 다이얼로그를 연다. 열 것이 없으면 false */
    fun open(user: UserConnection, title: String): Boolean {
        val dialogs = list(user)
        if (dialogs.isEmpty()) return false
        val registry = user.get(RegistryAndTags::class.java) ?: return false
        val provider = Via.getManager().providers.get(DialogViewProvider::class.java) ?: return false
        // 보여 주는 쪽이 글자를 제자리에서 바꾸므로(번역 키 등) 받아 둔 원본은 그대로 두고 사본을 넘긴다
        val tag = if (dialogs.size == 1) dialogs[0].copy() else CompoundTag().apply {
            putString("type", "minecraft:dialog_list")
            put("title", StringTag(title))
            putInt("columns", 1)
            put("dialogs", ListTag(CompoundTag::class.java).apply { for (d in dialogs) add(d.copy()) })
        }
        provider.openDialog(user, Dialog(registry, user.get(ServerLinks::class.java), tag))
        return true
    }
    /** ViaBackwards 의 다이얼로그 → 메뉴 창 코드 (1.21.6 → 1.21.5) */
    private const val DIALOG_CODE = "com.viaversion.viabackwards.protocol.v1_21_6to1_21_5."
    private val DIALOG_PARTS = listOf("data.", "provider.", "storage.")

    /** 버전 변환 오류가 다이얼로그를 메뉴 창으로 바꾸다 난 것인지 (원인 사슬의 스택에 그 코드가 있는지) */
    fun isFailure(t: Throwable): Boolean {
        var c: Throwable? = t
        var depth = 0
        while (c != null && depth++ < 8) {
            if (c.stackTrace.any { f -> DIALOG_PARTS.any { f.className.startsWith(DIALOG_CODE + it) } }) return true
            c = c.cause
        }
        return false
    }

    /** 채팅에 남길 안내: 맨 안쪽 원인의 종류와 글 (길면 자름 — ViaBackwards 는 다이얼로그 전체를 글에 넣기도 한다) */
    fun failureNote(t: Throwable): String {
        var c = t
        var depth = 0
        while (c.cause != null && c.cause !== c && depth++ < 8) c = c.cause!!
        val msg = c.message?.replace('\n', ' ')?.trim().orEmpty()
        val text = c.javaClass.simpleName + if (msg.isEmpty()) "" else ": $msg"
        val reason = if (text.length > 300) text.take(300) + "…" else text
        return tr("서버가 보낸 창(다이얼로그)을 열지 못했습니다: ", "Couldn't open a window (dialog) from the server: ") + reason
    }
}
