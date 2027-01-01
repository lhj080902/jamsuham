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
 * 차례 번호로 보는 것은 창 안의 누르는 값들이 모두 같은 번호로 시작할 때뿐이다 — `1|buy`·`2|buy` 의 번호는 상품 번호다.
 */
class WindowDesk {
    /** [result] = "sent" | "changed" | "closed" */
    class Found(val result: String, val target: WindowTarget? = null)

    /** 지난 화면의 누르는 곳들 (차례 = 누르는 번호) */
    private class Old(val rev: Int, val keys: List<String>, val until: Long)

    private var window: ServerWindow? = null
    private var targets: List<WindowTarget> = emptyList()
    private var keys: List<String> = emptyList()
    private val old = ArrayDeque<Old>()

    fun open(r: WindowReading, now: Long): ServerWindow {
        close()
        targets = r.targets
        keys = keysOf(r.targets)
        return r.window.copy(id = ids.incrementAndGet(), rev = 1).also { window = it }
    }

    /** 같은 창의 새 내용. 보이는 것도 누르는 곳도 그대로면 null */
    fun refresh(r: WindowReading, now: Long): ServerWindow? {
        val was = window ?: return open(r, now)
        val k = keysOf(r.targets)
        targets = r.targets // 달라진 것이 없어도 차례 번호는 가장 새것으로
        if (k == keys && r.window.copy(id = was.id, rev = was.rev) == was) return null
        while (old.isNotEmpty() && (old.first().until < now || old.size >= MAX_OLD)) old.removeFirst()
        old += Old(was.rev, keys, now + KEEP_MS)
        keys = k
        return r.window.copy(id = was.id, rev = was.rev + 1).also { window = it }
    }

    fun close() {
        window = null
        targets = emptyList()
        keys = emptyList()
        old.clear()
    }

    /** 화면이 창 [id] 의 [rev] 번째 모습에서 [k] 번을 눌렀다 */
    fun find(id: Int, rev: Int, k: Int, now: Long): Found {
        val w = window
        if (w == null || w.id != id) return Found("closed")
        val seen = if (rev == w.rev) keys else old.firstOrNull { it.rev == rev && it.until >= now }?.keys
        val key = seen?.getOrNull(k) ?: return Found("changed")
        val i = if (rev == w.rev) k else keys.indexOf(key)
        return if (i < 0) Found("changed") else Found("sent", targets[i])
    }

    private companion object {
        const val KEEP_MS = 3_000L
        /** 지난 화면은 이만큼까지만 (1초에 20번씩 3초) */
        const val MAX_OLD = 60
        val NUMBER = Regex("^\\d{1,12}\\|")

        /** 창 번호: 다시 접속하거나 다른 컴퓨터로 옮겨 가도 예전 화면의 누르기가 새 창에 맞지 않게 아무 수에서 시작한다 */
        val ids = AtomicInteger(Random.nextInt(1, 1_000_000_000))

        /** 누르는 곳마다 견줄 것: 동작(차례 번호를 뺌)과 사람이 보는 것. 값이 아주 길 수 있어 짧게 줄인 것만 갖고 있는다 */
        fun keysOf(targets: List<WindowTarget>): List<String> {
            val actions = targets.map { it.action }
            val numbers = HashSet<String>()
            for (a in actions) if (a != null) numbers(a, numbers)
            val strip = numbers.size == 1
            val sha = MessageDigest.getInstance("SHA-256")
            return targets.mapIndexed { i, t ->
                val sb = StringBuilder()
                write(actions[i], strip, sb)
                for (l in t.looks) {
                    sb.append('\n')
                    if (l is Tag) write(l, false, sb) else sb.append(l)
                }
                Base64.getEncoder().encodeToString(sha.digest(sb.toString().toByteArray()))
            }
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
