package kr.jamsuham.core.window

import com.viaversion.nbt.tag.ByteArrayTag
import com.viaversion.nbt.tag.CompoundTag
import com.viaversion.nbt.tag.IntArrayTag
import com.viaversion.nbt.tag.ListTag
import com.viaversion.nbt.tag.LongArrayTag
import com.viaversion.nbt.tag.StringTag
import com.viaversion.nbt.tag.Tag
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * 연결 하나의 서버 창: 번호를 붙이고, 화면에서 누른 것이 지금 창의 무엇인지 찾는다. 그 연결의 네티 스레드에서만 부른다.
 *
 * 도스온라인 같은 서버는 창을 0.45초마다 다시 보내면서 누르는 값 앞의 차례 번호(`5|…`)를 올린다. 그래서 화면이 본 창과 지금 창이 늘 조금 다르다 →
 * 차례 번호만 빼고 동작이 똑같고 이름·설명도 같은 것을 지금 창에서 찾아 가장 새 값으로 누른다. 없으면 누르지 않는다(다른 상품을 사게 되는 것보다 낫다).
 * - 차례 번호로 보는 것은 창 안의 누르는 값들이 모두 같은 번호로 시작할 때뿐(`1|buy`·`2|buy` 의 번호는 상품 번호다). 그것도 상품마다 다른 번호일 수 있어서(상품 하나를 보여 주는 창),
 *   본문에 적힌 글이 수 말고는 그대로이거나, 이 서버가 다른 것은 그대로 두고 그 번호만 바꿔 보낸 적이 있어야 한다
 * - 값이 상품이 아니라 자리의 번호인 서버가 많다(`5|s1`) → 이름·설명이 없는 그림 단추는 그 그림을, 이름이 같은 단추가 여럿이면 창의 나머지 글도 견준다
 * - 제목이 같아도 누르는 곳이 절반도 안 남으면 다른 화면이라 새 번호를 준다 (도스온라인은 제목이 모두 비어 있다. 화면은 새 번호의 창이 뜬 직후에는 누르지 않는다)
 */
class WindowDesk {
    /** [result] = "sent" | "changed"(다른 모습이나 다른 창으로 바뀌어 누르지 않음) | "closed"(떠 있는 창이 없음) */
    class Found(val result: String, val target: WindowTarget? = null)

    /**
     * 한 모습의 누르는 곳들을 견줄 것 (차례 = 누르는 번호). [acts] 동작, [keys] 동작과 보이는 것, [number] 누르는 값들의 하나뿐인 앞 번호(위의 둘에서는 뺐다), [text] 본문에 적힌 글([written]).
     * 값이 아주 길 수 있어 짧게 줄인 것만 갖고 있는다
     */
    private class Face(val acts: List<String>, val keys: List<String>, val number: String?, val text: String)
    private class Old(val rev: Int, val face: Face, val until: Long)

    private var window: ServerWindow? = null
    private var targets: List<WindowTarget> = emptyList()
    private var face = Face(emptyList(), emptyList(), null, "")
    private val old = ArrayDeque<Old>()
    /** 이 서버의 앞 번호는 창을 보낼 때마다 오르는 차례 번호다 */
    private var counts = false

    fun open(r: WindowReading, now: Long): ServerWindow {
        close()
        targets = r.targets
        face = faceOf(r)
        return r.window.copy(id = ids.incrementAndGet(), rev = 1).also { window = it }
    }

    /** 같은 제목의 새 내용. 보이는 것도 누르는 곳도 그대로면 null */
    fun refresh(r: WindowReading, now: Long): ServerWindow? {
        val was = window ?: return open(r, now)
        val f = faceOf(r)
        if (f.acts.count { it in face.acts } * 2 < f.acts.size) return open(r, now)
        if (f.number != face.number && f.keys == face.keys && f.text == face.text) counts = true
        targets = r.targets // 달라진 것이 없어도 차례 번호는 가장 새것으로
        if (f.keys == face.keys && r.window.copy(id = was.id, rev = was.rev) == was) return null
        while (old.isNotEmpty() && (old.first().until < now || old.size >= MAX_OLD)) old.removeFirst()
        old += Old(was.rev, face, now + KEEP_MS)
        face = f
        return r.window.copy(id = was.id, rev = was.rev + 1).also { window = it }
    }

    fun close() {
        window = null
        targets = emptyList()
        old.clear()
    }

    /** 화면이 창 [id] 의 [rev] 번째 모습에서 [k] 번을 눌렀다 */
    fun find(id: Int, rev: Int, k: Int, now: Long): Found {
        val w = window ?: return Found("closed")
        if (w.id != id) return Found("changed")
        if (rev == w.rev) return targets.getOrNull(k)?.let { Found("sent", it) } ?: Found("changed")
        val seen = old.firstOrNull { it.rev == rev && it.until >= now }?.face ?: return Found("changed")
        val i = seen.keys.getOrNull(k)?.let { face.keys.indexOf(it) } ?: -1
        return if (i < 0 || (seen.number != face.number && !counts && seen.text != face.text)) Found("changed") else Found("sent", targets[i])
    }

    private companion object {
        const val KEEP_MS = 3_000L
        /** 지난 화면은 이만큼까지만 (1초에 20번씩 3초) */
        const val MAX_OLD = 60
        val NUMBER = Regex("^\\d{1,12}\\|")

        /** 창 번호: 다시 접속하거나 다른 컴퓨터로 옮겨 가도 예전 화면의 누르기가 새 창에 맞지 않게 아무 수에서 시작한다 */
        val ids = AtomicInteger(Random.nextInt(1, 1_000_000_000))

        fun faceOf(r: WindowReading): Face {
            val actions = r.targets.map { it.action }
            val numbers = HashSet<String>()
            for (a in actions) if (a != null) numbers(a, numbers)
            val sha = MessageDigest.getInstance("SHA-256")
            fun short(s: String) = Base64.getEncoder().encodeToString(sha.digest(s.toByteArray()))
            val acts = actions.map { a -> short(StringBuilder().also { write(a, numbers.size == 1, it) }.toString()) }
            val drawn by lazy { drawn(r.window) }
            val looks = r.targets.mapIndexed { i, t ->
                val sb = StringBuilder()
                for (l in t.looks) {
                    if (l is Tag) write(l, false, sb) else sb.append(l)
                    sb.append('\n')
                }
                short(if (sb.isEmpty()) drawn[i].toString() else sb.toString())
            }
            val rest by lazy { short(words(r.window)) }
            val many = looks.groupingBy { it }.eachCount()
            val times = HashMap<String, Int>()
            val keys = looks.mapIndexed { i, l ->
                val key = acts[i] + l + if (many.getValue(l) > 1) rest else ""
                key + "#" + times.merge(key, 1, Int::plus) // 동작도 이름도 같은 것(제목이 같은 자식 창)은 몇째인지로
            }
            return Face(acts, keys, numbers.singleOrNull(), short(written(r.window)))
        }

        /** 수에 쓰이는 글자 — 시계·값처럼 저절로 바뀌는 수는 달라도 같은 것으로 본다 (999 → 1,000 도) */
        fun digit(c: Char) = c in '0'..'9' || c == ',' || c == '.'

        /** 창에 보이는 것 모두, 수만 빼고 */
        fun words(w: ServerWindow) = w.toString().filterNot(::digit)

        /** 본문에 적힌 글만, 수를 빼고. 그림 글자(개인용 영역 — 둘로 나뉜 글자도 함께)도 뺀다: 도스온라인의 창 위에는 다시 올 때마다 다음 장으로 바뀌는 움직이는 그림이 있고, 수의 폭이 바뀌면 자리를 맞추는 빈칸 글자도 바뀐다 */
        fun written(w: ServerWindow) = w.body.flatMap { it.lines }.flatten().joinToString("") { it.text }.filterNot { digit(it) || it in '\uD800'..'\uF8FF' }

        /** 누르는 번호 → 거기에 그려진 글자와 그 글꼴 */
        fun drawn(w: ServerWindow): Map<Int, StringBuilder> {
            val out = HashMap<Int, StringBuilder>()
            for (b in w.body) for (l in b.lines) for (p in l) {
                val s = w.styles[p.style]
                if (s.press >= 0) out.getOrPut(s.press) { StringBuilder() }.append(s.font).append(p.text)
            }
            return out
        }

        fun numbers(t: Tag, out: MutableSet<String>) {
            when (t) {
                is StringTag -> NUMBER.find(t.value)?.let { out += it.value }
                is CompoundTag -> for ((_, v) in t) numbers(v, out)
                is ListTag<*> -> for (v in t.value) numbers(v, out)
                else -> {}
            }
        }

        /** 태그를 한 가지 모양의 글로 (묶음의 이름 차례가 달라도 같게) */
        fun write(t: Tag?, strip: Boolean, sb: StringBuilder) {
            when (t) {
                null -> sb.append('-')
                is StringTag -> sb.append('"').append(if (strip) t.value.replace(NUMBER, "") else t.value).append('"')
                is CompoundTag -> {
                    sb.append('{')
                    for (k in t.keySet().sorted()) {
                        sb.append(k).append(':')
                        write(t[k], strip, sb)
                        sb.append(',')
                    }
                    sb.append('}')
                }
                is ListTag<*> -> {
                    sb.append('[')
                    for (v in t.value) {
                        write(v, strip, sb)
                        sb.append(',')
                    }
                    sb.append(']')
                }
                is ByteArrayTag -> sb.append(t.value.contentToString())
                is IntArrayTag -> sb.append(t.value.contentToString())
                is LongArrayTag -> sb.append(t.value.contentToString())
                else -> sb.append(t.tagId).append('/').append(t.value)
            }
        }
    }
}
