package kr.jamsuham.cloud

import com.google.gson.Gson
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date

/**
 * 이용 기간이 바뀐 일 하나 (기록 파일의 한 줄). 바뀌기 전·후의 기간·동시 잠수 수·정지를 함께 적는다.
 * [kind] = key | deposit | admin_extend | admin_set | suspend | unsuspend (payment 는 자동결제 단계용 이름으로 남겨 둠).
 * [ref] = 근거 (key:<키>, dep:<입금 번호>, admin:<요청 번호>) — 같은 근거는 한 번만 반영된다.
 * [by] = member:<회원 id> | admin:<uuid> | system. 기간은 epoch ms, 무기한은 [MemberRec.FOREVER].
 */
data class LedgerEntry(
    val seq: Long,
    val at: Long,
    val member: String,
    val kind: String,
    val ref: String,
    val by: String,
    val plan: String? = null,
    val days: Int? = null,
    val forever: Boolean = false,
    val untilBefore: Long?,
    val untilAfter: Long?,
    val sessionsBefore: Int,
    val sessionsAfter: Int,
    val suspendedBefore: Boolean,
    val suspendedAfter: Boolean,
    val note: String? = null,
)

/**
 * 이용 기간 기록 파일 `data/ledger.jsonl`: 한 줄에 하나씩 덧붙이기만 하고 덮어쓰지 않는다 (분쟁·실수 되돌리기용).
 * 한 줄을 쓰면 디스크까지 내린 뒤에야(fsync) 돌아온다 → 회원 파일은 그 뒤에 고친다 (License).
 * 열 때 쓰다가 꺼져 끝 줄이 깨져 있으면 원본을 `ledger.jsonl.broken-<시각>` 으로 복사해 두고 온전한 줄만 다시 쓴다.
 */
class Ledger(private val file: File) {
    private val gson = Gson()
    private val list = ArrayList<LedgerEntry>()
    private val refs = HashSet<String>()
    private var lastSeq = 0L

    init {
        file.absoluteFile.parentFile?.mkdirs()
        if (file.exists()) load()
    }

    private fun load() {
        val text = String(file.readBytes(), Charsets.UTF_8)
        val parts = text.split('\n')
        val rows = parts.dropLast(1)
        val good = ArrayList<String>()
        var lastRowBroken = false
        for ((i, raw) in rows.withIndex()) {
            val line = raw.removeSuffix("\r")
            if (line.isBlank()) continue
            val e = parse(line)
            lastRowBroken = e == null
            if (e == null) {
                Log.w("기록 파일(${file.name}) ${i + 1}번째 줄을 읽지 못해 건너뜁니다")
                continue
            }
            good.add(line)
            add(e)
        }
        // 마지막 조각 = 마지막 줄바꿈 뒤. 비어 있지 않으면 줄바꿈 없이 끝난 것 (쓰다가 꺼짐)
        if (parts.last().isEmpty() && !lastRowBroken) return
        // 끝 줄이 깨졌다: 원본을 그대로 남겨 두고 온전한 줄만 다시 쓴다 (깨진 줄 뒤에 이어 쓰면 다음 줄까지 망가진다)
        val copy = File(file.absoluteFile.parentFile, "${file.name}.broken-" + SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(Date()))
        Files.copy(file.toPath(), copy.toPath())
        file.writeAtomic(good.joinToString("") { it + "\n" })
        Log.w("기록 파일(${file.name})의 끝 줄이 깨져 있어 온전한 줄 ${good.size}개만 남겼습니다 (원본: ${copy.name})")
    }

    /** 한 줄을 읽는다. JSON 이 아니거나 꼭 있어야 할 값이 없으면 null */
    @Suppress("SENSELESS_COMPARISON")
    private fun parse(line: String): LedgerEntry? {
        val e = try {
            gson.fromJson(line, LedgerEntry::class.java)
        } catch (_: Exception) {
            null
        } ?: return null
        // Gson 은 파일에 없는 값을 null 로 둔다
        return if (e.seq > 0 && e.member != null && e.kind != null && e.ref != null && e.by != null) e else null
    }

    private fun add(e: LedgerEntry) {
        list.add(e)
        refs.add(e.ref)
        if (e.seq > lastSeq) lastSeq = e.seq
    }

    /**
     * 한 줄을 덧붙이고 디스크까지 내린다. [make] 는 이번 번호(마지막 번호 + 1)로 줄을 만든다.
     * 쓰다가 실패하면 쓰기 전 길이로 되돌리고 던진다 (반쯤 쓴 줄 뒤에 다음 줄이 붙지 않게)
     */
    @Synchronized
    fun append(make: (seq: Long) -> LedgerEntry): LedgerEntry {
        val e = make(lastSeq + 1)
        require(e.seq == lastSeq + 1) { "기록 번호가 맞지 않습니다" }
        val bytes = (gson.toJson(e) + "\n").toByteArray(Charsets.UTF_8)
        val size = file.length()
        try {
            FileOutputStream(file, true).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
        } catch (t: Throwable) {
            try {
                RandomAccessFile(file, "rw").use { it.setLength(size) }
            } catch (_: Exception) {
            }
            throw t
        }
        add(e)
        return e
    }

    /** 이 근거로 이미 바뀐 적이 있는지 */
    @Synchronized
    fun has(ref: String): Boolean = ref in refs

    @Synchronized
    fun entries(): List<LedgerEntry> = list.toList()

    /** 그 회원의 기록, 최근 것부터 [limit] 개 */
    @Synchronized
    fun of(member: String, limit: Int): List<LedgerEntry> = list.asReversed().asSequence().filter { it.member == member }.take(limit).toList()
}
