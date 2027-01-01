package kr.jamsuham.core.text

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.viaversion.nbt.tag.Tag
import com.viaversion.viaversion.util.ComponentUtil
import kr.jamsuham.core.Lang

/** 화면에 그릴 수 있게 정리한 한 줄의 채팅. color 는 0xRRGGBB, 없으면 null. */
/** 채팅 글자를 눌렀을 때 할 일 (서버가 보낸 clickEvent, 또는 글 속 http 주소) */
data class ChatClick(val action: Action, val value: String) {
    enum class Action {
        /** 브라우저로 주소 열기 */
        OPEN_URL,
        /** 명령어(또는 채팅) 바로 보내기 */
        RUN_COMMAND,
        /** 입력창에 넣어 두기 */
        SUGGEST_COMMAND,
        /** 클립보드에 복사 */
        COPY,
    }
}

/**
 * [click] 누르면 할 일, [hover] 마우스를 올리면 보이는 설명 글(앱에서는 눌러서 봄).
 * [glyphs] 서버 리소스팩 그림 글자(전용 글꼴의 글자, 개인 사용 영역 문자). 앱 글꼴로는 깨지므로 [text] 에는 넣지 않고
 * 따로 보관한다 → 리소스팩을 받았으면 그림으로 그리고, 아니면 숨긴다.
 * [font] 이 조각의 글꼴 ("server:rank" 등, null = 기본 글꼴). 리소스팩이 기본 글꼴의 한자 등을 그림으로 바꾼 경우도 이걸로 찾는다.
 */
data class ChatSpan(
    val text: String,
    val color: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val click: ChatClick? = null,
    val hover: String? = null,
    val glyphs: String? = null,
    val font: String? = null,
)

data class ChatText(val spans: List<ChatSpan>) {
    val plain: String get() = spans.joinToString("") { it.text }

    override fun toString(): String = plain

    companion object {
        fun of(text: String, color: Int? = null) = ChatText(listOf(ChatSpan(text, color)))

        fun concat(vararg parts: ChatText) = ChatText(parts.flatMap { it.spans })

        /** 게임의 번역 글에 [args] 를 차례대로 넣는다 (`%s` 만) */
        fun translated(key: String, vararg args: ChatText): ChatText {
            val parts = (Translations.get(key) ?: key).split("%s")
            return ChatText(parts.flatMapIndexed { i, p -> listOfNotNull(if (p.isEmpty()) null else ChatSpan(p)) + (if (i < parts.size - 1) args.getOrNull(i)?.spans.orEmpty() else emptyList()) })
        }

        /** 1.20.3+ NBT 텍스트 컴포넌트 */
        fun fromTag(tag: Tag?): ChatText {
            if (tag == null) return ChatText(emptyList())
            return try {
                fromJson(ComponentUtil.tagToJsonString(tag) ?: "")
            } catch (t: Throwable) {
                of(tag.toString())
            }
        }

        /**
         * 한 번 해석할 때 쓸 수 있는 양. 서버가 보낸 글은 믿을 수 없다: 번역 글(translate)을 겹겹이 쌓으면
         * 몇백 바이트로도 해석이 몇 분씩 걸리게 만들 수 있고(인자를 자리마다 다시 풀기 때문), 조각 수십만 개짜리 글도 보낼 수 있다.
         * 한도를 넘으면 거기서 잘라 낸다 (보통 채팅은 조각 수십 개, 깊이 몇 단이라 닿을 일이 없다).
         */
        private class Budget {
            var nodes = 0
            var chars = 0
            var depth = 0
            val exhausted: Boolean get() = nodes > MAX_NODES || chars > MAX_CHARS
        }

        private const val MAX_NODES = 20_000
        private const val MAX_CHARS = 60_000
        private const val MAX_DEPTH = 48
        /** 이보다 큰 글은 해석하지 않고 앞부분만 글자로 보여 준다 */
        private const val MAX_JSON = 400_000

        private const val MAX_HOVER = 1_000

        private val budget = ThreadLocal<Budget>()

        /** 한도를 켜고 [block] 을 돈다. 이미 켜져 있으면(해석 중에 다시 불린 경우) 같은 한도를 나눠 쓴다 */
        private inline fun <T> budgeted(block: () -> T): T {
            if (budget.get() != null) return block()
            budget.set(Budget())
            try {
                return block()
            } finally {
                budget.remove()
            }
        }

        /** JSON 텍스트 컴포넌트 (로그인 단계 킥 메시지 등) */
        fun fromJson(json: String): ChatText {
            if (json.isBlank()) return ChatText(emptyList())
            if (json.length > MAX_JSON) return of(json.take(500) + "…")
            return budgeted {
                try {
                    val el = JsonParser.parseString(json)
                    val out = ArrayList<ChatSpan>()
                    walk(el, Style(), out)
                    ChatText(merge(out))
                } catch (t: Throwable) {
                    // JSON 이 아니라 §색 코드가 섞인 그냥 글자인 경우가 있어 글자로 보여 준다.
                    // 다만 해석하지 못한 큰 JSON(너무 깊게 겹친 것 등)을 통째로 화면에 쏟지는 않는다
                    val t0 = json.trimStart()
                    if (json.length > 2000 && (t0.startsWith("{") || t0.startsWith("["))) of(json.take(300) + "…") else fromLegacy(json)
                }
            }
        }

        /** §색상 코드가 섞인 문자열 */
        fun fromLegacy(text: String): ChatText = budgeted {
            val out = ArrayList<ChatSpan>()
            appendLegacy(text.take(MAX_JSON), Style(), out)
            ChatText(merge(out))
        }

        /** hidden = 서버 리소스팩 전용 글꼴(아이콘 등). 앱에는 그 글꼴이 없어 깨진 글자로 보이므로 숨긴다 */
        private data class Style(
            val color: Int? = null,
            val bold: Boolean = false,
            val italic: Boolean = false,
            val hidden: Boolean = false,
            val click: ChatClick? = null,
            val hover: String? = null,
            /** 글꼴 id (minecraft: 를 붙인 형태). null = 기본 글꼴 */
            val font: String? = null,
        )

        /** 글 속의 http(s) 주소 (서버가 클릭 동작을 안 붙여도 눌러서 열 수 있게) */
        // URL 에 쓰는 ASCII 문자만 (뒤에 붙은 한글 "…에서" 같은 글자가 주소에 섞이지 않게), 끝의 문장부호는 뺀다
        private val URL_REGEX = Regex("https?://[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]*[A-Za-z0-9\\-_~/#=&%+@]")

        /** 스타일을 붙여 한 조각 추가. 클릭 동작이 없는 글은 http 주소 부분만 링크로 나눈다 */
        private fun addSpan(text: String, style: Style, out: MutableList<ChatSpan>) {
            if (text.isEmpty()) return
            budget.get()?.let { b ->
                if (b.exhausted) return
                b.chars += text.length
                b.nodes++
            }
            if (style.click != null || !text.contains("http")) {
                out.add(ChatSpan(text, style.color, style.bold, style.italic, style.click, style.hover, font = style.font))
                return
            }
            var last = 0
            for (m in URL_REGEX.findAll(text)) {
                if (m.range.first > last) out.add(ChatSpan(text.substring(last, m.range.first), style.color, style.bold, style.italic, null, style.hover, font = style.font))
                out.add(ChatSpan(m.value, style.color, style.bold, style.italic, ChatClick(ChatClick.Action.OPEN_URL, m.value), style.hover, font = style.font))
                last = m.range.last + 1
            }
            if (last < text.length) out.add(ChatSpan(text.substring(last), style.color, style.bold, style.italic, null, style.hover, font = style.font))
        }

        /** clickEvent (1.21.4 이하 형식) / click_event (1.21.5+ 형식) */
        private fun clickOf(obj: JsonObject): ChatClick? {
            val ev = (obj.get("clickEvent") ?: obj.get("click_event"))?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            val action = ev.get("action")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
            fun str(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> ev.get(k)?.takeIf { it.isJsonPrimitive }?.asString }
            return when (action) {
                "open_url" -> str("value", "url")?.let { ChatClick(ChatClick.Action.OPEN_URL, it) }
                // 1.21.5+ 형식(command)은 "/" 를 붙여도 안 붙여도 명령어다 → "/" 를 붙여 담는다.
                // 옛 형식(value)의 "/" 없는 값은 명령어가 아니다 — 누르면 채팅으로 나가므로 바로 보내지 않는다 (ClickRules)
                "run_command" -> (str("value") ?: str("command")?.let { c -> if (c.isBlank() || c.trimStart().startsWith("/")) c else "/$c" })
                    ?.let { ChatClick(ChatClick.Action.RUN_COMMAND, it) }
                "suggest_command" -> str("value", "command")?.let { ChatClick(ChatClick.Action.SUGGEST_COMMAND, it) }
                "copy_to_clipboard" -> str("value")?.let { ChatClick(ChatClick.Action.COPY, it) }
                else -> null // change_page, open_file 등은 앱에서 쓸 일이 없음
            }
        }

        /** hoverEvent show_text 의 글 (1.21.4: contents 또는 예전 value / 1.21.5+: hover_event 의 value) */
        private fun hoverOf(obj: JsonObject): String? {
            val ev = (obj.get("hoverEvent") ?: obj.get("hover_event"))?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
            if (ev.get("action")?.takeIf { it.isJsonPrimitive }?.asString != "show_text") return null
            val content = ev.get("contents") ?: ev.get("value") ?: ev.get("text") ?: return null
            return try {
                fromJson(content.toString()).plain.trim().take(MAX_HOVER).ifBlank { null }
            } catch (_: Throwable) {
                null
            }
        }

        private val STANDARD_FONTS = setOf("minecraft:default", "default", "minecraft:uniform", "uniform")

        private fun walk(el: JsonElement, parent: Style, out: MutableList<ChatSpan>) {
            val b = budget.get()
            if (b != null) {
                b.nodes++
                if (b.exhausted || b.depth >= MAX_DEPTH) return
                b.depth++
            }
            try {
                walkNode(el, parent, out)
            } finally {
                if (b != null) b.depth--
            }
        }

        private fun walkNode(el: JsonElement, parent: Style, out: MutableList<ChatSpan>) {
            when {
                el.isJsonPrimitive -> appendLegacy(el.asString, parent, out)
                el.isJsonArray -> {
                    val arr = el.asJsonArray
                    if (arr.size() == 0) return
                    // 배열의 첫 요소가 부모, 나머지는 그 자식
                    val first = arr[0]
                    val style = if (first.isJsonObject) styleOf(first.asJsonObject, parent) else parent
                    walk(first, parent, out)
                    for (i in 1 until arr.size()) walk(arr[i], style, out)
                }
                el.isJsonObject -> {
                    val obj = el.asJsonObject
                    val style = styleOf(obj, parent)
                    when {
                        obj.has("text") -> appendLegacy(obj.get("text").asStringSafe(), style, out)
                        obj.has("translate") -> appendTranslated(obj, style, out)
                        obj.has("selector") -> appendLegacy(obj.get("selector").asStringSafe(), style, out)
                        obj.has("keybind") -> appendLegacy(obj.get("keybind").asStringSafe(), style, out)
                        obj.has("score") -> {
                            val score = obj.getAsJsonObject("score")
                            appendLegacy(score?.get("value")?.asStringSafe() ?: "", style, out)
                        }
                        obj.has("") -> appendLegacy(obj.get("").asStringSafe(), style, out) // NBT→JSON 변환 잔재
                    }
                    val extra = obj.get("extra")
                    if (extra != null && extra.isJsonArray) {
                        for (child in extra.asJsonArray) walk(child, style, out)
                    }
                }
            }
        }

        private fun JsonElement.asStringSafe(): String =
            if (isJsonPrimitive) asString else toString()

        private fun appendTranslated(obj: JsonObject, style: Style, out: MutableList<ChatSpan>) {
            val key = obj.get("translate").asStringSafe()
            val fallback = obj.get("fallback")?.asStringSafe()
            val args: JsonArray = obj.getAsJsonArray("with") ?: obj.getAsJsonArray("args") ?: JsonArray()
            // 번역표에 없는 사망 메시지는 "누구님이 무엇에 의해 사망했습니다 (원인)" 으로 만든다 (키가 그대로 보이지 않게)
            if ((key.startsWith("death.attack.") || key.startsWith("death.fell.")) && !key.endsWith(".link") && Translations.get(key) == null) {
                val plains = (0 until args.size()).map { i ->
                    val tmp = ArrayList<ChatSpan>()
                    val a = args[i]
                    if (a.isJsonPrimitive && !(a as JsonPrimitive).isString) appendLegacy(a.asString, style, tmp) else walk(a, style, tmp)
                    tmp.joinToString("") { it.text }
                }
                appendLegacy(DeathMessages.sentence(key, plains), style, out)
                return
            }
            val pattern = Translations.get(key) ?: fallback ?: key
            var argIndex = 0
            val regex = Regex("%(?:(\\d+)\\$)?([sd%])")
            var last = 0
            for (m in regex.findAll(pattern)) {
                if (m.range.first > last) appendLegacy(pattern.substring(last, m.range.first), style, out)
                last = m.range.last + 1
                if (m.groupValues[2] == "%") {
                    appendLegacy("%", style, out)
                    continue
                }
                val idx = m.groupValues[1].toIntOrNull()?.minus(1) ?: argIndex++
                if (idx in 0 until args.size()) {
                    val a = args[idx]
                    if (a.isJsonPrimitive && !(a as JsonPrimitive).isString) appendLegacy(a.asString, style, out)
                    else walk(a, style, out)
                }
            }
            if (last < pattern.length) appendLegacy(pattern.substring(last), style, out)
        }

        private fun styleOf(obj: JsonObject, parent: Style): Style {
            var s = parent
            obj.get("color")?.let { c -> if (c.isJsonPrimitive) parseColor(c.asString)?.let { s = s.copy(color = it) } }
            obj.get("bold")?.let { b -> if (b.isJsonPrimitive) s = s.copy(bold = b.asBooleanLoose()) }
            obj.get("italic")?.let { b -> if (b.isJsonPrimitive) s = s.copy(italic = b.asBooleanLoose()) }
            obj.get("font")?.let { f ->
                if (f.isJsonPrimitive) {
                    val id = f.asString.let { if (':' in it) it else "minecraft:$it" }
                    // 기본·유니코드 글꼴이 아니면 서버 리소스팩 전용 글꼴 → 글자는 숨기고 그림 글자로 보관
                    s = s.copy(hidden = f.asString !in STANDARD_FONTS, font = if (id == "minecraft:default") null else id)
                }
            }
            clickOf(obj)?.let { s = s.copy(click = it) }
            hoverOf(obj)?.let { s = s.copy(hover = it) }
            return s
        }

        private fun JsonElement.asBooleanLoose(): Boolean {
            val p = asJsonPrimitive
            return if (p.isBoolean) p.asBoolean else if (p.isNumber) p.asInt != 0 else p.asString.equals("true", true)
        }

        private val NAMED = mapOf(
            "black" to 0x000000, "dark_blue" to 0x0000AA, "dark_green" to 0x00AA00, "dark_aqua" to 0x00AAAA,
            "dark_red" to 0xAA0000, "dark_purple" to 0xAA00AA, "gold" to 0xFFAA00, "gray" to 0xAAAAAA,
            "dark_gray" to 0x555555, "blue" to 0x5555FF, "green" to 0x55FF55, "aqua" to 0x55FFFF,
            "red" to 0xFF5555, "light_purple" to 0xFF55FF, "yellow" to 0xFFFF55, "white" to 0xFFFFFF,
        )

        private val LEGACY = "0123456789abcdef".mapIndexed { i, c ->
            c to listOf(
                0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
                0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
            )[i]
        }.toMap()

        private fun parseColor(s: String): Int? {
            NAMED[s.lowercase()]?.let { return it }
            if (s.startsWith("#") && s.length == 7) return s.substring(1).toIntOrNull(16)
            return null
        }

        private fun appendLegacy(text: String, base: Style, out: MutableList<ChatSpan>) {
            if (text.isEmpty()) return
            if (text.indexOf('§') < 0) {
                emit(text, base, out)
                return
            }
            var style = base
            val sb = StringBuilder()
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                if (ch == '§' && i + 1 < text.length) {
                    if (sb.isNotEmpty()) {
                        emit(sb.toString(), style, out)
                        sb.setLength(0)
                    }
                    val code = text[i + 1].lowercaseChar()
                    style = when {
                        // 색 코드는 굵게·기울임을 풀지만, 이 조각의 클릭 동작·설명은 그대로 둔다
                        LEGACY.containsKey(code) -> base.copy(color = LEGACY[code], bold = false, italic = false)
                        code == 'l' -> style.copy(bold = true)
                        code == 'o' -> style.copy(italic = true)
                        code == 'r' -> base
                        else -> style
                    }
                    i += 2
                    continue
                }
                sb.append(ch)
                i++
            }
            if (sb.isNotEmpty()) emit(sb.toString(), style, out)
        }

        /**
         * 글자 조각을 넣는다. 서버 전용 글꼴이면 통째로, 기본 글꼴이면 개인 사용 영역 문자만 그림 글자([ChatSpan.glyphs])로 따로 보관한다.
         * (앱 글꼴에는 없는 글자라 네모로 깨지므로 글자로는 보이지 않게)
         */
        private fun emit(text: String, style: Style, out: MutableList<ChatSpan>) {
            if (text.isEmpty()) return
            if (budget.get()?.exhausted == true) return
            if (style.hidden) {
                budget.get()?.let { it.chars += text.length }
                out.add(ChatSpan("", style.color, style.bold, style.italic, style.click, style.hover, glyphs = text, font = style.font))
                return
            }
            if (!hasPrivateUse(text)) {
                addSpan(text, style, out)
                return
            }
            val run = StringBuilder()
            var runIsPua = false
            fun flush() {
                if (run.isEmpty()) return
                if (runIsPua) out.add(ChatSpan("", style.color, style.bold, style.italic, style.click, style.hover, glyphs = run.toString(), font = style.font))
                else addSpan(run.toString(), style, out)
                run.setLength(0)
            }
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val pua = isPrivateUse(cp)
                if (pua != runIsPua) {
                    flush()
                    runIsPua = pua
                }
                run.appendCodePoint(cp)
                i += Character.charCount(cp)
            }
            flush()
        }

        /** 개인 사용 영역 (서버 전용 아이콘 글꼴에 흔히 쓰임): U+E000–F8FF, 보조 평면 U+F0000–10FFFF */
        fun isPrivateUse(cp: Int): Boolean = cp in 0xE000..0xF8FF || cp >= 0xF0000

        private fun hasPrivateUse(s: String): Boolean {
            for (ch in s) if (ch in '\uE000'..'\uF8FF' || Character.isSurrogate(ch)) {
                var i = 0
                while (i < s.length) {
                    val cp = s.codePointAt(i)
                    if (isPrivateUse(cp)) return true
                    i += Character.charCount(cp)
                }
                return false
            }
            return false
        }

        private fun merge(spans: List<ChatSpan>): List<ChatSpan> {
            val out = ArrayList<ChatSpan>(minOf(spans.size, 64))
            // 이어 붙이는 중인 조각 (같은 모양이 이어지는 동안 글자는 sb 에 모은다)
            var run: ChatSpan? = null
            val sb = StringBuilder()
            fun flush() {
                val r = run ?: return
                out.add(if (sb.length == r.text.length) r else r.copy(text = sb.toString()))
                run = null
                sb.setLength(0)
            }
            for (s in spans) {
                if (s.text.isEmpty() && s.glyphs.isNullOrEmpty()) continue
                val last = run
                // 그림 글자 조각은 합치지 않는다 (글꼴·위치를 그대로 둠)
                if (last != null && s.glyphs == null && last.glyphs == null &&
                    last.color == s.color && last.bold == s.bold && last.italic == s.italic &&
                    last.click == s.click && last.hover == s.hover && last.font == s.font
                ) {
                    sb.append(s.text)
                } else {
                    flush()
                    run = s
                    sb.append(s.text)
                }
            }
            flush()
            return out
        }
    }
}

/** 자주 보이는 번역 키. 없는 키는 서버가 준 fallback 또는 키 그대로 보여 준다. */
object Translations {
    private val map = mapOf(
        "chat.type.text" to "<%s> %s",
        "chat.type.announcement" to "[%s] %s",
        "chat.type.emote" to "* %s %s",
        "chat.type.admin" to "[%s: %s]",
        "commands.message.display.incoming" to "%s에게서 받은 귓속말: %s",
        "commands.message.display.outgoing" to "%s에게 보낸 귓속말: %s",
        "multiplayer.player.joined" to "%s님이 게임에 참여했습니다",
        "multiplayer.player.left" to "%s님이 게임을 떠났습니다",
        "multiplayer.disconnect.kicked" to "관리자에 의해 추방되었습니다",
        "multiplayer.disconnect.server_shutdown" to "서버가 닫혔습니다",
        "multiplayer.disconnect.duplicate_login" to "다른 곳에서 같은 계정으로 접속했습니다",
        "multiplayer.disconnect.idling" to "너무 오래 가만히 있었습니다",
        "multiplayer.disconnect.not_whitelisted" to "화이트리스트에 없습니다",
        "multiplayer.disconnect.banned" to "이 서버에서 차단되었습니다",
        "multiplayer.disconnect.outdated_client" to "클라이언트 버전이 맞지 않습니다! 서버 버전: %s",
        "multiplayer.disconnect.incompatible" to "호환되지 않는 클라이언트입니다! %s 버전을 사용해 주세요",
        "multiplayer.disconnect.unverified_username" to "사용자 이름을 인증하지 못했습니다",
        "multiplayer.disconnect.authservers_down" to "인증 서버가 응답하지 않습니다",
        "multiplayer.disconnect.server_full" to "서버가 가득 찼습니다",
        "multiplayer.disconnect.flying" to "이 서버에서는 비행할 수 없습니다",
        "multiplayer.disconnect.timeout" to "시간 초과",
        "disconnect.timeout" to "시간 초과",
        "disconnect.closed" to "연결이 닫혔습니다",
        "disconnect.lost" to "연결이 끊어졌습니다",
        "disconnect.genericReason" to "%s",
        "disconnect.disconnected" to "서버와 연결이 끊어졌습니다",
        "chat.square_brackets" to "[%s]",
        "death.attack.badRespawnPoint.link" to "의도적인 게임 디자인",
        "chat.disabled.missingProfileKey" to "채팅이 꺼져 있습니다: 이 서버는 서명된 채팅이 필요합니다 (명령어는 사용 가능)",
        "chat.disabled.options" to "채팅이 꺼져 있습니다",
        // 1.21.6+ 다이얼로그를 메뉴 창으로 흉내 낼 때 나오는 글 (ViaBackwards 가 번역 키로 넣는다)
        "gui.ok" to "확인",
        "gui.done" to "완료",
        "gui.cancel" to "취소",
        "gui.back" to "뒤로",
        "gui.yes" to "예",
        "gui.no" to "아니요",
        "options.generic_value" to "%s: %s",
        "menu.quick_actions" to "빠른 동작",
        "menu.quick_actions.title" to "빠른 동작",
        "menu.custom_options" to "서버 옵션",
        "menu.custom_options.title" to "서버 옵션",
        "menu.server_links" to "서버 링크",
        "menu.server_links.title" to "서버 링크",
    )

    fun get(key: String): String? {
        val en = Lang.english
        (if (en) EN[key] else map[key])?.let { return it }
        // 사망 메시지의 "누구"(몹)·"무기"(아이템) 이름
        if (key.startsWith("entity.minecraft.")) {
            val id = key.removePrefix("entity.minecraft.")
            if (en) return ENTITIES_EN[id] ?: ItemNames.titleCase(id)
            return ENTITIES[id] ?: id.replace('_', ' ')
        }
        if (key.startsWith("item.minecraft.") || key.startsWith("block.minecraft.")) {
            return ItemNames.name(key.substringAfter(".minecraft."))
        }
        return null
    }

    /** 영어 모드 번역표 (마인크래프트 en_us 기준). 사망 메시지도 바닐라 문장 그대로 넣어 둔다 */
    private val EN = mapOf(
        "chat.type.text" to "<%s> %s",
        "chat.type.announcement" to "[%s] %s",
        "chat.type.emote" to "* %s %s",
        "chat.type.admin" to "[%s: %s]",
        "commands.message.display.incoming" to "%s whispers to you: %s",
        "commands.message.display.outgoing" to "You whisper to %s: %s",
        "multiplayer.player.joined" to "%s joined the game",
        "multiplayer.player.left" to "%s left the game",
        "multiplayer.disconnect.kicked" to "Kicked by an operator",
        "multiplayer.disconnect.server_shutdown" to "Server closed",
        "multiplayer.disconnect.duplicate_login" to "You logged in from another location",
        "multiplayer.disconnect.idling" to "You have been idle for too long!",
        "multiplayer.disconnect.not_whitelisted" to "You are not whitelisted on this server!",
        "multiplayer.disconnect.banned" to "You are banned from this server",
        "multiplayer.disconnect.outdated_client" to "Incompatible client! Please use %s",
        "multiplayer.disconnect.incompatible" to "Incompatible client! Please use %s",
        "multiplayer.disconnect.unverified_username" to "Failed to verify username!",
        "multiplayer.disconnect.authservers_down" to "Authentication servers are down. Please try again later, sorry!",
        "multiplayer.disconnect.server_full" to "The server is full!",
        "multiplayer.disconnect.flying" to "Flying is not enabled on this server",
        "multiplayer.disconnect.timeout" to "Timed out",
        "disconnect.timeout" to "Timed out",
        "disconnect.closed" to "Connection closed",
        "disconnect.lost" to "Connection Lost",
        "disconnect.genericReason" to "%s",
        "disconnect.disconnected" to "Disconnected by Server",
        "chat.square_brackets" to "[%s]",
        "chat.disabled.missingProfileKey" to "Chat disabled: this server requires signed chat (commands still work)",
        "chat.disabled.options" to "Chat disabled in client options",
        "gui.ok" to "Ok",
        "gui.done" to "Done",
        "gui.cancel" to "Cancel",
        "gui.back" to "Back",
        "gui.yes" to "Yes",
        "gui.no" to "No",
        "options.generic_value" to "%s: %s",
        "menu.quick_actions" to "Quick Actions...",
        "menu.quick_actions.title" to "Quick Actions",
        "menu.custom_options" to "Custom Options...",
        "menu.custom_options.title" to "Custom Options",
        "menu.server_links" to "Server Links...",
        "menu.server_links.title" to "Server Links",
        "death.attack.anvil" to "%1\$s was squashed by a falling anvil",
        "death.attack.anvil.player" to "%1\$s was squashed by a falling anvil while fighting %2\$s",
        "death.attack.arrow" to "%1\$s was shot by %2\$s",
        "death.attack.arrow.item" to "%1\$s was shot by %2\$s using %3\$s",
        "death.attack.badRespawnPoint.message" to "%1\$s was killed by %2\$s",
        "death.attack.badRespawnPoint.link" to "Intentional Game Design",
        "death.attack.cactus" to "%1\$s was pricked to death",
        "death.attack.cactus.player" to "%1\$s walked into a cactus while trying to escape %2\$s",
        "death.attack.cramming" to "%1\$s was squished too much",
        "death.attack.cramming.player" to "%1\$s was squashed by %2\$s",
        "death.attack.dragonBreath" to "%1\$s was roasted in dragon's breath",
        "death.attack.dragonBreath.player" to "%1\$s was roasted in dragon's breath by %2\$s",
        "death.attack.drown" to "%1\$s drowned",
        "death.attack.drown.player" to "%1\$s drowned while trying to escape %2\$s",
        "death.attack.dryout" to "%1\$s died from dehydration",
        "death.attack.dryout.player" to "%1\$s died from dehydration while trying to escape %2\$s",
        "death.attack.even_more_magic" to "%1\$s was killed by even more magic",
        "death.attack.explosion" to "%1\$s blew up",
        "death.attack.explosion.player" to "%1\$s was blown up by %2\$s",
        "death.attack.explosion.player.item" to "%1\$s was blown up by %2\$s using %3\$s",
        "death.attack.fall" to "%1\$s hit the ground too hard",
        "death.attack.fall.player" to "%1\$s hit the ground too hard while trying to escape %2\$s",
        "death.attack.fallingBlock" to "%1\$s was squashed by a falling block",
        "death.attack.fallingBlock.player" to "%1\$s was squashed by a falling block while fighting %2\$s",
        "death.attack.fallingStalactite" to "%1\$s was skewered by a falling stalactite",
        "death.attack.fallingStalactite.player" to "%1\$s was skewered by a falling stalactite while fighting %2\$s",
        "death.attack.fireball" to "%1\$s was fireballed by %2\$s",
        "death.attack.fireball.item" to "%1\$s was fireballed by %2\$s using %3\$s",
        "death.attack.fireworks" to "%1\$s went off with a bang",
        "death.attack.fireworks.item" to "%1\$s went off with a bang due to a firework fired from %3\$s by %2\$s",
        "death.attack.fireworks.player" to "%1\$s went off with a bang while fighting %2\$s",
        "death.attack.flyIntoWall" to "%1\$s experienced kinetic energy",
        "death.attack.flyIntoWall.player" to "%1\$s experienced kinetic energy while trying to escape %2\$s",
        "death.attack.freeze" to "%1\$s froze to death",
        "death.attack.freeze.player" to "%1\$s was frozen to death by %2\$s",
        "death.attack.generic" to "%1\$s died",
        "death.attack.generic.player" to "%1\$s died because of %2\$s",
        "death.attack.genericKill" to "%1\$s was killed",
        "death.attack.genericKill.player" to "%1\$s was killed while fighting %2\$s",
        "death.attack.hotFloor" to "%1\$s discovered the floor was lava",
        "death.attack.hotFloor.player" to "%1\$s walked into the danger zone due to %2\$s",
        "death.attack.inFire" to "%1\$s went up in flames",
        "death.attack.inFire.player" to "%1\$s walked into fire while fighting %2\$s",
        "death.attack.inWall" to "%1\$s suffocated in a wall",
        "death.attack.inWall.player" to "%1\$s suffocated in a wall while fighting %2\$s",
        "death.attack.indirectMagic" to "%1\$s was killed by %2\$s using magic",
        "death.attack.indirectMagic.item" to "%1\$s was killed by %2\$s using %3\$s",
        "death.attack.lava" to "%1\$s tried to swim in lava",
        "death.attack.lava.player" to "%1\$s tried to swim in lava to escape %2\$s",
        "death.attack.lightningBolt" to "%1\$s was struck by lightning",
        "death.attack.lightningBolt.player" to "%1\$s was struck by lightning while fighting %2\$s",
        "death.attack.mace_smash" to "%1\$s was smashed by %2\$s",
        "death.attack.mace_smash.item" to "%1\$s was smashed by %2\$s with %3\$s",
        "death.attack.magic" to "%1\$s was killed by magic",
        "death.attack.magic.player" to "%1\$s was killed by magic while trying to escape %2\$s",
        "death.attack.message_too_long" to "Actually, the message was too long to deliver fully. Sorry! Here's a stripped version: %s",
        "death.attack.mob" to "%1\$s was slain by %2\$s",
        "death.attack.mob.item" to "%1\$s was slain by %2\$s using %3\$s",
        "death.attack.onFire" to "%1\$s burned to death",
        "death.attack.onFire.item" to "%1\$s was burned to a crisp while fighting %2\$s wielding %3\$s",
        "death.attack.onFire.player" to "%1\$s was burned to a crisp while fighting %2\$s",
        "death.attack.outOfWorld" to "%1\$s fell out of the world",
        "death.attack.outOfWorld.player" to "%1\$s didn't want to live in the same world as %2\$s",
        "death.attack.outsideBorder" to "%1\$s left the confines of this world",
        "death.attack.outsideBorder.player" to "%1\$s left the confines of this world while fighting %2\$s",
        "death.attack.player" to "%1\$s was slain by %2\$s",
        "death.attack.player.item" to "%1\$s was slain by %2\$s using %3\$s",
        "death.attack.sonic_boom" to "%1\$s was obliterated by a sonically-charged shriek",
        "death.attack.sonic_boom.item" to "%1\$s was obliterated by a sonically-charged shriek while trying to escape %2\$s wielding %3\$s",
        "death.attack.sonic_boom.player" to "%1\$s was obliterated by a sonically-charged shriek while trying to escape %2\$s",
        "death.attack.spit" to "%1\$s was spit by %2\$s",
        "death.attack.spit.item" to "%1\$s was spit by %2\$s using %3\$s",
        "death.attack.stalagmite" to "%1\$s was impaled on a stalagmite",
        "death.attack.stalagmite.player" to "%1\$s was impaled on a stalagmite while fighting %2\$s",
        "death.attack.starve" to "%1\$s starved to death",
        "death.attack.starve.player" to "%1\$s starved to death while fighting %2\$s",
        "death.attack.sting" to "%1\$s was stung to death",
        "death.attack.sting.item" to "%1\$s was stung to death by %2\$s using %3\$s",
        "death.attack.sting.player" to "%1\$s was stung to death by %2\$s",
        "death.attack.sweetBerryBush" to "%1\$s was poked to death by a sweet berry bush",
        "death.attack.sweetBerryBush.player" to "%1\$s was poked to death by a sweet berry bush while trying to escape %2\$s",
        "death.attack.thorns" to "%1\$s was killed while trying to hurt %2\$s",
        "death.attack.thorns.item" to "%1\$s was killed by %3\$s while trying to hurt %2\$s",
        "death.attack.thrown" to "%1\$s was pummeled by %2\$s",
        "death.attack.thrown.item" to "%1\$s was pummeled by %2\$s using %3\$s",
        "death.attack.trident" to "%1\$s was impaled by %2\$s",
        "death.attack.trident.item" to "%1\$s was impaled by %2\$s with %3\$s",
        "death.attack.wither" to "%1\$s withered away",
        "death.attack.wither.player" to "%1\$s withered away while fighting %2\$s",
        "death.attack.witherSkull" to "%1\$s was shot by a skull from %2\$s",
        "death.attack.witherSkull.item" to "%1\$s was shot by a skull from %2\$s using %3\$s",
        "death.fell.accident.generic" to "%1\$s fell from a high place",
        "death.fell.accident.ladder" to "%1\$s fell off a ladder",
        "death.fell.accident.other_climbable" to "%1\$s fell while climbing",
        "death.fell.accident.scaffolding" to "%1\$s fell off scaffolding",
        "death.fell.accident.twisting_vines" to "%1\$s fell off some twisting vines",
        "death.fell.accident.vines" to "%1\$s fell off some vines",
        "death.fell.accident.weeping_vines" to "%1\$s fell off some weeping vines",
        "death.fell.assist" to "%1\$s was doomed to fall by %2\$s",
        "death.fell.assist.item" to "%1\$s was doomed to fall by %2\$s using %3\$s",
        "death.fell.finish" to "%1\$s fell too far and was finished by %2\$s",
        "death.fell.finish.item" to "%1\$s fell too far and was finished by %2\$s using %3\$s",
        "death.fell.killer" to "%1\$s was doomed to fall",
    )

    /** 영어 모드 몹 이름 중 ID 로 만들면 어색한 것만 (나머지는 "cave_spider" → "Cave Spider") */
    private val ENTITIES_EN = mapOf(
        "tnt" to "Primed TNT", "end_crystal" to "End Crystal", "lightning_bolt" to "Lightning Bolt",
        "falling_block" to "Falling Block", "spectral_arrow" to "Spectral Arrow",
    )

    /** 자주 보이는 몹 이름 (마인크래프트 한국어 번역 기준) */
    private val ENTITIES = mapOf(
        "player" to "플레이어", "zombie" to "좀비", "zombie_villager" to "좀비 주민", "husk" to "허스크", "drowned" to "드라운드",
        "skeleton" to "스켈레톤", "stray" to "스트레이", "bogged" to "보그드", "wither_skeleton" to "위더 스켈레톤",
        "creeper" to "크리퍼", "spider" to "거미", "cave_spider" to "동굴 거미", "enderman" to "엔더맨", "endermite" to "엔더마이트",
        "witch" to "마녀", "slime" to "슬라임", "magma_cube" to "마그마 큐브", "blaze" to "블레이즈", "ghast" to "가스트",
        "piglin" to "피글린", "piglin_brute" to "난폭한 피글린", "zombified_piglin" to "좀비 피글린", "hoglin" to "호글린", "zoglin" to "조글린",
        "wither" to "위더", "ender_dragon" to "엔더 드래곤", "guardian" to "가디언", "elder_guardian" to "엘더 가디언",
        "phantom" to "팬텀", "pillager" to "약탈자", "vindicator" to "변명자", "evoker" to "소환사", "ravager" to "파괴수", "vex" to "벡스",
        "illusioner" to "환술사", "silverfish" to "좀벌레", "shulker" to "셜커", "warden" to "워든", "breeze" to "브리즈",
        "bee" to "벌", "wolf" to "늑대", "iron_golem" to "철 골렘", "polar_bear" to "북극곰", "llama" to "라마", "trader_llama" to "상인 라마",
        "dolphin" to "돌고래", "panda" to "판다", "goat" to "염소", "pufferfish" to "복어",
        "arrow" to "화살", "spectral_arrow" to "분광 화살", "trident" to "삼지창", "fireball" to "화염구", "small_fireball" to "작은 화염구",
        "tnt" to "TNT", "end_crystal" to "엔드 수정", "lightning_bolt" to "번개", "falling_block" to "떨어지는 블록", "potion" to "물약",
    )
}
