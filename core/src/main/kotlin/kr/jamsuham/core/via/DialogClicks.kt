package kr.jamsuham.core.via

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.ListTag
import com.viaversion.nbt.tag.StringTag
import com.viaversion.nbt.tag.Tag
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.ItemWidget
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget
import kr.jamsuham.core.tr

/**
 * 다이얼로그 본문 글의 "누르는 글자"를 메뉴 창의 버튼으로 (앱 2.8.3 / 클라우드 3.9.6).
 *
 * 도스온라인 같은 서버는 다이얼로그 창 전체를 리소스팩 그림 글자로 그리고, 누르는 곳은 본문 글의 click_event 로만 둔다
 * (일반 버튼은 없고, 대부분 1.21.6 의 `custom` — 서버로 신호만 보냄). ViaBackwards 의 상자 메뉴는 본문을 아이템 설명으로만 보여 줘서
 * 누를 수 없고, 본문을 읽는 해석기(mcstructs)가 `custom`·`show_dialog` 를 몰라서 그런 다이얼로그는 빈 창이 됐다.
 * → 본문에서 누르는 글자를 모아(같은 동작은 한 번, 나온 차례) 그 본문 바로 뒤에 버튼으로 넣고, 본문에서는 누르기를 뺀다.
 * 그림 글자(개인 사용 영역 글자·전용 글꼴)가 든 본문은 읽을 수 있는 글만 남긴다 — 그림으로 보여 주기는 다음 단계.
 */
object DialogClicks {
    private const val MAX_BUTTONS = 200
    private const val MAX_NODES = 20_000
    private const val MAX_DEPTH = 48
    private const val MAX_TEXT = 200_000
    private const val LABEL_MAX = 48
    private const val TIP_MAX = 200
    private const val LORE_LINES = 12
    private const val LORE_MAX = 100
    /** 아이템 이름 태그를 그대로 쓸 수 있는 길이 (넘으면 읽을 수 있는 글만) */
    private const val NAME_MAX = 400
    private const val WRAP = 40
    private const val MAX_LINES = 40

    /** 버튼으로 만드는 동작 (change_page 는 다이얼로그에서 뜻이 없고, suggest_command 는 상자 메뉴에서 할 일이 없다) */
    private val ACTIONS = setOf("open_url", "run_command", "copy_to_clipboard", "show_dialog", "custom")

    /** 설명 앞의 "클릭 시, " — 버튼 이름·설명에는 군더더기 */
    private val CLICK_HINT = Regex("^클릭\\s*시\\s*,?\\s*")

    class Piece(val text: String, val click: CompoundTag?, val hover: Tag?, val font: Boolean, val index: Int)

    /** [tag] = 1.21.6 다이얼로그 버튼 모양, [lore] = 메뉴 아이템의 설명 줄, [named] = 글·설명에서 얻은 이름인지 (아니면 "버튼 3" 처럼 차례로 붙인 것) */
    class Spec(val tag: CompoundTag, val lore: List<String>, val named: Boolean)

    /** [contents] = 바꾼 본문 글 (null 이면 남길 글이 없음), [buttons] = 버튼 */
    class Rewrite(val contents: Tag?, val buttons: List<Spec>)

    /** 설명 줄이 붙은 버튼 — ViaBackwards 의 메뉴 버튼 아이템은 이름만 보여 줘서 설명은 [AppDialogViewProvider] 가 붙인다 */
    class LoreButton(dialog: Dialog, tag: CompoundTag, val lore: List<String>) : Button(dialog, tag)

    private class Walk {
        var nodes = 0
        var chars = 0
        var stop = false
        val out = ArrayList<Piece>()
    }

    /** 다이얼로그의 본문(글·아이템 설명)을 고치고 버튼을 넣는다. 두 번 불러도 같다 (고친 본문에는 누르기가 없음) */
    fun prepare(dialog: Dialog) {
        val ws = dialog.widgets()
        val budget = intArrayOf(MAX_BUTTONS)
        var i = 0
        while (i < ws.size) {
            val w = ws[i]
            var r: Rewrite? = null
            var replaced: com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.Widget? = null
            if (w is TextWidget) {
                r = rewrite(w.label(), budget)
                if (r != null) replaced = r.contents?.let { c ->
                    TextWidget(CompoundTag().apply { put("contents", c); putInt("width", w.width()) })
                }
            } else if (w is ItemWidget) {
                val d = w.description()
                if (d != null) r = rewrite(d.label(), budget)
                if (r != null && d != null) replaced = ItemWidget(CompoundTag().apply {
                    put("item", w.item())
                    r.contents?.let { c -> put("description", CompoundTag().apply { put("contents", c); putInt("width", d.width()) }) }
                    putBoolean("show_tooltip", w.showTooltip())
                    putInt("width", w.width())
                    putInt("height", w.height())
                })
            }
            if (r == null) {
                i++
                continue
            }
            val buttons = r.buttons.map { LoreButton(dialog, it.tag, it.lore) }
            if (replaced != null) {
                ws[i] = replaced
                ws.addAll(i + 1, buttons)
                i += 1 + buttons.size
            } else {
                ws.removeAt(i)
                ws.addAll(i, buttons)
                i += buttons.size
            }
        }
    }

    /** 다이얼로그 태그의 빈 글자 버튼 이름을 채운다 — 도스온라인의 닫기(exit_action)는 이름이 "" 라 이름 없는 버튼이 됐다 */
    fun fixLabels(tag: CompoundTag) {
        val exit = tag["exit_action"] as? CompoundTag ?: return
        val label = exit["label"]
        if (label == null || (label is StringTag && label.value.isBlank())) exit.put("label", StringTag(tr("닫기", "Close")))
    }

    /** 글 하나를 고친다. 누르는 글자도 그림 글자도 없으면 null (그대로 둠). [budget] = 남은 버튼 수 */
    fun rewrite(label: Tag?, budget: IntArray): Rewrite? {
        if (label == null) return null
        val w = Walk()
        walk(label, null, null, false, 0, w, emptyList())
        val clicky = w.out.any { it.click != null }
        val glyphy = w.out.any { it.font || hasPua(it.text) }
        if (!clicky && !glyphy && !w.stop) return null
        val buttons = specs(w.out, budget).values.toList()
        // 그림 글자 본문(또는 너무 커서 다 못 읽은 본문)은 읽을 수 있는 글만, 아니면 모양은 그대로 두고 누르기만 뺀다
        val contents: Tag? = if (glyphy || w.stop) readable(w.out)?.let { StringTag(it) } else strip(label.copy(), 0)
        return Rewrite(contents, buttons)
    }

    /** 글의 누르는 글자를 나온 차례대로: 동작 태그의 글 → 버튼 (창을 그대로 그리는 쪽도 같은 묶음을 쓴다 — `WindowReader`) */
    fun clicks(label: Tag, budget: IntArray): Map<String, Spec> {
        val w = Walk()
        walk(label, null, null, false, 0, w, emptyList())
        return specs(w.out, budget)
    }

    private fun specs(out: List<Piece>, budget: IntArray): Map<String, Spec> {
        val groups = LinkedHashMap<String, MutableList<Piece>>()
        val keys = java.util.IdentityHashMap<CompoundTag, String>() // 한 태그를 여러 조각이 물려받는다
        for (p in out) {
            val c = p.click ?: continue
            groups.getOrPut(keys.getOrPut(c) { c.toString() }) { ArrayList() } += p
        }
        val made = LinkedHashMap<String, Spec>()
        var n = 0
        for ((key, ps) in groups) {
            if (budget[0] <= 0) break
            made[key] = button(ps, ++n) ?: continue
            budget[0]--
        }
        return made
    }

    /** 글 조각을 차례대로 (스타일은 부모에서 물려받음 — 목록 [a, b, c] 는 a 의 extra 에 b, c 를 붙인 것과 같다) */
    private fun walk(t: Tag?, click: CompoundTag?, hover: Tag?, font: Boolean, depth: Int, w: Walk, after: List<Tag>) {
        if (t == null || w.stop) return
        if (++w.nodes > MAX_NODES || depth > MAX_DEPTH) {
            w.stop = true
            return
        }
        when (t) {
            is StringTag -> {
                add(t.value, click, hover, font, w)
                for (s in after) walk(s, click, hover, font, depth + 1, w, emptyList())
            }
            is ListTag<*> -> {
                val items = t.value
                if (items.isNotEmpty()) walk(items[0], click, hover, font, depth + 1, w, items.subList(1, items.size) + after)
            }
            is CompoundTag -> {
                unwrap(t)?.let { return walk(it, click, hover, font, depth + 1, w, after) }
                val c = ((t["click_event"] ?: t["clickEvent"]) as? CompoundTag)?.takeIf { it["action"] is StringTag } ?: click
                val h = t["hover_event"] ?: t["hoverEvent"] ?: hover
                val f = font || (t["font"] as? StringTag)?.value.let { it != null && it != "minecraft:default" && it != "default" }
                val text = (t["text"] as? StringTag)?.value
                    ?: (t["fallback"] as? StringTag)?.value
                    ?: (t["translate"] as? StringTag)?.value
                    ?: (t["keybind"] as? StringTag)?.value
                    ?: ""
                add(text, c, h, f, w)
                (t["extra"] as? ListTag<*>)?.value?.forEach { walk(it, c, h, f, depth + 1, w, emptyList()) }
                for (s in after) walk(s, c, h, f, depth + 1, w, emptyList())
            }
            else -> {}
        }
    }

    /** NBT 목록은 한 종류만 담는다 → 1.21.5+ 서버는 섞인 목록에서 묶음이 아닌 것(줄바꿈 글 등)을 `{"": 값}` 으로 싼다. 그 속의 것, 싼 것이 아니면 null */
    fun unwrap(t: CompoundTag): Tag? = if (t.size() == 1) t[""] else null

    private fun add(text: String, click: CompoundTag?, hover: Tag?, font: Boolean, w: Walk) {
        if (text.isEmpty() && click == null) return
        w.chars += text.length
        if (w.chars > MAX_TEXT) {
            w.stop = true
            return
        }
        w.out += Piece(text, click, hover, font, w.out.size)
    }

    private fun isPua(cp: Int) = cp in 0xE000..0xF8FF || cp in 0xF0000..0x10FFFF

    private fun hasPua(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            if (isPua(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /** 그림 글자(개인 사용 영역)와 제어 문자는 띄어쓰기 하나로 — 그림 사이에 놓인 두 글이 붙지 않게 */
    private fun clean(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        var gap = false
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '\n'.code) {
                sb.append('\n')
                gap = false
            } else if (isPua(cp) || cp < 0x20 || cp == 0x7F || cp == 0xA7) {
                if (!gap) sb.append(' ')
                gap = true
            } else {
                sb.appendCodePoint(cp)
                gap = false
            }
        }
        return sb.toString()
    }

    private fun oneLine(s: String) = s.replace('\n', ' ').trim().replace(Regex(" {2,}"), " ")

    private fun cut(s: String, max: Int) = if (s.length <= max) s else s.take(max - 1).trimEnd() + "…"

    private fun readable(ps: List<Piece>): String? {
        val all = StringBuilder()
        for (p in ps) all.append(clean(p.text))
        val lines = ArrayList<String>()
        for (raw in all.split('\n')) {
            val line = raw.trim().replace(Regex(" {2,}"), " ")
            if (line.isNotEmpty()) wrap(line, lines)
            if (lines.size >= MAX_LINES) break
        }
        if (lines.isEmpty()) return null
        return lines.take(MAX_LINES).joinToString("\n")
    }

    private fun wrap(line: String, out: MutableList<String>) {
        val cur = StringBuilder()
        for (word in line.split(' ')) {
            var wd = word
            while (wd.length > WRAP) {
                if (cur.isNotEmpty()) {
                    out += cur.toString()
                    cur.clear()
                }
                out += wd.take(WRAP)
                wd = wd.drop(WRAP)
            }
            if (wd.isEmpty()) continue
            if (cur.isNotEmpty() && cur.length + 1 + wd.length > WRAP) {
                out += cur.toString()
                cur.clear()
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(wd)
        }
        if (cur.isNotEmpty()) out += cur.toString()
    }

    /**
     * 보이는 글이 짧거나(✕·> 같은 그림 대신 글자) 없으면 마우스를 올렸을 때의 것을 이름으로: 설명 글이면 첫 줄(나머지는 설명 줄),
     * 아이템(도스온라인 잠수 상점의 상품)이면 그 아이템 이름(그림 글자 그대로 — 화면이 그린다)과 설명 줄
     */
    private fun button(ps: List<Piece>, n: Int): Spec? {
        val click = ps[0].click ?: return null
        val action = (click["action"] as? StringTag)?.value?.removePrefix("minecraft:") ?: return null
        if (action !in ACTIONS) return null
        // 같은 동작의 조각이라도 사이에 다른 조각(그림 간격 등)이 있었으면 띄운다
        val sb = StringBuilder()
        for ((k, p) in ps.withIndex()) {
            if (k > 0 && p.index != ps[k - 1].index + 1) sb.append(' ')
            sb.append(clean(p.text))
        }
        val visible = oneLine(sb.toString())
        val hv = hoverOf(ps.firstNotNullOfOrNull { it.hover })
        val name = hv.name?.let { nameOf(it) }
        val label: Tag
        val lore: List<String>
        var named = true
        when {
            visible.codePointCount(0, visible.length) >= 2 || (visible.isNotEmpty() && hv.name == null && hv.lines.isEmpty()) -> {
                label = StringTag(cut(visible, LABEL_MAX))
                lore = hv.lines
            }
            name != null -> {
                // 그림 글자뿐인 이름(칭호 교환서)은 그림을 못 그리는 화면에서 빈칸이 되니 설명 끝줄(아이템 소개)을 뒤에 붙인다
                val desc = hv.lines.lastOrNull()
                label = if (name.readable || desc == null) name.tag
                else CompoundTag().apply {
                    putString("text", "")
                    // NBT 목록은 한 종류만 — 둘 다 묶음(CompoundTag)으로
                    put("extra", ListTag(CompoundTag::class.java).apply {
                        add(asCompound(name.tag))
                        add(CompoundTag().apply { putString("text", " " + cut(desc, LABEL_MAX)) })
                    })
                }
                lore = hv.lines
            }
            hv.lines.isNotEmpty() -> {
                label = StringTag(cut(hv.lines[0], LABEL_MAX))
                lore = hv.lines.drop(1)
            }
            else -> {
                label = StringTag(cut(fallback(action, click, n), LABEL_MAX))
                lore = emptyList()
                named = false
            }
        }
        val lines = lore.take(LORE_LINES).map { cut(it, LORE_MAX) }
        val tip = cut(lines.joinToString(" / "), TIP_MAX)
        val tag = CompoundTag().apply {
            put("label", label)
            if (tip.isNotEmpty()) put("tooltip", StringTag(tip))
            put("action", click.copy().apply { put("type", remove("action")) })
        }
        return Spec(tag, lines, named)
    }

    /** 마우스를 올렸을 때: [name] = 아이템 이름 태그(아이템일 때), [lines] = 읽을 수 있는 줄 ("클릭 시, " 뺌) */
    private class Hover(val name: Tag?, val lines: List<String>)

    private fun hoverOf(h: Tag?): Hover {
        val hc = h as? CompoundTag ?: return Hover(null, emptyList())
        return when ((hc["action"] as? StringTag)?.value?.removePrefix("minecraft:")) {
            "show_text" -> Hover(null, textLines(hc["value"] ?: hc["contents"]))
            "show_item" -> {
                // 1.21.5+ 는 아이템이 hover_event 안에 바로, 그 전 모양은 contents 안에
                val item = hc["contents"] as? CompoundTag ?: hc
                val comps = item["components"] as? CompoundTag
                val name = comps?.let { it["minecraft:custom_name"] ?: it["custom_name"] ?: it["minecraft:item_name"] ?: it["item_name"] }
                val lore = (comps?.let { it["minecraft:lore"] ?: it["lore"] } as? ListTag<*>)?.value.orEmpty()
                Hover(name, lore.take(LORE_LINES * 2).flatMap { textLines(it) })
            }
            else -> Hover(null, emptyList())
        }
    }

    private fun asCompound(t: Tag): CompoundTag = when (t) {
        is CompoundTag -> t
        is StringTag -> CompoundTag().apply { putString("text", t.value) }
        else -> CompoundTag().apply {
            putString("text", "")
            put("extra", t)
        }
    }

    /** 글 태그의 읽을 수 있는 글 한 줄 (그림 글자는 띄어쓰기) — 시험·기록용 */
    fun plain(t: Tag?): String {
        val w = Walk()
        walk(t, null, null, false, 0, w, emptyList())
        return oneLine(w.out.joinToString("") { clean(it.text) })
    }

    private fun textLines(t: Tag?): List<String> {
        val w = Walk()
        walk(t, null, null, false, 0, w, emptyList())
        return w.out.joinToString("") { clean(it.text) }.split('\n').map { oneLine(it).replace(CLICK_HINT, "") }.filter { it.isNotEmpty() }
    }

    /**
     * 아이템 이름을 버튼 이름으로: 그 태그 그대로(색·그림 글자 — 화면이 그린다, [Name.readable] = 그림 말고 읽을 글도 있음).
     * 너무 크면 읽을 수 있는 글만. 아무것도 없으면 null
     */
    private class Name(val tag: Tag, val readable: Boolean)

    private fun nameOf(t: Tag): Name? {
        val w = Walk()
        walk(t, null, null, false, 0, w, emptyList())
        val text = oneLine(w.out.joinToString("") { clean(it.text) })
        val glyph = w.out.any { hasPua(it.text) || (it.font && it.text.isNotBlank()) }
        if (w.stop || w.out.sumOf { it.text.length } > NAME_MAX) return text.takeIf { it.isNotEmpty() }?.let { Name(StringTag(cut(it, LABEL_MAX)), true) }
        if (text.isEmpty() && !glyph) return null
        return Name(strip(t.copy(), 0), text.isNotEmpty())
    }

    private fun fallback(action: String, click: CompoundTag, n: Int): String = when (action) {
        "open_url" -> (click["url"] as? StringTag)?.value ?: tr("주소 열기", "Open link")
        "run_command" -> (click["command"] as? StringTag)?.value ?: tr("버튼 $n", "Button $n")
        "copy_to_clipboard" -> tr("복사", "Copy")
        "show_dialog" -> tr("창 열기", "Open")
        else -> tr("버튼 $n", "Button $n")
    }

    /** 글 모양은 그대로 두고 누르기만 뺀다 (설명은 남김) */
    private fun strip(t: Tag, depth: Int): Tag {
        if (depth > MAX_DEPTH) return t
        when (t) {
            is CompoundTag -> {
                t.remove("click_event")
                t.remove("clickEvent")
                (t["extra"] as? ListTag<*>)?.value?.forEach { strip(it, depth + 1) }
            }
            is ListTag<*> -> t.value.forEach { strip(it, depth + 1) }
            else -> {}
        }
        return t
    }
}
