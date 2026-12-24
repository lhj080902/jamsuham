import com.google.gson.JsonParser
import kr.jamsuham.core.Lang
import kr.jamsuham.core.update.PatchNotes
import java.io.File

/**
 * 앱 패치노트(`harness patchnotes`, 저장소 맨 위 폴더에서 실행): 읽기·업데이트하고 처음 열었을 때 무엇을 띄울지,
 * 그리고 실제 글 `app/src/main/assets/patchnotes.json` 이 지금 버전(gradle.properties)의 것인지·두 언어가 다 있는지.
 * 웹의 글과 판단은 따로 있다 (`web/patchnotes.js`, `notes-test.mjs`) — 판단의 규칙은 같다.
 */
fun patchNotesTest(): Boolean {
    val checks = ArrayList<Pair<String, Boolean>>()
    fun same(name: String, actual: Any?, expected: Any?) {
        checks += (if (actual == expected) name else "$name — 기대 $expected, 실제 $actual") to (actual == expected)
    }
    val sample = """[
        {"v": "2.10.0", "d": "2027-01-05", "fix": [["고친 것", "Fixed thing"]], "add": [["새것 1", "New 1"], ["새것 2", "New 2"]]},
        {"v": "2.9.1", "d": "2026-12-30", "better": [["나아진 것", "Better"]]},
        {"v": "2.9.0", "d": "2026-12-20", "add": [["처음", "First"]]}
    ]"""
    val was = Lang.english
    try {
        Lang.english = false
        val ko = PatchNotes.parse(sample)
        same("읽기: 버전과 날짜", ko.map { it.version to it.date }, listOf("2.10.0" to "2027-01-05", "2.9.1" to "2026-12-30", "2.9.0" to "2026-12-20"))
        same("읽기: 적은 차례와 상관없이 새로 생김 · 좋아짐 · 고침 차례로", ko.map { it.groups }, listOf(
            listOf("새로 생김" to listOf("새것 1", "새것 2"), "고침" to listOf("고친 것")), listOf("좋아짐" to listOf("나아진 것")), listOf("새로 생김" to listOf("처음"))))
        Lang.english = true
        same("읽기: 영어", PatchNotes.parse(sample)[0].groups, listOf("New" to listOf("New 1", "New 2"), "Fixed" to listOf("Fixed thing")))
        Lang.english = false
        val mixed = """[
            {"v": "2.9.0", "d": "2026-12-26", "add": [["연결", "Link", "github"]], "fix": [["하나", "One"], ["둘", "Two", "github"]]},
            {"v": "2.8.9", "d": "2026-12-25", "add": [["연결", "Link", "github"]]}
        ]"""
        same("GitHub 판에만 있는 것: GitHub 판에는 모두", PatchNotes.parse(mixed).map { it.groups }, listOf(
            listOf("새로 생김" to listOf("연결"), "고침" to listOf("하나", "둘")), listOf("새로 생김" to listOf("연결"))))
        same("Play 판에는 그 줄을 빼고, 남는 줄이 없는 버전도 뺌", PatchNotes.parse(mixed, play = true).map { it.version to it.groups }, listOf(
            "2.9.0" to listOf("고침" to listOf("하나"))))
        val guide = """[{"v": "2.9.0", "d": "2026-12-26", "fix": [["하나", "One"]], "how": [
            {"t": ["보통", "Plain"], "steps": [["먼저", "First"], ["다음", "Then"]]}, {"t": ["웹에서", "On the web", "github"], "steps": [["누릅니다", "Press"]]}]}]"""
        same("쓰는 법: 제목과 차례가 있는 줄 (따로 — 새로 생김·고침과 섞이지 않음)", PatchNotes.parse(guide).map { it.how to it.groups }, listOf(
            listOf("보통" to listOf("먼저", "다음"), "웹에서" to listOf("누릅니다")) to listOf("고침" to listOf("하나"))))
        same("쓰는 법: Play 판에는 제목에 github 이 적힌 것을 뺌", PatchNotes.parse(guide, play = true).map { it.how }, listOf(listOf("보통" to listOf("먼저", "다음"))))
        same("쓰는 법이 없으면 빈 목록", ko.map { it.how }, List(3) { emptyList<Any>() })

        fun show(seen: String?, updated: Boolean) = PatchNotes.unseen(ko, seen, updated).map { it.version }
        same("업데이트했는데 본 적이 없으면 맨 위 하나만", show(null, true), listOf("2.10.0"))
        same("새로 설치했으면 없음", show(null, false), emptyList<String>())
        same("마지막으로 본 것 뒤의 것 모두 (글자가 아니라 수로 견줌)", show("2.9.0", true), listOf("2.10.0", "2.9.1"))
        same("새 폰으로 옮겨 설치했어도 본 적이 있으면 그 뒤의 것", show("2.9.1", false), listOf("2.10.0"))
        same("맨 위까지 봤으면 없음", show("2.10.0", true), emptyList<String>())
        same("글에 없는 버전을 봤어도 그 뒤의 것", show("2.9.5", true), listOf("2.10.0"))
        same("예전 버전으로 되돌려 설치했으면 없음", show("2.11.0", true), emptyList<String>())
        same("적어 둔 값이 이상하면 본 적 없는 것으로", show("??", true), listOf("2.10.0"))
        same("글이 하나도 없으면 없음", PatchNotes.unseen(emptyList(), null, true), emptyList<Any>())

        // ---- 실제 글
        val raw = File("app/src/main/assets/patchnotes.json").readText()
        val notes = PatchNotes.parse(raw)
        val version = Regex("""(?m)^jamsuham\.version=(\S+)""").find(File("gradle.properties").readText())?.groupValues?.get(1)
        same("맨 위 글이 지금 버전의 것 (버전을 올리면 글도 적어야 한다)", notes.first().version, version)
        // 맨 위만 날짜가 비어 있어도 된다 = 아직 내보내지 않은 버전. 그대로 내보내려 하면 build.yml 이 막는다
        same("버전은 주.부.수, 날짜는 있는 날", notes.drop(1).plus(notes.take(1).filter { it.date.isNotEmpty() })
            .filter { !Regex("""\d+\.\d+\.\d+""").matches(it.version) || runCatching { java.time.LocalDate.parse(it.date) }.isFailure }.map { it.version }, emptyList<String>())
        same("최신이 위", notes.zipWithNext().filter { (a, b) -> PatchNotes.unseen(listOf(a), b.version, true).isEmpty() || a.date.isNotEmpty() && a.date < b.date }.map { it.second.version }, emptyList<String>())
        same("버전마다 글이 한 줄은 있음", notes.filter { it.groups.isEmpty() }.map { it.version }, emptyList<String>())
        val json = JsonParser.parseString(raw).asJsonArray.map { it.asJsonObject }
        same("아는 칸만 (오타로 사라지는 글이 없게)", json.flatMap { it.keySet() }.toSet() - setOf("v", "d", "add", "better", "fix", "how"), emptySet<String>())
        val how = json.flatMap { n -> n.getAsJsonArray("how")?.map { it.asJsonObject } ?: emptyList() }
        same("쓰는 법마다 제목과 한 줄 이상", how.filter { it.keySet() != setOf("t", "steps") || it.getAsJsonArray("steps").isEmpty }.map { it.toString() }, emptyList<String>())
        val lines = json.flatMap { n -> listOf("add", "better", "fix").flatMap { g -> n.getAsJsonArray(g)?.map { it.asJsonArray } ?: emptyList() } } +
            // 줄에는 제목의 셋째 칸(github)을 붙여서 본다: 그 묶음이 통째로 빠지므로
            how.flatMap { h -> h.getAsJsonArray("t").let { t -> listOf(t) + h.getAsJsonArray("steps").map { s -> s.asJsonArray.deepCopy().also { if (t.size() == 3) it.add(t[2]) } } } }
        val hangul = Regex("[가-힣]")
        same("줄마다 한국어와 영어", lines.filter { (it.size() != 2 && !(it.size() == 3 && it[2].asString == "github")) || !hangul.containsMatchIn(it[0].asString) || it[1].asString.isBlank() || hangul.containsMatchIn(it[1].asString) }.map { it.toString() }, emptyList<String>())
        // 웹과 연결은 GitHub 판에만 있다 → Play 판에 나오는 글에는 넣지 않는다. 결제 이야기는 어느 판에도 (Play 결제 정책 — 사용자 결정)
        fun about(words: String, only: List<com.google.gson.JsonArray>) = only.map { it.toString() }.filter { Regex(words, RegexOption.IGNORE_CASE).containsMatchIn(it) }
        same("Play 판의 글에 클라우드·웹 이야기가 없음", about("클라우드|웹|cloud|the web|website", lines.filter { it.size() == 2 }), emptyList<String>())
        same("어느 판의 글에도 결제 이야기가 없음", about("결제|이용권|요금|payment|price|purchase", lines), emptyList<String>())
    } finally {
        Lang.english = was
    }
    for ((name, pass) in checks) println((if (pass) "  통과  " else "  실패  ") + name)
    val ok = checks.count { it.second }
    println("RESULT patchnotes $ok/${checks.size}")
    return ok == checks.size
}
