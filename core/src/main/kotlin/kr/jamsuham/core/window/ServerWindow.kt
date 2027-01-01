package kr.jamsuham.core.window

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.Widget
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.via.DialogClicks

/** 글 조각. [style] = [ServerWindow.styles] 의 차례 */
data class WindowPiece(val text: String, val style: Int)

/**
 * 글 모양. [font] null = 기본 글꼴, [color] null = 흰색(0xRRGGBB), [shadow] 그림자 색(0xAARRGGBB, null = 글자 색의 1/4).
 * [press] 누르는 번호, [hover] 설명([ServerWindow.hovers]의 차례) — 없으면 -1
 */
data class WindowStyle(
    val font: String? = null,
    val color: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val shadow: Int? = null,
    val press: Int = -1,
    val hover: Int = -1,
)

/** 본문 글 하나: 폭(칸)과 줄 (줄바꿈 글자로 나눈 것 — 폭에 맞춰 접는 것은 글자 폭을 아는 화면이 한다) */
data class WindowBody(val width: Int, val lines: List<List<WindowPiece>>)

/** 다이얼로그의 진짜 단추 */
data class WindowButton(val label: ChatText, val width: Int, val press: Int, val hover: Int)

/**
 * 서버 창(1.21.6+ 다이얼로그)을 게임처럼 그리는 데 드는 것 (3.16.0 / 앱 2.14.0). 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md.
 * 누르면 나가는 값은 여기에 없다 — 화면은 [id]·[rev]·누르는 번호만 돌려보내고 엔진이 지금 창에서 같은 것을 찾는다 ([WindowDesk]).
 * [id] 창을 열 때마다 새 번호, [rev] 보이는 것이나 누르는 곳이 달라질 때마다 +1. [hovers] = 설명마다 줄들.
 * [why] 그릴 수 없는 까닭: "input" 입력칸이 있음, "big" 너무 큼, "empty" 본문 없이 단추만 있음 (그때는 내용이 비어 있고 화면은 버튼 목록을 보여 준다 — "empty" 면 까닭을 적지 않고)
 */
data class ServerWindow(
    val id: Int,
    val rev: Int,
    val title: ChatText,
    val body: List<WindowBody>,
    val styles: List<WindowStyle>,
    val hovers: List<List<List<WindowPiece>>>,
    val buttons: List<WindowButton>,
    val columns: Int,
    val exit: WindowButton?,
    val canClose: Boolean,
    val why: String? = null,
)

/** 누르는 곳 하나: ViaBackwards 의 단추·자식 창([widget]), 또는 본문의 누르는 글자([spec]) */
class WindowTarget(val widget: Widget?, val spec: DialogClicks.Spec?) {
    /** 누르면 나가는 것 (자식 창이면 null) */
    val action: CompoundTag? get() = spec?.let { it.tag["action"] as? CompoundTag } ?: (widget as? Button)?.clickEvent()

    /** 사람이 보는 것: 이름과 설명. 차례로 붙인 이름("버튼 3")은 넣지 않는다 */
    val looks: List<Any?> get() = when {
        spec != null -> if (spec.named) listOf(spec.tag["label"]) + spec.lore else emptyList()
        widget is Button -> listOf(widget.label(), widget.tooltip())
        widget is Dialog -> listOf(widget.externalTitle() ?: widget.title())
        else -> emptyList()
    }
}

/** 창 하나를 읽은 것. [window] 의 id·rev 는 [WindowDesk] 가 붙인다, [targets] 의 차례 = 누르는 번호 */
class WindowReading(val window: ServerWindow, val targets: List<WindowTarget>)
