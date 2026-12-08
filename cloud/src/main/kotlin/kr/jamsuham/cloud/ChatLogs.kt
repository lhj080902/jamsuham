package kr.jamsuham.cloud

import kr.jamsuham.core.LogLine
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** 채팅 기록 하루치 (날짜 목록용) */
data class ChatLogDay(val date: String, val bytes: Long)

/**
 * 채팅 기록 (3.3.0, 설계 7절 3단계): `data/chatlogs/<회원 id>/<서버 id>/<yyyy-MM-dd>.txt` — 날짜는 한국 시간.
 * 한 줄은 앱의 ChatLog 와 같은 모양: `[HH:mm:ss] ` + (안내 `* ` / 오류 `! `) + 글 (줄바꿈은 빈칸).
 * 하루 파일은 [dayCap] 까지(넘게 되면 멈춤 안내 한 줄), 회원 합계가 [memberCap] 을 넘으면 그 회원의 가장 오래된 날짜 파일부터 지우고,
 * 오늘을 넣어 [keepDays] 개 날짜보다 오래된 파일은 지운다 ([sweep]).
 *
 * 줄은 모아 두었다가 [start] 의 전용 스레드가 1초마다 적는다. 지우기([deleteServer]·[deleteMember])는 아직 안 적은 그 서버·회원의 줄도 버린다 —
 * 지운 뒤에 밀린 줄이 파일을 다시 만들지 않게. 모든 공개 함수는 잠금 하나 안에서 돈다(쓰기·지우기·정리가 서로 끼어들지 않음).
 */
class ChatLogs(
    private val root: File,
    private val zone: ZoneId = SEOUL,
    private val dayCap: Long = DAY_CAP,
    private val memberCap: Long = MEMBER_CAP,
    private val keepDays: Int = KEEP_DAYS,
) {
    private class Pending(val memberId: String, val serverId: String, val timeMs: Long, val kind: LogLine.Kind, val plain: String)

    private val lock = Any()
    private val pending = ArrayList<Pending>()
    /** [pending] 에 든 글자 수 */
    private var pendingChars = 0L
    private var exec: ScheduledExecutorService? = null
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    /** 한 줄을 모아 둔다 (적는 것은 [flush]). id 가 이상하면 버린다 — 경로를 만들 때 쓰므로 */
    fun append(memberId: String, serverId: String, timeMs: Long, kind: LogLine.Kind, plain: String) {
        if (!ID.matches(memberId) || !ID.matches(serverId)) return
        synchronized(lock) {
            pending.add(Pending(memberId, serverId, timeMs, kind, plain))
            pendingChars += plain.length
            // 적는 스레드가 돌지 않아(켜기 전·멈춤) 밀린 글자가 많으면 그 자리에서 적는다 — 줄을 잃지 않고 메모리도 다 쓰지 않게
            if (pendingChars > MAX_PENDING_CHARS) writePending()
        }
    }

    /** 모아 둔 줄을 파일에 적는다 */
    fun flush(): Unit = synchronized(lock) { writePending() }

    /** 날짜 목록 (최근 날짜부터) */
    fun days(memberId: String, serverId: String): List<ChatLogDay> = synchronized(lock) {
        if (!ID.matches(memberId) || !ID.matches(serverId)) return emptyList()
        writePending()
        val files = File(File(root, memberId), serverId).listFiles() ?: return emptyList()
        files.mapNotNull { f -> dateOf(f)?.let { ChatLogDay(it, f.length()) } }.sortedByDescending { it.date }
    }

    /** 하루치 글 전체 (아직 안 적은 줄까지). 없거나 날짜·id 가 이상하면 null */
    fun read(memberId: String, serverId: String, date: String): String? = synchronized(lock) {
        if (!ID.matches(memberId) || !ID.matches(serverId) || !DATE_REGEX.matches(date)) return null
        writePending()
        val f = File(File(File(root, memberId), serverId), "$date.txt")
        if (f.isFile) f.readText(Charsets.UTF_8) else null
    }

    /**
     * 하루치 파일과 지금 길이 (아직 안 적은 줄까지 적은 뒤). 보내는 쪽은 잠금 밖에서 그 길이만큼만 읽는다 —
     * 10MB 를 메모리에 올리지 않고, 느린 받기가 다른 회원의 기록 적기를 붙잡지 않게 (3.3.0 검토 I3). 없거나 날짜·id 가 이상하면 null
     */
    fun openDay(memberId: String, serverId: String, date: String): Pair<File, Long>? = synchronized(lock) {
        if (!ID.matches(memberId) || !ID.matches(serverId) || !DATE_REGEX.matches(date)) return null
        writePending()
        val f = File(File(File(root, memberId), serverId), "$date.txt")
        if (f.isFile) f to f.length() else null
    }

    /** 서버 하나의 기록을 지운다 (서버 삭제·기간 끝 정리) */
    fun deleteServer(memberId: String, serverId: String): Unit = synchronized(lock) {
        if (!ID.matches(memberId) || !ID.matches(serverId)) return
        pending.removeAll { it.memberId == memberId && it.serverId == serverId }
        pendingChars = pending.sumOf { it.plain.length.toLong() }
        val m = File(root, memberId)
        File(m, serverId).deleteRecursively()
        if (m.list()?.isEmpty() == true) m.delete()
    }

    /** 회원의 기록을 모두 지운다 (탈퇴) */
    fun deleteMember(memberId: String): Unit = synchronized(lock) {
        if (!ID.matches(memberId)) return
        pending.removeAll { it.memberId == memberId }
        pendingChars = pending.sumOf { it.plain.length.toLong() }
        File(root, memberId).deleteRecursively()
        Unit
    }

    /** 오래된 날짜와 회원 상한을 넘는 파일을 지우고 빈 폴더를 정리한다 */
    fun sweep(nowMs: Long): Unit = synchronized(lock) {
        writePending()
        val oldest = LocalDate.ofInstant(Instant.ofEpochMilli(nowMs), zone).minusDays(keepDays - 1L).format(dayFmt)
        for (m in root.listFiles()?.filter { it.isDirectory } ?: return) {
            val kept = ArrayList<Pair<File, String>>()
            for (s in m.listFiles()?.filter { it.isDirectory } ?: emptyList()) {
                for (f in s.listFiles() ?: emptyArray()) {
                    val d = dateOf(f) ?: continue
                    if (d < oldest) f.delete() else kept += f to d
                }
            }
            var total = kept.sumOf { it.first.length() }
            if (total > memberCap) {
                for ((f, _) in kept.sortedWith(compareBy({ it.second }, { it.first.parentFile.name }))) {
                    if (total <= memberCap) break
                    total -= f.length()
                    f.delete()
                }
            }
            for (s in m.listFiles()?.filter { it.isDirectory } ?: emptyList()) if (s.list()?.isEmpty() == true) s.delete()
            if (m.list()?.isEmpty() == true) m.delete()
        }
    }

    /** 1초마다 적기, 켤 때와 1시간마다 정리 (전용 데몬 스레드 하나) */
    fun start() {
        synchronized(lock) {
            if (exec != null) return
            val e = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "jamsu-chatlog").apply { isDaemon = true } }
            e.scheduleWithFixedDelay({ quietly { flush() } }, 1, 1, TimeUnit.SECONDS)
            e.scheduleWithFixedDelay({ quietly { sweep(System.currentTimeMillis()) } }, 0, 1, TimeUnit.HOURS)
            exec = e
        }
    }

    /** 끌 때: 스레드를 멈추고 남은 줄을 적는다 */
    fun close() {
        synchronized(lock) {
            exec?.shutdownNow()
            exec = null
        }
        quietly { flush() }
    }

    // ------------------------------------------------------------

    private fun quietly(work: () -> Unit) {
        try {
            work()
        } catch (t: Throwable) {
            Log.w("채팅 기록 정리·쓰기 실패", t)
        }
    }

    private fun dateOf(f: File): String? {
        if (!f.isFile || !f.name.endsWith(".txt")) return null
        return f.name.removeSuffix(".txt").takeIf { DATE_REGEX.matches(it) }
    }

    private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).format(dayFmt)

    private fun line(timeMs: Long, kind: LogLine.Kind, plain: String): String {
        val mark = when (kind) {
            LogLine.Kind.SYSTEM -> "* "
            LogLine.Kind.ERROR -> "! "
            LogLine.Kind.CHAT -> ""
        }
        return "[" + Instant.ofEpochMilli(timeMs).atZone(zone).format(timeFmt) + "] " + mark + plain.replace('\n', ' ').replace('\r', ' ') + "\n"
    }

    /** 잠금 안에서 */
    private fun writePending() {
        if (pending.isEmpty()) return
        val groups = LinkedHashMap<File, MutableList<Pending>>()
        for (p in pending) groups.getOrPut(File(File(File(root, p.memberId), p.serverId), date(p.timeMs) + ".txt")) { ArrayList() }.add(p)
        pending.clear()
        pendingChars = 0
        for ((f, list) in groups) {
            try {
                write(f, list)
            } catch (t: Throwable) {
                Log.w("채팅 기록을 쓰지 못했습니다: ${f.name}", t)
            }
        }
    }

    private fun write(f: File, list: List<Pending>) {
        var size = if (f.isFile) f.length() else 0L
        // 이미 멈춘 날(멈춤 안내로 끝남)이거나 상한에 닿았으면 그날은 더 적지 않는다
        if (size >= dayCap || endsWithStop(f, size)) return
        val out = StringBuilder()
        for (p in list) {
            val text = line(p.timeMs, p.kind, p.plain)
            val bytes = text.toByteArray(Charsets.UTF_8).size
            if (size + bytes > dayCap) {
                out.append(line(p.timeMs, LogLine.Kind.ERROR, STOP_NOTE))
                break
            }
            out.append(text)
            size += bytes
        }
        if (out.isEmpty()) return
        f.parentFile.mkdirs()
        Files.write(f.toPath(), out.toString().toByteArray(Charsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND)
    }

    private fun endsWithStop(f: File, size: Long): Boolean {
        if (size <= 0) return false
        val tail = STOP_TAIL.toByteArray(Charsets.UTF_8)
        if (size < tail.size) return false
        val buf = ByteArray(tail.size)
        RandomAccessFile(f, "r").use { r ->
            r.seek(size - tail.size)
            r.readFully(buf)
        }
        return buf.contentEquals(tail)
    }

    companion object {
        const val KEEP_DAYS = 30
        const val DAY_CAP = 10L * 1024 * 1024
        const val MEMBER_CAP = 300L * 1024 * 1024
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        const val STOP_NOTE = "하루 10MB 를 넘어 오늘 기록은 여기서 멈춥니다"
        private const val STOP_TAIL = "! $STOP_NOTE\n"
        /** 밀린 줄의 글자 수가 이만큼을 넘으면 1초를 기다리지 않고 적는다 */
        private const val MAX_PENDING_CHARS = 4_000_000L
        private val ID = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
