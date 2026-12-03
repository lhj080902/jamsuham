package kr.jamsuham.core.report

import kr.jamsuham.core.tr

/**
 * 이용자가 개발자에게 보내는 "오류 보내기" 글을 만든다.
 * 앱이 스스로 보내는 것은 없다 — 앱은 이 글을 화면에 그대로 보여 주고, 이용자가 메일 앱으로 보낸다.
 * 화면·파일·메일은 앱 쪽(`CrashLog`, `ErrorReports`)이 맡고, 여기에는 PC 에서 시험할 수 있는 판단만 둔다.
 */
object ErrorReport {
    // 되풀이 횟수를 모두 묶어 둔다: 끊기지 않는 긴 글자열(서버가 보낸 긴 끊김 사유 등)에서 걸리는 시간이 길이의 제곱으로 늘지 않게
    private val EMAIL = Regex("[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]{1,63}(?:\\.[A-Za-z0-9-]{1,63}){0,8}\\.[A-Za-z]{2,24}")
    private val JWT = Regex("eyJ[A-Za-z0-9_-]{5,2048}\\.[A-Za-z0-9_-]{5,2048}(?:\\.[A-Za-z0-9_-]{0,2048})?")
    private val BEARER = Regex("(?i)(bearer\\s{1,8})[^\\s\"',;]+")
    // access_token=…, "refresh_token":"…", password: … 처럼 이름으로 알 수 있는 값
    private val NAMED = Regex("(?i)([a-z_]{0,32}(?:token|secret|password|passwd|passphrase|authorization|cookie|sess(?:ion)?_?id))(\"?\\s{0,8}[=:]\\s{0,8}\"?)([^\\s\"&,;}]+)")
    // pass= · pwd= · user_pass= 처럼 짧은 이름. 앞에 다른 글자가 붙은 낱말(bypass, compass)은 비밀번호가 아니다
    private val SHORT = Regex("(?i)(?<![a-z0-9])((?:[a-z_]{0,32}_)?(?:pass|pwd))(\"?\\s{0,8}[=:]\\s{0,8}\"?)([^\\s\"&,;}]+)")
    // 로그인이 끝나 돌아오는 주소의 ?code=… (한 번 쓰는 값이지만 남길 이유가 없다). 주소 밖의 "error code=404" 는 건드리지 않는다
    private val QUERY_CODE = Regex("(?i)([?&]code=)[^\\s&#\"']{1,4096}")
    // Cookie: a=1; b=2 — 한 줄에 여러 개가 이어지므로 그 줄의 끝까지
    private val COOKIE_LINE = Regex("(?i)((?:set-)?cookie2?\"?\\s{0,8}:\\s{0,8}\"?)[^\\r\\n\"]{1,8192}")
    // 토큰처럼 생긴 긴 글자열. 점·$·/ 는 넣지 않는다 (클래스 이름·오류 위치·파일 경로·주소가 한 덩어리로 잡히지 않게)
    private val LONG = Regex("[A-Za-z0-9_\\-+=!*~]{40,}")

    /** 오류 한 겹의 종류·메시지로 적는 글자 수 */
    private const val MAX_MESSAGE = 2_000

    /**
     * 로그인 정보처럼 보이는 것과 메일 주소를 가린다. 로그에 토큰을 적는 곳은 없지만(만일에 대비),
     * 로그인 서버가 돌려준 오류 글이나 주소에 섞여 들어올 수 있다.
     * 그대로 두는 것: 클래스 이름·오류 위치, UUID, 서버 주소, 파일 경로 — 원인을 찾는 데 필요하다.
     */
    fun scrub(text: String): String {
        var s = EMAIL.replace(text, "***@***")
        s = JWT.replace(s, "****")
        s = BEARER.replace(s) { it.groupValues[1] + "****" }
        s = COOKIE_LINE.replace(s) { it.groupValues[1] + "****" }
        s = QUERY_CODE.replace(s) { it.groupValues[1] + "****" }
        s = NAMED.replace(s) { it.groupValues[1] + it.groupValues[2] + "****" }
        s = SHORT.replace(s) { it.groupValues[1] + it.groupValues[2] + "****" }
        // 숫자가 하나도 없으면 토큰이 아니라 긴 이름으로 본다
        s = LONG.replace(s) { m -> if (m.value.any { it in '0'..'9' }) "****" else m.value }
        return s
    }

    /**
     * 오류를 글로. 원인(Caused by)을 따라가며 겹마다 종류·메시지와 앞쪽 위치 [framesPerCause] 줄만 적는다
     * — 전체를 적으면 메일에 다 못 싣고, 정작 중요한 맨 안쪽 원인이 잘린다.
     */
    fun describe(t: Throwable, framesPerCause: Int = 14, maxCauses: Int = 6): String {
        val out = StringBuilder()
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        var cur: Throwable? = t
        var n = 0
        while (cur != null && n < maxCauses && seen.add(cur)) {
            if (n > 0) out.append("Caused by: ")
            // 메시지가 터무니없이 길면(서버가 보낸 글이 통째로 든 오류) 앞부분만
            val head = cur.toString()
            out.append(if (head.length > MAX_MESSAGE) head.take(MAX_MESSAGE) + "…" else head).append('\n')
            val frames = try { cur.stackTrace } catch (_: Throwable) { emptyArray<StackTraceElement>() }
            for (f in frames.take(framesPerCause)) out.append("    at ").append(f.toString()).append('\n')
            if (frames.size > framesPerCause) out.append("    ... ").append(frames.size - framesPerCause).append(" more\n")
            cur = try { cur.cause } catch (_: Throwable) { null }
            n++
        }
        return out.toString().trimEnd()
    }

    /**
     * 보낼 글 한 덩어리: [header](앱·기기 정보) → [crash](앱이 꺼졌을 때의 오류, 없으면 null) → [recent](최근 오류 기록).
     * 전체를 [scrub] 하고 [maxChars] 를 넘지 않게 자른다: 머리말은 그대로, 오류는 앞부분과 맨 안쪽 원인, 최근 기록은 뒤쪽(새것)을 남긴다.
     */
    fun compose(header: String, crash: String?, recent: List<String>, maxChars: Int): String {
        val h = scrub(header.trim())
        val c = crash?.let { scrub(it.trim()) }?.takeIf { it.isNotEmpty() }
        val r = recent.map { scrub(it) }
        val crashTitle = tr("[앱이 꺼졌을 때의 오류]", "[Crash]")
        val recentTitle = tr("[최근 오류 기록]", "[Recent errors]")
        val none = tr("(없음)", "(none)")

        fun build(crashText: String?, lines: List<String>, cut: Boolean): String = buildString {
            append(h)
            if (crashText != null) append("\n\n").append(crashTitle).append('\n').append(crashText)
            append("\n\n").append(recentTitle).append('\n')
            if (cut) append("…\n")
            append(if (lines.isEmpty() && !cut) none else lines.joinToString("\n"))
        }

        val full = build(c, r, false)
        if (full.length <= maxChars) return full
        // 오류 글과 최근 기록을 뺀 뼈대의 길이
        var room = maxChars - build(c?.let { "" }, emptyList(), true).length
        if (room <= 0) return full.take(maxChars.coerceAtLeast(0))
        // 최근 기록이 있으면 오류 글은 남은 자리의 60% 까지
        val crashRoom = when {
            c == null -> 0
            r.isEmpty() -> room
            else -> minOf(c.length, room * 6 / 10)
        }
        val crashText = c?.let { cutCrash(it, crashRoom) }
        room -= crashText?.length ?: 0
        val kept = ArrayDeque<String>()
        var used = 0
        for (line in r.asReversed()) {
            val need = line.length + if (kept.isEmpty()) 0 else 1
            if (used + need > room) break
            kept.addFirst(line)
            used += need
        }
        return build(crashText, kept, kept.size < r.size).take(maxChars)
    }

    /**
     * 오류 글을 [room] 글자에 맞춘다. 원인이 여러 겹이면 앞부분(빌드·바깥 오류)과 **맨 안쪽 원인**을 남기고 가운데를 덜어 낸다
     * — 진짜 원인은 대개 맨 안쪽에 있는데 앞에서부터만 자르면 그것이 빠진다.
     */
    private fun cutCrash(text: String, room: Int): String {
        if (text.length <= room) return text
        if (room <= 1) return text.take(room.coerceAtLeast(0))
        val at = text.lastIndexOf("\nCaused by: ")
        if (at > 0) {
            val tail = text.substring(at + 1).take(room / 2)
            val headRoom = room - tail.length - 3
            // 머리가 맨 안쪽 원인에 닿으면 덜어 낼 가운데가 없다 — 그대로 이어 붙이면 그 원인이 두 번 실리고 위치 줄이 밀려난다
            if (headRoom in 1 until at) return text.take(headRoom) + "\n…\n" + tail
        }
        return text.take(room - 1) + "…"
    }

    /** 최근 줄을 [capacity] 개까지만 들고 있는 통. 한 항목은 [maxLine] 글자까지. 여러 스레드에서 넣는다 */
    class Ring(private val capacity: Int, private val maxLine: Int = 600) {
        private val lines = ArrayDeque<String>()

        fun add(line: String) {
            val v = if (line.length > maxLine) line.take(maxLine) + "…" else line
            synchronized(lines) {
                lines.addLast(v)
                while (lines.size > capacity) lines.removeFirst()
            }
        }

        fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

        fun clear() = synchronized(lines) { lines.clear() }
    }
}
