package kr.jamsuham.core.via

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.Tag
import com.viaversion.viabackwards.ViaBackwards
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.Protocol1_21_6To1_21_5
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.input.BooleanInput
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.input.NumberRangeInput
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.input.SingleOptionInput
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.input.TextInput
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.Widget
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.provider.ChestDialogViewProvider
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.provider.DialogViewProvider
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.storage.ChestDialogStorage
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.storage.RegistryAndTags
import com.viaversion.viaversion.api.Via
import com.viaversion.viaversion.api.connection.StorableObject
import com.viaversion.viaversion.api.connection.UserConnection
import com.viaversion.viaversion.api.minecraft.item.Item
import com.viaversion.viaversion.api.minecraft.item.StructuredItem
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper
import com.viaversion.viaversion.api.protocol.packet.State
import com.viaversion.viaversion.api.type.Types
import com.viaversion.viaversion.protocols.v1_21_4to1_21_5.packet.ClientboundPackets1_21_5
import com.viaversion.viaversion.protocols.v1_21_5to1_21_6.packet.ClientboundPackets1_21_6
import kr.jamsuham.core.tr
import kr.jamsuham.core.window.WindowDesk
import kr.jamsuham.core.window.WindowReader
import kr.jamsuham.core.window.WindowReading
import java.lang.reflect.Field

/**
 * ViaBackwards 의 상자 메뉴 다이얼로그(`ChestDialogViewProvider`)를 앱에 맞게 고친 것 (앱 2.8.3 / 클라우드 3.9.6).
 * - 열기 전에 본문의 누르는 글자를 버튼으로 ([DialogClicks])
 * - 서버가 같은 다이얼로그를 다시 보내면(도스온라인은 열려 있는 동안 0.45초마다 — 시계·실시간 순위) 새 창을 열지 않고 내용만 바꾼다.
 *   예전에는 그때마다 새 창이라 "서버 메뉴 열림" 줄이 쌓이고 보던 쪽이 첫 쪽으로 돌아갔다
 * - 큰 상자(54칸, 한 쪽에 45개)로 — ViaBackwards 는 27칸(한 쪽에 18개)이라 도스온라인 메뉴·상점이 쪽으로 나뉘어 버튼을 찾기 어려웠다
 * - 쪽 넘기기: ViaBackwards 5.13.2 는 둘째 쪽의 첫 칸을 누르면 아래 줄의 닫기 버튼까지 같이 눌리고(칸 번호에 쪽을 더한 뒤 견줌),
 *   쪽 수를 늘 2로 셌다(상자 칸 27 ÷ 18). 쪽 넘기기를 누른 칸 번호로 위젯도 눌렀다. → 칸은 여기서 나눈다. 앱은 왼쪽 클릭만 보내므로 마지막 쪽 다음은 첫 쪽.
 *   쪽 넘기기 칸은 한국어로 몇째 쪽인지 보여 준다
 * - 버튼 아이템에 설명 줄 ([getButton])
 * - 답 기다리기 화면의 "뒤로" 가 1초 뒤에 눌리게 ([waitingItems])
 * - 창을 게임처럼 그릴 정보를 버튼 목록과 함께 내보내고, 그 그림에서 누른 것을 누른다 (3.16.0 — [WindowReader]·[WindowDesk])
 */
internal class AppDialogViewProvider(protocol: Protocol1_21_6To1_21_5) : ChestDialogViewProvider(protocol) {

    /** 답 기다리기 화면이 시작된 때 (창마다) */
    private val waitingSince = java.util.Collections.synchronizedMap(java.util.WeakHashMap<ChestDialogStorage, Long>())

    /** 지금 띄운 다이얼로그와 그 원래 제목 (보여 주는 쪽이 제목 태그를 제자리에서 바꾸므로 사본), 본문의 누르기를 빼기 전에 읽어 둔 것 */
    private class Shown(val dialog: Dialog, val title: Tag?, val reading: WindowReading?) : StorableObject

    /** 이 연결의 창 번호와 누르기 */
    private class Desk : StorableObject {
        val desk = WindowDesk()
    }

    private fun desk(connection: UserConnection) = (connection.get(Desk::class.java) ?: Desk().also { connection.put(it) }).desk
    private fun hooks(connection: UserConnection) = connection.channel?.attr(ViaSetup.DIALOG_HOOKS)?.get()
    private fun now() = System.nanoTime() / 1_000_000

    /** 그리는 데 쓸 것을 읽는다. 읽다 잘못되어도 버튼 목록은 그대로 보여 준다 */
    private fun read(dialog: Dialog): WindowReading? = try {
        WindowReader.read(dialog)
    } catch (_: RuntimeException) {
        null
    }

    override fun openDialog(connection: UserConnection, dialog: Dialog) {
        val reading = read(dialog)
        DialogClicks.prepare(dialog)
        connection.put(Shown(dialog, dialog.title()?.copy(), reading))
        super.openDialog(connection, dialog)
    }

    /** 지금 띄운 것과 제목이 같으면 그 창의 내용만 바꾼다. 바꿨으면 true (아니면 부른 쪽이 [openDialog]) */
    fun refresh(connection: UserConnection, dialog: Dialog): Boolean {
        val field = DIALOG_FIELD ?: return false
        if (connection.protocolInfo.clientState != State.PLAY) return false
        val st = connection.get(ChestDialogStorage::class.java) ?: return false
        if (st.phase() != ChestDialogStorage.Phase.DIALOG_VIEW) return false
        val shown = connection.get(Shown::class.java) ?: return false
        if (shown.dialog !== st.dialog() || shown.title != dialog.title()) return false
        val reading = read(dialog)
        DialogClicks.prepare(dialog)
        merge(dialog)
        val before = st.dialog().widgets().size
        try {
            field.set(st, dialog)
        } catch (_: Exception) {
            return false
        }
        connection.put(Shown(dialog, dialog.title()?.copy(), reading))
        val count = dialog.widgets().size
        st.page = if (count == before) st.page.coerceIn(0, pages(count) - 1) else 0
        updateDialog(connection, dialog)
        if (reading == null) hooks(connection)?.window(null)
        else desk(connection).refresh(reading, now())?.let { hooks(connection)?.window(it) }
        return true
    }

    /** 다이얼로그 화면은 큰 상자(54칸)로 연다. 답 기다리기 화면은 ViaBackwards 그대로(27칸에 닫기 하나) */
    override fun openChestView(connection: UserConnection, storage: ChestDialogStorage, phase: ChestDialogStorage.Phase) {
        if (phase != ChestDialogStorage.Phase.DIALOG_VIEW) return super.openChestView(connection, storage, phase)
        storage.setPhase(connection, phase)
        val open = PacketWrapper.create(ClientboundPackets1_21_5.OPEN_SCREEN, connection)
        open.write(Types.VAR_INT, storage.containerId())
        open.write(Types.VAR_INT, MENU_9X6)
        open.write(Types.TRUSTED_TAG, handleTag(connection, storage.dialog().title()))
        open.send(Protocol1_21_6To1_21_5::class.java)
        updateDialog(connection, storage.dialog())
        val shown = connection.get(Shown::class.java)
        hooks(connection)?.window(if (shown?.reading != null && shown.dialog === storage.dialog()) desk(connection).open(shown.reading, now()) else null)
    }

    /** 그림에서 누른 것 (`ServerWindow` 의 id·rev 와 누르는 번호): "sent" | "changed"(창이 바뀌어 누르지 않음) | "closed" */
    fun press(connection: UserConnection, id: Int, rev: Int, k: Int): String {
        val st = connection.get(ChestDialogStorage::class.java)
        if (st == null || st.phase() != ChestDialogStorage.Phase.DIALOG_VIEW) return "closed"
        val found = desk(connection).find(id, rev, k, now())
        val target = found.target ?: return found.result
        val dialog = st.dialog()
        when (val w = target.widget) {
            is Dialog -> clickDialogButton(connection, w)
            is Button -> clickButton(connection, dialog.afterAction(), w)
            else -> target.spec?.let { clickButton(connection, dialog.afterAction(), DialogClicks.LoreButton(dialog, it.tag, it.lore)) }
        }
        pressed(connection, st)
        return found.result
    }

    /**
     * 누른 뒤: 창을 닫거나 다른 창을 열지 않았으면 다시 그린다 (게임 화면이 클릭한 대로 아이템을 옮겨 놓았을 수 있다).
     * 답 기다리기로 바뀌었으면 ViaBackwards 가 다음 틱부터 그 화면을 그린다 (여기서 바로 그리면 단추 글이 아직 없어 변환이 실패한다)
     */
    private fun pressed(connection: UserConnection, st: ChestDialogStorage) {
        if (connection.get(ChestDialogStorage::class.java) !== st) return
        if (st.phase() == ChestDialogStorage.Phase.DIALOG_VIEW) updateDialog(connection, st.dialog()) else hooks(connection)?.window(null)
    }

    /** ViaBackwards `getItems` 와 같은 배치를 54칸에: 위 다섯 줄에 위젯(넘치면 쪽), 아래 줄 첫 칸 = 닫기 등, 예·아니오, 끝 칸 = 쪽 넘기기 */
    override fun getItems(connection: UserConnection, storage: ChestDialogStorage, dialog: Dialog): Array<Item> {
        if (storage.phase() == ChestDialogStorage.Phase.WAITING_FOR_RESPONSE) return waitingItems(storage)
        if (storage.phase() != ChestDialogStorage.Phase.DIALOG_VIEW) return super.getItems(connection, storage, dialog)
        waitingSince.remove(storage)
        val items = StructuredItem.emptyArray(SIZE)
        val widgets = dialog.widgets()
        if (widgets.size > LAST_ROW) {
            val pages = pages(widgets.size)
            storage.page = storage.page.coerceIn(0, pages - 1)
            val begin = storage.page * LAST_ROW
            for (i in begin until minOf(begin + LAST_ROW, widgets.size)) items[i - begin] = getItem(connection, widgets[i])
            items[SIZE - 1] = pageItem(storage.page + 1, pages)
        } else {
            for (i in widgets.indices) items[i] = getItem(connection, widgets[i])
        }
        var yes = -1
        var no = -1
        var action = -1
        val y = dialog.yesButton()
        val n = dialog.noButton()
        if (y != null && n != null) {
            yes = if (widgets.isEmpty()) 11 else SIZE - 7
            no = if (widgets.isEmpty()) 15 else SIZE - 3
            items[yes] = createActionButtonItem(connection, y)
            items[no] = createActionButtonItem(connection, n)
        }
        dialog.actionButton()?.let {
            action = if (widgets.isEmpty()) 13 else SIZE - 9
            items[action] = createActionButtonItem(connection, it)
        }
        storage.setItems(items, yes, no, action)
        return items
    }

    /**
     * 답 기다리기 화면(누른 단추가 after_action wait_for_response): 가운데 닫기 하나 — 처음 1초는 누를 수 없고 "뒤로 (4)" … "뒤로" (게임과 같음).
     * ViaBackwards 5.13.2 는 이 화면의 시계를 1초마다 한 번 돌리면서 20번에 한 칸씩 넘겨서 "뒤로" 가 20초 뒤에야 눌렸고, 처음 1초는 글이 비어
     * "참나무 버튼" 으로 보였다 → 시각은 여기서 잰다 (다시 그리기는 ViaBackwards 가 1초마다 한다). 창이 54칸이라 나머지 칸은 비워서 보낸다
     */
    private fun waitingItems(storage: ChestDialogStorage): Array<Item> {
        val ms = waited(storage)
        val label = when {
            ms < 1_000 -> tr("서버의 답을 기다리는 중…", "Waiting for the server…")
            ms < 5_000 -> tr("뒤로 (${5 - ms / 1_000})", "Back (${5 - ms / 1_000})")
            else -> tr("뒤로", "Back")
        }
        val items = StructuredItem.emptyArray(SIZE)
        items[WAIT_SLOT] = createItem("minecraft:oak_button", CompoundTag().apply { putString("text", label); putBoolean("italic", false) })
        storage.setItems(items, -1, -1, WAIT_SLOT)
        return items
    }

    private fun waited(storage: ChestDialogStorage): Long {
        val now = System.currentTimeMillis()
        return now - (waitingSince.putIfAbsent(storage, now) ?: now)
    }

    private fun pageItem(page: Int, pages: Int): Item = createItem(
        "minecraft:arrow",
        CompoundTag().apply { putString("text", tr("다음 쪽 ▶ ($page/$pages)", "Next page ▶ ($page/$pages)")); putBoolean("italic", false) },
        CompoundTag().apply {
            putString("text", tr("누르면 다음 쪽 (마지막 쪽 다음은 첫 쪽)", "Tap for the next page (after the last comes the first)"))
            putBoolean("italic", false)
            putString("color", "gray")
        },
    )

    override fun clickDialog(connection: UserConnection, container: Int, slot: Int, mouse: Byte, mode: Int): Boolean {
        val st = connection.get(ChestDialogStorage::class.java)
        if (st != null && st.containerId() == container && st.phase() == ChestDialogStorage.Phase.WAITING_FOR_RESPONSE) {
            if (mode == 0 && slot == WAIT_SLOT && waited(st) >= 1_000) closeDialog(connection) else updateDialog(connection, st.dialog())
            return true
        }
        if (st == null || st.containerId() != container || st.phase() != ChestDialogStorage.Phase.DIALOG_VIEW) {
            return super.clickDialog(connection, container, slot, mouse, mode)
        }
        if (mode == 0 && slot in 0 until SIZE) {
            val widgets = st.dialog().widgets()
            val paged = widgets.size > LAST_ROW
            val pages = pages(widgets.size)
            st.page = if (paged) st.page.coerceIn(0, pages - 1) else 0
            when {
                paged && slot == SIZE - 1 -> st.page = if (mouse.toInt() == 1) (st.page - 1 + pages) % pages else (st.page + 1) % pages
                slot >= LAST_ROW || widgets.isEmpty() -> pressSpecial(connection, st, slot)
                else -> widgets.getOrNull(st.page * LAST_ROW + slot)?.let { pressWidget(connection, st, it, mouse.toInt()) }
            }
        }
        pressed(connection, st)
        return true
    }

    /** ViaBackwards `clickDialog` 의 위젯 누르기와 같다 */
    private fun pressWidget(connection: UserConnection, st: ChestDialogStorage, w: Widget, mouse: Int) {
        when (w) {
            is BooleanInput -> clickBooleanInput(w)
            is NumberRangeInput -> clickNumberRangeInput(w, mouse)
            is TextInput -> clickTextInput(connection, w)
            is SingleOptionInput -> clickSingleOptionInput(w, mouse)
            is Button -> clickButton(connection, st.dialog().afterAction(), w)
            is Dialog -> clickDialogButton(connection, w)
        }
    }

    /**
     * 주소 열기·복사 버튼: ViaBackwards 는 모루 창에 주소를 적어 보여 줬다(메뉴처럼 보임) → 앱·웹이 "링크 열기" 창으로 묻게 넘긴다.
     * 버튼 뒤의 일(창 닫기·답 기다리기)은 ViaBackwards 와 같다. 넘길 곳이 없거나 열 수 없는 주소면 예전처럼
     */
    override fun clickButton(connection: UserConnection, afterAction: Dialog.AfterAction, button: Button?) {
        val ce = button?.clickEvent()
        val action = ce?.getString("action")?.removePrefix("minecraft:")
        val value = when (action) {
            "open_url" -> ce.getString("url")?.trim()?.takeIf { it.length <= 2048 && URL.matches(it) }
            "copy_to_clipboard" -> ce.getString("value")?.takeIf { it.length <= 10_000 }
            else -> null
        }
        val hooks = hooks(connection)
        if (action == null || value == null || hooks == null) return super.clickButton(connection, afterAction, button)
        when (afterAction) {
            Dialog.AfterAction.CLOSE -> closeDialog(connection)
            Dialog.AfterAction.WAIT_FOR_RESPONSE -> connection.get(ChestDialogStorage::class.java)?.setPhase(null, ChestDialogStorage.Phase.WAITING_FOR_RESPONSE)
            else -> {}
        }
        hooks.action(action, value)
    }

    /** 버튼 아이템에 설명 줄을 붙인다 — ViaBackwards 는 위젯 버튼의 이름만 보여 줬다 (설명 tooltip 은 버림) */
    override fun getButton(connection: UserConnection, button: Button): Item {
        val label = handleTag(connection, button.label()?.copy())
        val lore: List<Tag> = when {
            button is DialogClicks.LoreButton -> button.lore.map { line ->
                CompoundTag().apply {
                    putString("text", line)
                    putBoolean("italic", false)
                    putString("color", "gray")
                }
            }
            button.tooltip() != null -> listOfNotNull(handleTag(connection, button.tooltip()?.copy()))
            else -> emptyList()
        }
        return if (lore.isEmpty()) createItem("minecraft:oak_button", label) else createItem("minecraft:oak_button", label, *lore.toTypedArray())
    }

    private fun pressSpecial(connection: UserConnection, st: ChestDialogStorage, slot: Int) {
        val d = st.dialog()
        when (slot) {
            st.confirmationYesIndex() -> d.yesButton()?.let { clickButton(connection, d.afterAction(), it) }
            st.confirmationNoIndex() -> d.noButton()?.let { clickButton(connection, d.afterAction(), it) }
            st.actionIndex() -> d.actionButton()?.let { clickButton(connection, d.afterAction(), it) }
        }
    }

    /** ViaBackwards `openDialog` 와 같이: 이어진 글 위젯을 하나로 */
    private fun merge(dialog: Dialog) {
        val ws = dialog.widgets()
        val texts = ArrayList<Tag?>()
        for (w in ArrayList(ws)) {
            if (w is TextWidget) {
                texts += w.label()
                ws.remove(w)
            } else if (texts.isNotEmpty()) {
                ws.add(ws.indexOf(w), MultiTextWidget(texts.toTypedArray()))
                texts.clear()
            }
        }
        if (texts.isNotEmpty()) ws.add(MultiTextWidget(texts.toTypedArray()))
    }

    companion object {
        private const val SIZE = 54
        /** 답 기다리기 화면의 닫기 칸 (ViaBackwards 와 같은 자리) */
        private const val WAIT_SLOT = 13
        /** 1.21.4 메뉴 종류 번호: generic_9x6 (큰 상자) */
        private const val MENU_9X6 = 5
        private const val LAST_ROW = SIZE - 9

        private val URL = Regex("^https?://[^\\s]+$", RegexOption.IGNORE_CASE)

        private fun pages(count: Int) = maxOf(1, (count + LAST_ROW - 1) / LAST_ROW)

        /** 창을 그대로 두고 다이얼로그만 바꿀 자리 (ViaBackwards 에는 바꾸는 방법이 없다) */
        private val DIALOG_FIELD: Field? = try {
            ChestDialogStorage::class.java.getDeclaredField("dialog").apply { isAccessible = true }
        } catch (_: Exception) {
            null
        }

        /** ViaBackwards 의 공급자와 다이얼로그 받기를 이것으로 바꾼다 (프로토콜이 모두 등록된 뒤에) */
        @Volatile
        private var installed = false

        /** 한 번만 바꿔 끼운다. 실패해도 접속은 막지 않는다 (ViaBackwards 그대로 — 다음 접속 때 다시 해 봄) */
        @Synchronized
        fun ensureInstalled() {
            if (installed) return
            installed = try {
                install()
            } catch (e: Throwable) {
                System.err.println("[jamsuham] 다이얼로그 처리를 바꾸지 못함: $e")
                false
            }
        }

        /** 1.21.6→1.21.5 프로토콜의 패킷 처리가 등록된 뒤에 부를 것 (`completeMappingDataLoading` 뒤) */
        private fun install(): Boolean {
            val protocol = Via.getManager().protocolManager.getProtocol(Protocol1_21_6To1_21_5::class.java) ?: return false
            Via.getManager().providers.use(DialogViewProvider::class.java, AppDialogViewProvider(protocol))
            protocol.replaceClientbound(ClientboundPackets1_21_6.SHOW_DIALOG) { wrapper ->
                wrapper.cancel()
                if (!ViaBackwards.getConfig().dialogsViaChests()) return@replaceClientbound
                val user = wrapper.user()
                val registry = user.get(RegistryAndTags::class.java)
                val holder = wrapper.passthrough(Types.TRUSTED_COMPOUND_TAG_HOLDER)
                try {
                    ServerDialogs.show(user, if (holder.isDirect) holder.value() else registry?.fromRegistry(holder.id()))
                } catch (e: Exception) {
                    throw ServerDialogs.Failure(e)
                }
            }
            return true
        }
    }
}
