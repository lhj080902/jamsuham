package kr.jamsuham.core.update

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kr.jamsuham.core.tr

/** 패치노트의 한 버전. [groups] = 묶음 제목(새로 생김·좋아짐·고침)과 그 줄들, [how] = 쓰는 법의 제목과 차례대로 할 일 (지금 언어) */
class PatchNote(val version: String, val date: String, val groups: List<Pair<String, List<String>>>, val how: List<Pair<String, List<String>>> = emptyList())

/**
 * 앱 패치노트 (2.8.0). 글은 앱의 `assets/patchnotes.json`, 창은 앱의 `Notes` — 여기는 읽기와 판단만 (`harness patchnotes`).
 * 웹의 패치노트는 따로 있다 (`web/patchnotes.js`, 같은 규칙).
 */
object PatchNotes {
    /**
     * [json] = `[{"v": "2.8.0", "d": "2026-12-20", "add": [["한국어", "English"]], "better": …, "fix": …}, …]`, 최신이 위.
     * 쓰는 법은 `"how": [{"t": [제목], "steps": [줄, …]}, …]`.
     * 셋째 칸이 있는 줄(쓰는 법은 제목)은 그 판에서만 나온다: "github" (2.9.0) · "play" (2.10.0 — Play 판에는 늦게 들어간 것). [play] = 지금이 Play 판인지. 남는 줄이 없는 버전도 뺀다
     */
    fun parse(json: String, play: Boolean = false): List<PatchNote> {
        fun here(line: JsonArray) = line.size() < 3 || line[2].asString == if (play) "play" else "github"
        return JsonParser.parseString(json).asJsonArray.map { it.asJsonObject }.map { n ->
            val groups = listOf("add" to tr("새로 생김", "New"), "better" to tr("좋아짐", "Improved"), "fix" to tr("고침", "Fixed"))
            PatchNote(n["v"].asString, n["d"].asString, groups.mapNotNull { (key, title) ->
                n.getAsJsonArray(key)?.map { it.asJsonArray }?.filter(::here)?.takeIf { it.isNotEmpty() }?.let { lines -> title to lines.map(::text) }
            }, n.getAsJsonArray("how")?.map { it.asJsonObject }?.filter { here(it.getAsJsonArray("t")) }
                ?.map { h -> text(h.getAsJsonArray("t")) to h.getAsJsonArray("steps").map { text(it.asJsonArray) } }.orEmpty())
        }.filter { it.groups.isNotEmpty() }
    }

    private fun text(line: JsonArray) = tr(line[0].asString, line[1].asString)

    /**
     * 처음 열었을 때 저절로 띄울 것: 마지막으로 본 버전 [seen] 뒤에 나온 것. 본 적이 없으면 맨 위 하나만 —
     * 업데이트한 것이 아니라 새로 설치했으면([updated] = false) 바뀐 것이 없으므로 아무것도
     */
    fun unseen(notes: List<PatchNote>, seen: String?, updated: Boolean): List<PatchNote> {
        val last = seen?.let(::number) ?: return if (updated) notes.take(1) else emptyList()
        return notes.filter { n -> number(n.version)?.let { it > last } == true }
    }

    /** "2.10.0" → 견줄 수 있는 수 (모양이 다르면 null) */
    private fun number(version: String): Long? {
        val parts = version.split('.').map { it.toIntOrNull() ?: return null }
        return if (parts.size == 3) parts[0] * 1_000_000_000_000L + parts[1] * 1_000_000L + parts[2] else null
    }
}
