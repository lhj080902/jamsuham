package kr.jamsuham.core.window

import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.ListTag
import com.viaversion.nbt.tag.NumberTag
import com.viaversion.nbt.tag.StringTag
import com.viaversion.nbt.tag.Tag
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.ItemWidget
import com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.text.ItemNames
import kr.jamsuham.core.text.Translations
import kr.jamsuham.core.via.DialogClicks
import java.util.IdentityHashMap

/**
 * ViaBackwards 의 [Dialog] → [ServerWindow]. `DialogClicks.prepare` 가 본문에서 누르기를 빼기 **전에** 부를 것.
 * 글을 펼치는 차례는 `DialogClicks` 와 같다(목록의 첫 조각이 나머지의 부모). 서버가 보낸 것이라 모든 것에 한도가 있다 — 넘으면 그리지 않는다.
 */
object WindowReader {
    private const val MAX_NODES = 20_000
    private const val MAX_DEPTH = 48
    private const val MAX_CHARS = 20_000
    private const val MAX_LINES = 200
    private const val MAX_STYLES = 2_000
    private const val MAX_PRESS = 200
    private const val MAX_HOVERS = 200
    private const val HOVER_CHARS = 2_000

    private val COLORS = mapOf(
        "black" to 0x000000, "dark_blue" to 0x0000AA, "dark_green" to 0x00AA00, "dark_aqua" to 0x00AAAA,
        "dark_red" to 0xAA0000, "dark_purple" to 0xAA00AA, "gold" to 0xFFAA00, "gray" to 0xAAAAAA,
        "dark_gray" to 0x555555, "blue" to 0x5555FF, "green" to 0x55FF55, "aqua" to 0x55FFFF,
        "red" to 0xFF5555, "light_purple" to 0xFF55FF, "yellow" to 0xFFFF55, "white" to 0xFFFFFF,
    )
    /** § 색 코드 (0~f = 위의 차례) */
    private val CODES = "0123456789abcdef".toList().zip(COLORS.values).toMap()
    private val ARGUMENT = Regex("%(?:(\\d+)\\$)?([sd%])")

    private class TooBig : RuntimeException(null, null, false, false)

    /** 물려받는 모양. [click]·[hover] 는 서버가 보낸 태그 그대로 */
    private data class Look(
        val font: String? = null, val color: Int? = null, val bold: Boolean = false, val italic: Boolean = false,
        val underline: Boolean = false, val strike: Boolean = false, val shadow: Int? = null, val click: CompoundTag? = null, val hover: Tag? = null,
    )

    fun read(dialog: Dialog): WindowReading {
        val title = ChatText.fromTag(dialog.title())
        fun none(why: String) = WindowReading(ServerWindow(0, 0, title, emptyList(), emptyList(), emptyList(), emptyList(), 1, null, dialog.canCloseWithEscape(), why), emptyList())
        return try {
            val r = Read(dialog, title).run() ?: return none("input")
            // 단추만 있는 창(서버 메뉴의 목록 등)은 그리면 까만 빈 화면이다
            if (r.window.body.all { b -> b.lines.all { l -> l.all { it.text.isBlank() } } }) none("empty") else r
        } catch (_: TooBig) {
            none("big")
        }
    }

    private class Read(private val dialog: Dialog, private val title: ChatText) {
        private var nodes = 0
        private var chars = 0
        private val styles = LinkedHashMap<WindowStyle, Int>()
        private val hovers = ArrayList<List<List<WindowPiece>>>()
        private val hoverOf = HashMap<String, Int>()
        private val targets = ArrayList<WindowTarget>()
        private val budget = intArrayOf(MAX_PRESS + 1)

        /** 입력칸이 있으면 null */
        fun run(): WindowReading? {
            val body = ArrayList<WindowBody>()
            val buttons = ArrayList<WindowButton>()
            for (w in ArrayList(dialog.widgets())) {
                when (w) {
                    is TextWidget -> body += WindowBody(w.width(), text(w.label()))
                    is ItemWidget -> body += item(w)
                    is Button -> buttons += button(w)
                    is Dialog -> buttons += WindowButton(ChatText.fromTag(w.externalTitle() ?: w.title()), dialog.buttonWidth(), press(WindowTarget(w, null)), -1)
                    else -> return null
                }
            }
            val yes = dialog.yesButton()
            val no = dialog.noButton()
            val ask = yes != null && no != null
            if (ask) {
                buttons += button(yes)
                buttons += button(no)
            }
            val exit = dialog.actionButton()?.let { button(it) }
            return WindowReading(
                ServerWindow(0, 0, title, body, styles.keys.toList(), hovers, buttons, if (ask) 2 else dialog.columns().coerceIn(1, 64), exit, dialog.canCloseWithEscape()),
                targets,
            )
        }

        private fun press(t: WindowTarget): Int {
            if (targets.size >= MAX_PRESS) throw TooBig()
            targets += t
            return targets.size - 1
        }

        private fun button(b: Button) = WindowButton(ChatText.fromTag(b.label()), b.width(), press(WindowTarget(b, null)), b.tooltip()?.let { t -> hover("t$t") { lines(t, Look()) } } ?: -1)

        /** 아이템 본문: 그림은 없이 이름과 설명을 글로 */
        private fun item(w: ItemWidget): WindowBody {
            val d = w.description()
            val lines = ArrayList(name(w.item())?.let { Lines().apply { walk(it.first, it.second, 0, this, emptyList()) }.done() } ?: emptyList())
            if (d != null) lines += text(d.label())
            if (lines.size > MAX_LINES) throw TooBig()
            return WindowBody(d?.width() ?: 200, lines)
        }

        /** 본문 글: 누르는 글자를 `DialogClicks` 와 같이 묶어(같은 동작은 한 번호) 번호를 붙인다 */
        private fun text(label: Tag?): List<List<WindowPiece>> {
            if (label == null) return emptyList()
            val numbers = HashMap<String, Int>()
            for ((key, spec) in DialogClicks.clicks(label, budget)) numbers[key] = press(WindowTarget(null, spec))
            return Lines(numbers).apply { walk(label, Look(), 0, this, emptyList()) }.done()
        }

        /** 줄들을 모은다. [numbers] = 동작 태그의 글 → 누르는 번호 (null = 설명 안이라 누르는 것도 설명도 없음), [room] = 더 받을 글자 수 */
        private inner class Lines(private val numbers: Map<String, Int>? = null, private var room: Int = Int.MAX_VALUE) {
            private val out = ArrayList<List<WindowPiece>>()
            private var line = ArrayList<WindowPiece>()
            private val sb = StringBuilder()
            private var style = -1
            private val pressOf = IdentityHashMap<Tag, Int>()
            private val hoverOf = IdentityHashMap<Tag, Int>()

            private fun flush() {
                if (sb.isNotEmpty()) line += WindowPiece(sb.toString(), style)
                sb.setLength(0)
            }

            private fun styleOf(l: Look): Int {
                val press = if (numbers == null || l.click == null) -1 else pressOf.getOrPut(l.click) { numbers[l.click.toString()] ?: -1 }
                val hover = if (numbers == null || l.hover == null) -1 else hoverOf.getOrPut(l.hover) { hover(l.hover) }
                val s = WindowStyle(l.font, l.color, l.bold, l.italic, l.underline, l.strike, l.shadow, press, hover)
                return styles[s] ?: styles.size.also { if (it >= MAX_STYLES) throw TooBig(); styles[s] = it }
            }

            /** 글 하나. § 색 코드는 게임처럼: 색은 꾸밈을 풀고, §r 은 이 조각의 모양으로 */
            fun add(text: String, base: Look) {
                if (text.isEmpty() || room <= 0) return
                var look = base
                var s = styleOf(look)
                var i = 0
                while (i < text.length && room > 0) {
                    val ch = text[i]
                    if (ch == '§') {
                        if (i + 1 >= text.length) break
                        val code = text[i + 1].lowercaseChar()
                        look = CODES[code]?.let { look.copy(color = it, bold = false, italic = false, underline = false, strike = false) } ?: when (code) {
                            'l' -> look.copy(bold = true)
                            'm' -> look.copy(strike = true)
                            'n' -> look.copy(underline = true)
                            'o' -> look.copy(italic = true)
                            'r' -> base
                            else -> look
                        }
                        s = styleOf(look)
                        i += 2
                        continue
                    }
                    if (++chars > MAX_CHARS) throw TooBig()
                    room--
                    if (ch == '\n') {
                        flush()
                        out += line
                        line = ArrayList()
                        if (out.size >= MAX_LINES) throw TooBig()
                    } else {
                        if (s != style) {
                            flush()
                            style = s
                        }
                        sb.append(ch)
                    }
                    i++
                }
            }

            fun done(): List<List<WindowPiece>> {
                flush()
                // 글이 하나도 없으면 줄도 없다. 줄바꿈으로 끝나면 빈 줄이 하나 남는다 (게임과 같음)
                if (out.isEmpty() && line.isEmpty()) return emptyList()
                return out + listOf(line)
            }
        }

        private fun lines(t: Tag, look: Look, room: Int = HOVER_CHARS) = Lines(room = room).apply { walk(t, look, 0, this, emptyList()) }.done()

        /** 글 조각을 차례대로. [after] = 이 조각의 모양을 물려받을 뒤따르는 조각들 */
        private fun walk(t: Tag?, look: Look, depth: Int, to: Lines, after: List<Tag>) {
            if (t == null) return
            if (++nodes > MAX_NODES || depth > MAX_DEPTH) throw TooBig()
            when (t) {
                is StringTag -> {
                    to.add(t.value, look)
                    for (s in after) walk(s, look, depth + 1, to, emptyList())
                }
                is NumberTag -> to.add(t.value.toString(), look)
                is ListTag<*> -> if (t.value.isNotEmpty()) walk(t.value[0], look, depth + 1, to, t.value.subList(1, t.value.size) + after)
                is CompoundTag -> {
                    DialogClicks.unwrap(t)?.let { return walk(it, look, depth + 1, to, after) }
                    val l = look(t, look)
                    fun str(key: String) = (t[key] as? StringTag)?.value
                    val own = str("text")
                    when {
                        own != null -> to.add(own, l)
                        str("translate") != null -> translate(str("translate")!!, str("fallback"), (t["with"] as? ListTag<*>)?.value.orEmpty(), l, depth, to)
                        else -> to.add(str("keybind") ?: str("selector") ?: "", l)
                    }
                    (t["extra"] as? ListTag<*>)?.value?.forEach { walk(it, l, depth + 1, to, emptyList()) }
                    for (s in after) walk(s, l, depth + 1, to, emptyList())
                }
                else -> {}
            }
        }

        private fun translate(key: String, fallback: String?, args: List<Tag>, l: Look, depth: Int, to: Lines) {
            val pattern = Translations.get(key) ?: fallback ?: key
            var next = 0
            var last = 0
            for (m in ARGUMENT.findAll(pattern)) {
                to.add(pattern.substring(last, m.range.first), l)
                last = m.range.last + 1
                if (m.groupValues[2] == "%") to.add("%", l)
                else walk(args.getOrNull(m.groupValues[1].toIntOrNull()?.minus(1) ?: next++), l, depth + 1, to, emptyList())
            }
            to.add(pattern.substring(last), l)
        }

        private fun look(t: CompoundTag, parent: Look): Look {
            fun flag(key: String, was: Boolean) = when (val v = t[key]) {
                is NumberTag -> v.asInt() != 0
                is StringTag -> v.value == "true"
                else -> was
            }
            return Look(
                font = (t["font"] as? StringTag)?.value?.let { f -> if (':' in f) f else "minecraft:$f" }?.let { f -> f.takeIf { it != "minecraft:default" } } ?: if (t["font"] is StringTag) null else parent.font,
                color = (t["color"] as? StringTag)?.value?.let { color(it) } ?: parent.color,
                bold = flag("bold", parent.bold),
                italic = flag("italic", parent.italic),
                underline = flag("underlined", parent.underline),
                strike = flag("strikethrough", parent.strike),
                shadow = shadow(t["shadow_color"]) ?: parent.shadow,
                click = ((t["click_event"] ?: t["clickEvent"]) as? CompoundTag)?.takeIf { it["action"] is StringTag } ?: parent.click,
                hover = t["hover_event"] ?: t["hoverEvent"] ?: parent.hover,
            )
        }

        private fun color(s: String): Int? = COLORS[s] ?: if (s.startsWith("#") && s.length in 2..7) s.substring(1).toIntOrNull(16) else null

        /** 정수(0xAARRGGBB) 또는 0~1 의 네 수 [빨강, 초록, 파랑, 진하기] */
        private fun shadow(t: Tag?): Int? {
            if (t is NumberTag) return t.asInt()
            val v = (t as? ListTag<*>)?.value?.map { (it as? NumberTag ?: return null).asFloat() } ?: return null
            if (v.size != 4) return null
            fun b(f: Float) = Math.floor(f * 255.0).toInt() and 0xFF
            return (b(v[3]) shl 24) or (b(v[0]) shl 16) or (b(v[1]) shl 8) or b(v[2])
        }

        /** 설명의 번호 (같은 것은 한 번, [MAX_HOVERS] 개까지 — 넘으면 -1) */
        private fun hover(key: String, make: () -> List<List<WindowPiece>>?): Int = hoverOf.getOrPut(key) {
            if (hovers.size >= MAX_HOVERS) return@getOrPut -1
            val lines = make()
            if (lines.isNullOrEmpty()) -1 else hovers.size.also { hovers += lines }
        }

        private fun hover(h: Tag): Int {
            val c = h as? CompoundTag ?: return -1
            return when ((c["action"] as? StringTag)?.value?.removePrefix("minecraft:")) {
                "show_text" -> (c["value"] ?: c["contents"])?.let { t -> hover("t$t") { lines(t, Look()) } } ?: -1
                "show_item" -> hover("i$c") { tooltip(c["contents"] as? CompoundTag ?: c) } // 1.21.5+ 는 아이템이 바로, 그 전에는 contents 안에
                else -> -1
            }
        }

        private fun part(item: CompoundTag, key: String): Tag? = (item["components"] as? CompoundTag)?.let { it["minecraft:$key"] ?: it[key] }

        /** 아이템의 이름과 그 처음 모양 (서버가 붙인 이름은 기울임 — 게임과 같음) */
        private fun name(item: CompoundTag?): Pair<Tag, Look>? {
            if (item == null) return null
            part(item, "custom_name")?.let { return it to Look(italic = true) }
            return (part(item, "item_name") ?: (item["id"] as? StringTag)?.let { StringTag(ItemNames.name(it.value)) })?.let { it to Look() }
        }

        private fun tooltip(item: CompoundTag): List<List<WindowPiece>> {
            val out = ArrayList<List<WindowPiece>>()
            var room = HOVER_CHARS
            fun add(t: Tag, look: Look) {
                if (room <= 0) return
                val l = lines(t, look, room)
                room -= l.sumOf { it.sumOf { p -> p.text.length } + 1 }
                out += l.ifEmpty { listOf(emptyList()) }
            }
            name(item)?.let { add(it.first, it.second) }
            (part(item, "lore") as? ListTag<*>)?.value?.forEach { add(it, Look(color = 0xAA00AA, italic = true)) }
            return out
        }
    }
}
