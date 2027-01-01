package kr.jamsuham.core.text

/** 받은 귓말 하나: 보낸 사람과 글 */
data class Whisper(val from: String, val text: String) {
    /** [names](차단 목록)에 적힌 사람인지. `별명(닉네임)` 은 둘 중 하나만 적혀 있어도 */
    fun isFrom(names: Iterable<String>): Boolean {
        val mine = listOf(from, from.substringBefore('('), from.substringAfterLast('(').removeSuffix(")"))
        return names.any { n -> mine.any { it.equals(n.trim(), ignoreCase = true) } }
    }
}

/**
 * 채팅 줄이 **내게 온 귓말**인지 글만 보고 가린다 (앱 2.13.0 · 클라우드 3.15.0, 설계 `2027-01-02-whisper-notification-design.md` 4절).
 *
 * 보낸 사람이 친 명령어(`/w`, `/귓`)는 받는 쪽에 오지 않고, 오는 것은 서버가 만든 줄뿐이다. 그 모양이 서버마다 달라서 세 가지로 본다:
 * 화살표 + 나 (`[Steve -> 나] 안녕`), 문장 (`Steve에게서 받은 귓속말: 안녕`), 표시 + 이름 (`[귓속말] Steve: 안녕`).
 * 여느 채팅에 폰이 울리지 않게: 이름과 말 사이에 `»`·`➜` 를 쓰는 서버가 많으므로 화살표 뒤의 '나' 다음에는 닫는 괄호나 `:` 같은 구분 글자가 있어야 하고,
 * 이름 앞에 이미 말한 사람이 있으면(`Alex: …`, `<Alex> …`) 그 사람의 여느 채팅으로 본다 — 남이 지어낸 귓말 줄에 속지 않는다.
 * 돈·거래·킬 표시가 붙은 화살표도 귓말이 아니다.
 *
 * 채팅 줄마다 네트워크 스레드에서 부른다 → 앞 [HEAD] 자에서만 모양을 찾는다.
 */
object Whispers {
    const val MAX_FROM = 40
    const val MAX_TEXT = 300
    private const val HEAD = 160
    /** 줄 앞의 꾸밈 화살표까지 이만큼만 본다 (화살표만 수천 개인 줄) */
    private const val MAX_ARROWS = 6

    private sealed interface Found
    private class Yes(val whisper: Whisper) : Found
    /** 귓말의 모양이지만 내게 온 것이 아님 (내가 보낸 것, 안내) — 다른 모양으로 더 보지 않는다 */
    private object No : Found

    /** [me] = 내 닉네임, [known] = 접속자 목록에 있는 이름인지 (이름일 수 있는 낱말이 여럿일 때만 묻는다) */
    fun read(plain: String, me: String?, known: (String) -> Boolean = { false }): Whisper? {
        val line = clean(plain)
        if (line.length < 4) return null
        if (saidBy(line)) return null
        val r = Reader(me?.takeIf { it.isNotBlank() }, known)
        return ((r.arrow(line) ?: r.phrase(line) ?: r.tag(line)) as? Yes)?.whisper
    }

    /** `<Steve> …` 는 뒤에 무엇이 오든 Steve 가 친 글이다 (`<귓속말> …`·`[귓속말] <Steve> …`·`<Steve -> 나> …` 은 아님) */
    private fun saidBy(line: String): Boolean {
        val (lead, who) = SPEAKER.find(line)?.destructured ?: return false
        return !MARKED.containsMatchIn(lead) && !onlyMark(who) && !ARROW.containsMatchIn("$lead$who>")
    }

    /** 표시 글자(와 그 괄호)뿐인지 */
    private fun onlyMark(s: String): Boolean {
        val m = MARKED.find(s) ?: return false
        return s.removeRange(m.range).none { it.isLetterOrDigit() }
    }

    /** 색 코드·안 보이는 글자·줄 앞 꾸밈을 빼고, 전각 구분 글자와 꾸밈 괄호를 여느 것으로, 이어진 빈칸은 하나로 (긴 빈칸에서 정규식이 오래 걸린다) */
    private fun clean(plain: String): String {
        val out = StringBuilder()
        var i = 0

        // 안 보이는 글자로만 된 아주 긴 줄도 끝까지 훑지 않게, 읽는 길이부터 자른다
        val end = minOf(plain.length, 4000)
        while (i < end && out.length < HEAD + MAX_TEXT * 2) {
            val ch = plain[i++]
            if (ch == '§') { i++; continue }
            val to = when (ch) {
                '：' -> ':'
                '［', '【', '〔', '「', '『', '〈', '《' -> '['
                '］', '】', '〕', '」', '』', '〉', '》' -> ']'
                '（' -> '('
                '）' -> ')'
                '＞' -> '>'
                '＜' -> '<'
                '｜' -> '|'
                else -> ch
            }
            val type = Character.getType(to).toByte()
            if (type == Character.FORMAT || type == Character.PRIVATE_USE) continue
            if (!to.isWhitespace() && type != Character.CONTROL) out.append(to) else if (out.lastOrNull() != ' ') out.append(' ')
        }
        // 줄 앞의 꾸밈 글자 (`» [귓속말] …`)
        return out.trimStart { !it.isLetterOrDigit() && it !in "[(<._✉" }.trimEnd().toString()
    }

    private const val MARK = "귓속말|귓속|귓말|귓(?![가-힣])|속삭임|✉"
    private const val MARK_EN = "whispers?|DM|PM|MSG"
    private const val ARROWS = "-{1,2}>|={1,2}>|~>|>>|[\\u2190-\\u21FF\\u27F0-\\u27FF\\u2900-\\u297F\\u2794\\u2798-\\u27BE\\u2B05-\\u2B0D\\u2B30-\\u2B4C\\u2B60-\\u2BFF\\u25B6-\\u25BB\\u00BB\\u203A\\u226B]"
    private val ARROW = Regex(ARROWS)
    private val MARKED = Regex("$MARK|(?<![A-Za-z0-9_])(?:$MARK_EN)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
    /** `[PM 03:20]` 은 귓말이 아니라 오후 */
    private val CLOCK = Regex("\\d\\s*(?:AM|PM)|(?:AM|PM)\\s*\\d", RegexOption.IGNORE_CASE)
    private val GROUP = Regex("\\[[^\\[\\]]*]|\\([^()]*\\)|<[^<>]*>")
    private val LEAD = Regex("^(?:\\[[^\\[\\]]{0,40}]|\\([^()]{0,40}\\))\\s*")
    /** 이름 앞의 칭호들 */
    private const val TITLES = "(?:(?:\\[[^\\[\\]]{0,40}]|\\([^()]{0,40}\\))\\s*){0,3}"
    private val TITLED = Regex("^$TITLES")
    /** 이름 앞에 이것이 있으면 그 앞은 말한 사람이다 (`Alex: [Steve -> 나] 이거 봐`) */
    private val SPOKEN = Regex(":(?=\\s|$)|\\||(?<=\\s)[>–—-](?=\\s)|$ARROWS")
    /** 바닐라 모양의 말한 사람 `<Steve>` 와 그 앞의 칭호들 */
    private val SPEAKER = Regex("^($TITLES)<([^<>]{1,40})>")
    private val TO_OTHER = Regex("^(?:\\[[^\\[\\]]{0,24}]\\s*){0,3}\\.?[A-Za-z0-9_]{3,16}\\s*님?\\s*[:|»>\\])]")
    /** 이름과 글 사이의 구분 글자. `나:` 처럼 붙은 것이 아니면 뒤가 띄어져 있어야 한다 — `-_-`·`:)`·`>_<` 는 글이다 */
    private val DIVIDER = Regex("^(?::|\\s*[:|»›▶►>–—-]+(?=\\s|$))\\s*")
    /** 괄호도 표시도 없을 때 '나' 다음에 있어야 하는 것: `이름 » 나 > 너`·`이름 » 나 - …`·`이름 → 내닉 | 무기` 는 귓말이 아니다 */
    private val TOLD = Regex("^(?::(?=\\s|[\\p{L}\\p{N}_]{2})|\\s*[:»›▶►](?=\\s))")
    /** 화살표를 쓰지만 귓말이 아닌 기록들의 표시 */
    private val OTHER_LOG = Regex("송금|입금|출금|이체|거래|결제|계좌|은행|상점|경매장?|선물|킬|살인|사망|처치|전투|로그|공지|안내|시스템|pay|bank|trade|kill|death|log|shop|notice|tpa|텔레포트|초대|요청", RegexOption.IGNORE_CASE)
    /** 귓말 표시에 이것이 같이 있으면 안내다 */
    private val ABOUT = Regex("차단|거부|허용|금지|설정|안내|오류|도움|기능|기록|로그|스파이|spy|않|못|없|꺼|켜|끄|사용")
    private val TO_SOMEONE = Regex("(?:에게|께|한테)(?:\\s|$)|^to\\s", RegexOption.IGNORE_CASE)
    private val NAME = Regex("\\.?[A-Za-z0-9_]{2,16}")
    /** 별명(닉네임) — 도스온라인 `[●] [ 두부(Test_dubu) -> me ] : 안녕` */
    private val NICKED = Regex("(?<![^\\s\\])>])([^\\s\\[\\]()<>]{1,20})\\((\\.?[A-Za-z0-9_]{3,16})\\)\\s*$")
    private val LEVEL = Regex("lv\\d*", RegexOption.IGNORE_CASE)
    private val NOT_NAMES = setOf(
        "사용법", "사용", "안내", "오류", "알림", "경고", "설정", "명령어", "대상", "상태", "수신", "발신", "차단", "도움말", "예시", "예", "형식", "주의", "공지", "결과",
        "상대방", "상대", "플레이어", "닉네임", "메시지", "내용", "누군가",
        "usage", "error", "info", "warning", "tip", "notice", "help", "example", "status", "player", "message", "note", "you", "someone",
    )
    private val ME = listOf("나", "저", "본인", "당신", "me", "you")

    private const val WHO = "([^:|»]{1,40}?)"
    private const val SEP = "\\s*[:|»>]\\s*"
    private val PHRASES = listOf(
        // Steve에게서 받은 귓속말: … / Steve님으로부터 온 귓속말: … / Steve님에게서 귓말이 도착했습니다: …
        Regex("^$WHO\\s*(?:님)?\\s*(?:에게서|에게 받은|으로부터|로부터|한테서)([^:|»]{0,8}?)(?:귓속말|귓말|귓)([^:|»>]{0,14}?)$SEP(.+)$"),
        // Steve님의 귓속말: …
        Regex("^$WHO\\s*(?:님)?의()\\s*(?:귓속말|귓말|귓)([^:|»>]{0,6}?)$SEP(.+)$"),
        // Steve님이 (당신에게) 귓속말(을 보냈습니다): …
        Regex("^$WHO\\s*(?:님이|님께서|이\\(가\\)|\\(이\\)가|이|가)\\s*((?:당신|나|저|회원님)(?:에게|께|한테)\\s*)?(?:귓속말|귓말|귓)([^:|»>]{0,14}?)$SEP(.+)$"),
        // Steve whispers (to you): … / Steve tells you: …
        Regex("^$WHO\\s+(?:whispers?|whispered)()(\\s+to\\s+you|\\s+you)?$SEP(.+)$", RegexOption.IGNORE_CASE),

        // Steve (귓속말): …
        Regex("^$WHO\\s*[\\[(](?:귓속말|귓말|귓|whisper|DM|PM|MSG)[])]()()$SEP(.+)$", RegexOption.IGNORE_CASE),
    )
    private val FROM = Regex("^\\(?from\\s+((?:\\[[^\\[\\]]{0,24}]\\s*)*\\.?[A-Za-z0-9_]{3,16})\\)?$SEP(.+)$", RegexOption.IGNORE_CASE)
    private val WHO_SAYS = Regex("^([^:|»>]{1,40}?)\\s*[:|»>]\\s*(.+)$")
    private val BARE_MARK = Regex("^(?:✉|(?:귓속말|귓말)(?=[\\s|:>»-]))\\s*[|:>»-]?\\s*")

    private class Reader(val me: String?, val known: (String) -> Boolean) {

        /** [s] 가 '나'(내 닉네임 포함)로 시작하면 그 길이, 아니면 0 */
        private fun meAt(s: String): Int {
            // 받는 쪽에도 칭호나 별명이 붙는 서버: `[VIP] 내닉` · `내별명(내닉)`
            val at = TITLED.find(s)?.value?.length ?: 0
            val nick = if (me == null) -1 else s.indexOf("($me)", at, ignoreCase = true)
            if (nick in at + 1..at + 20 && s.substring(at, nick).none { it in " []()<>" }) return nick + me!!.length + 2
            fun hit(w: String): Int {
                if (!s.startsWith(w, at, ignoreCase = true)) return 0
                var n = at + w.length
                if (s.startsWith("님", n)) n++
                for (p in TO_ME) if (s.startsWith(p, n)) { n += p.length; break }
                return if (n < s.length && (s[n].isLetterOrDigit() || s[n] == '_')) 0 else n
            }
            if (me != null) hit(me).let { if (it > 0) return it }
            for (w in ME) hit(w).let { if (it > 0) return it }
            return 0
        }

        private fun isMe(name: String) = name.equals(me, ignoreCase = true) || name.endsWith("($me)", ignoreCase = true) || ME.any { it.equals(name, ignoreCase = true) }

        // ---------------------------------------------------- 화살표 + 나

        fun arrow(line: String): Found? {
            for (a in ARROW.findAll(line.take(HEAD)).take(MAX_ARROWS)) {
                val left = line.substring(0, a.range.first).trimEnd()
                val right = line.substring(a.range.last + 1).trimStart()
                if (left.isEmpty()) continue
                // 화살표 바로 앞의 열린 괄호: `[귓속말] [[VIP] Steve` → 앞 `[귓속말] `, 안 `[VIP] Steve`
                val open = openBracket(left)
                val before = if (open >= 0) left.substring(0, open) else left
                var who = if (open >= 0) left.substring(open + 1) else left
                // 이미 말한 사람이 있으면 그 사람이 친 글이다. 표시나 꾸밈만 있으면(`귓속말 | Steve`) 그 뒤부터가 이름
                val outside = noGroups(before)
                if (SPOKEN.containsMatchIn(outside)) {
                    val cut = SPOKEN.findAll(before).lastOrNull { !insideGroup(before, it.range.first) } ?: return null
                    if (!bare(before.substring(0, cut.range.first))) return null
                    if (open < 0) who = before.substring(cut.range.last + 1)
                } else if (open >= 0 && !bare(outside)) return null

                val from = pick(who) ?: continue
                // 표시와 돈·킬 기록의 낱말은 이름(과 괄호 안의 칭호) 밖에서만 본다 — DM_King · Killua_KR · 은행원
                val around = left.replace(from, " ")
                val marked = MARKED.containsMatchIn(around) && !CLOCK.containsMatchIn(around)
                val titled = if (open >= 0) before + noGroups(who.replace(from, " ")) else around
                if (!marked && (OTHER_LOG.containsMatchIn(titled) || OTHER_LOG.matches(from))) return null
                if (isMe(from)) return No
                val n = meAt(right)
                if (n == 0) {
                    if (!marked) continue
                    // 표시가 있으면 화살표가 이름과 글 사이의 구분 글자일 수 있다 (`(귓) Steve » 안녕`). 뒤에 남의 이름이 오면 남끼리의 것
                    return if (TO_OTHER.containsMatchIn(right)) No else found(from, right) ?: No
                }
                var text = right.substring(n).trimStart()
                val close = if (open >= 0) "])>"["[(<".indexOf(left[open])] else null
                if (close != null && text.startsWith(close)) text = text.substring(1)
                else if (!marked && !TOLD.containsMatchIn(right.substring(n))) return null
                return found(from, DIVIDER.replaceFirst(text, "")) ?: No
            }
            return null
        }

        /** 이름이 아니라 꾸밈이나 귓말 표시뿐인지 */
        private fun bare(s: String) = s.none { it.isLetterOrDigit() } || onlyMark(s)

        /** 닫히지 않은 마지막 `[`·`(`·`<` 의 자리, 없으면 -1. 화살표(`->`)의 `>` 는 괄호가 아니다 */
        private fun openBracket(s: String): Int {
            var depth = 0
            for (i in s.indices.reversed()) when (s[i]) {
                ']', ')' -> depth++
                '>' -> if (i == 0 || s[i - 1] !in "-=~>") depth++
                '[', '(', '<' -> if (depth == 0) return i else depth--
            }
            return -1
        }

        private fun noGroups(s: String) = GROUP.replace(s, " ")
        private fun insideGroup(s: String, at: Int) = GROUP.findAll(s).any { at in it.range }

        // ---------------------------------------------------- 문장

        fun phrase(line: String): Found? {
            val head = line.take(HEAD + MAX_TEXT)
            FROM.find(head)?.let { m -> return found(pick(m.groupValues[1]) ?: return null, m.groupValues[2]) }
            for (p in PHRASES) {
                val m = p.find(head) ?: continue
                val (who, mid, tail, text) = m.destructured
                if (SPOKEN.containsMatchIn(noGroups(who))) return No // 이미 말한 사람이 있다 (`Steve ➜ Alex가 귓말 보냄: ㅋㅋ`)
                if (ABOUT.containsMatchIn(mid) || ABOUT.containsMatchIn(tail)) return No

                if (TO_SOMEONE.containsMatchIn(noGroups(who))) return No
                val from = pick(who) ?: return No
                if (isMe(from)) return No
                return found(from, text) ?: No
            }
            return null
        }

        // ---------------------------------------------------- 표시 + 이름

        fun tag(line: String): Found? {
            var rest = line
            var hit = false
            var mail = false
            for (k in 0 until 3) {
                val g = LEAD.find(rest) ?: break
                val inside = g.value.trim().let { it.substring(1, it.length - 1) }
                rest = rest.substring(g.range.last + 1)
                if (!MARKED.containsMatchIn(inside) || CLOCK.containsMatchIn(inside)) continue
                if (ABOUT.containsMatchIn(inside)) return No
                if (TO_SOMEONE.containsMatchIn(inside)) return No
                hit = true
                // 괄호 안에 이름도: [귓속말 | Steve] · [Steve님의 귓속말]
                val name = MARKED.replace(inside, " ")
                if (NAME.containsMatchIn(name)) {
                    val from = pick(name) ?: return No
                    return if (isMe(from)) No else found(from, DIVIDER.replaceFirst(rest, "")) ?: No
                }
                break
            }
            if (!hit) {
                val m = BARE_MARK.find(line) ?: return null
                mail = line[0] == '✉'
                rest = line.substring(m.range.last + 1)
            }
            val m = WHO_SAYS.find(rest.take(HEAD + MAX_TEXT)) ?: return No
            val (who, text) = m.destructured
            if (TO_SOMEONE.containsMatchIn(noGroups(who).trim()) || text.startsWith("/")) return No
            val from = pick(who) ?: return No
            // ✉ 는 우편 표시로도 쓴다 (`✉ 우편함: 3통`) → 닉네임이 있을 때만
            return if (isMe(from) || mail && !NAME.matches(from)) No else found(from, text) ?: No
        }

        // ---------------------------------------------------- 이름

        /** 칭호·레벨·'님' 을 빼고 이름만. 이름으로 볼 것이 없으면 null */
        private fun pick(segment: String): String? {
            // 별명(닉네임)은 게임에 보이는 그대로 — 별명만으로는 누구인지 모를 수 있다
            NICKED.find(segment)?.let { m -> if (!LEVEL.matches(m.groupValues[2])) return m.groupValues[1] + "(" + m.groupValues[2] + ")" }
            var s = noGroups(segment).trim()
            if (s.isEmpty()) s = GROUP.findAll(segment).lastOrNull()?.value?.drop(1)?.dropLast(1)?.trim().orEmpty()
            val words = NAME.findAll(s).map { it.value }.filter { w -> w.length >= 3 && w.any { it.isLetter() } && !LEVEL.matches(w) && w.lowercase() !in NOT_NAMES }.toList()
            (words.takeIf { it.size > 1 }?.firstOrNull(known) ?: words.lastOrNull())?.let { return it }
            s = s.trim { !it.isLetterOrDigit() }.removeSuffix("님").trim()
            if (s.isEmpty() || s.lowercase() in NOT_NAMES || s.none { it.isLetter() }) return null
            if (isMe(s)) return s
            // 영문 닉네임이 없는 서버(한글 별명): 낱말 하나만 이름으로 본다 — `상대를 찾을 수 없습니다` 는 이름이 아니다
            return if (' ' in s || s.length < 2) null else cut(s, MAX_FROM)
        }

        private fun found(from: String, text: String): Yes? {
            val t = text.trim()
            return if (t.isEmpty()) null else Yes(Whisper(from, if (t.length > MAX_TEXT) cut(t, MAX_TEXT) + "…" else t))
        }

        private fun cut(s: String, n: Int): String = if (s.length <= n) s else s.take(if (s[n - 1].isHighSurrogate()) n - 1 else n)
    }

    private val TO_ME = listOf("에게", "께", "한테")
}
