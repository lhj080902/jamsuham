import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.Menu
import kr.jamsuham.core.SessionConfig
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.text.ChatClick
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

private class DLines : SessionListener {
    val got = CopyOnWriteArrayList<LogLine>()
    @Volatile var status: SessionStatus? = null
    @Volatile var menu: Menu? = null
    val menus = CopyOnWriteArrayList<Menu?>()
    override fun onLine(line: LogLine) { got += line; println("    | ${line.text.plain}") }
    override fun onStatus(status: SessionStatus) { this.status = status }
    override fun onMenu(menu: Menu?) {
        this.menu = menu
        menus += menu
        println("    [메뉴] " + (menu?.let { m -> "${m.title.plain} (${m.windowId}) " + m.items.joinToString { "${it.slot}:${it.name.plain}" } } ?: "닫힘"))
    }
    fun has(text: String) = got.any { it.text.plain.contains(text) }
}

/**
 * 1.21.6+ 다이얼로그 (`harness dialog <포트>`) — 실제 바닐라 서버(26.4.1 등)에 시험 데이터팩(`test:notice`·`test:menu`·`test:pause`,
 * 빠른 동작 태그에 menu, 일시 정지 화면 태그에 pause)을 넣고 Tester 를 op 로 띄운다. 띄우는 법은 CLAUDE.md "실제 바닐라 서버 시험".
 */
fun dialogTest(port: String): Boolean {
    val c = Checks("dialog")
    val l = DLines()
    val s = AfkSession(File("$TMP/data"), SessionConfig("127.0.0.1:$port", walkOnJoin = false), { JoinCredentials.offline("Tester") }, l,
        log = CoreLog { level, msg, t -> if (level >= CoreLog.WARN || System.getenv("VIA_DEBUG") != null) println("    [log] $msg ${t ?: ""}") }, dns = null)
    s.start()
    c.check("서버에 들어감", waitFor(60_000) { l.status?.state == SessionState.ONLINE })
    c.check("청크·위치를 받음", waitFor(20_000) { s.liveConnection?.canWalk == true })
    Thread.sleep(500)

    // (가) 서버가 띄우는 다이얼로그: 명령어로 띄운다 (도스온라인 메뉴가 이렇게 뜬다)
    s.sendChat("/dialog show Tester test:notice")
    c.check("서버가 띄운 다이얼로그가 메뉴 창으로 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("공지 창") == true })
    val notice = l.menu
    val ok = notice?.items?.firstOrNull { it.name.plain.contains("확인") }
    c.check("다이얼로그의 본문과 버튼 (${notice?.items?.joinToString { it.name.plain }})",
        notice?.items?.any { it.name.plain.contains("알림 본문") } == true && ok != null)
    if (ok != null) s.clickMenu(ok.slot)
    c.check("버튼을 누르면 서버가 명령을 받음", waitFor(5_000) { l.has("notice-ok") })
    c.check("버튼을 누르면 창이 닫힘", waitFor(3_000) { l.menu == null })

    // 여러 버튼 다이얼로그
    s.sendChat("/dialog show Tester test:menu")
    c.check("여러 버튼 다이얼로그가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("도스 메뉴") == true })
    l.menu?.items?.firstOrNull { it.name.plain.contains("둘째 버튼") }?.let { s.clickMenu(it.slot) }
    c.check("둘째 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("menu-b") })
    s.closeMenu()
    waitFor(3_000) { l.menu == null }

    // 명령에 바로 적은 다이얼로그
    s.sendChat("/dialog show Tester {type:\"minecraft:notice\",title:\"인라인 창\"}")
    c.check("명령에 적은 다이얼로그가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("인라인 창") == true })
    s.closeMenu()
    waitFor(3_000) { l.menu == null }

    // 도스온라인처럼 꾸민 다이얼로그들: 아이템 본문·여러 조각 글, 입력칸(글·체크·고르기·수)과 그 값을 넣는 명령, 그림(object) 글자, 버튼 40개(쪽 넘기기), 여러 동작
    fun show(name: String, title: String): Menu? {
        s.sendChat("/dialog show Tester test:$name")
        val ok = waitFor(5_000) { l.menu?.title?.plain?.contains(title) == true }
        c.check("$name 다이얼로그가 열림 (${l.menu?.items?.joinToString { it.name.plain }})", ok)
        return if (ok) l.menu else null
    }
    fun press(label: String) = l.menu?.items?.firstOrNull { it.name.plain == label }?.let { s.clickMenu(it.slot) } ?: false
    fun shut() { s.closeMenu(); waitFor(3_000) { l.menu == null } }
    show("item", "아이템 창")?.let { m ->
        c.check("아이템 본문의 설명이 보임", m.items.any { i -> i.lore.any { it.plain.contains("아이템 설명") } || i.name.plain.contains("아이템 설명") })
        press("닫기")
        c.check("아이템 창의 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("item-ok") })
    }
    shut()
    show("input", "입력 창")?.let {
        press("보내기")
        c.check("입력칸 값이 든 명령이 감 (dynamic/run_command)", waitFor(5_000) { l.has("input abc false b") })
    }
    shut()
    show("object", "그림 제목")
    shut()
    show("many", "버튼 40개")?.let { m ->
        val nav = m.items.firstOrNull { it.slot == 26 }
        c.check("버튼이 많으면 쪽 넘기기 칸", nav != null)
        if (nav != null) s.clickMenu(nav.slot)
        c.check("다음 쪽의 버튼", waitFor(5_000) { l.menu?.items?.any { it.name.plain == "버튼 18" } == true })
        press("버튼 20")
        c.check("다음 쪽 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("many-20") })
    }
    shut()
    show("link", "링크 창")?.let {
        press("다른 창")
        c.check("버튼의 show_dialog → 다른 다이얼로그가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("공지 창") == true })
    }
    shut()
    shut()

    // 이 서버 버전에만 있는 아이템(1.21.9+ 구리 상자)·꾸민 글(그림자 색·새 아이템 설명)·태그 목록
    show("newitem", "새 아이템 창")?.let {
        press("확인")
        c.check("새 아이템 창의 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("newitem-ok") })
    }
    shut()
    show("fancy", "꾸민 창")?.let {
        press("아이템 단추")
        c.check("꾸민 창의 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("fancy-ok") })
    }
    shut()
    show("taglist", "태그 목록")
    shut()
    // 바닐라가 가진 다이얼로그(이름으로만 보냄 — 알려진 팩이면 내용 없이 옴)
    // (제목은 ViaBackwards 가 1.21.6+ 번역 키를 영어 글로 바꿔 둠)
    for ((id, title) in listOf("minecraft:quick_actions" to "Quick Actions", "minecraft:custom_options" to "Custom Options")) {
        s.sendChat("/dialog show Tester $id")
        val ok = waitFor(5_000) { l.menu?.title?.plain?.contains(title) == true }
        c.check("바닐라 $id 가 열림 (${l.menu?.title?.plain}: ${l.menu?.items?.joinToString { it.name.plain }})", ok)
        shut()
    }

    // (나) 채팅의 다이얼로그 링크
    s.sendChat("/tellraw Tester {\"text\":\"[링크 열기]\",\"click_event\":{\"action\":\"show_dialog\",\"dialog\":\"test:notice\"}}")
    c.check("다이얼로그 링크 줄이 옴", waitFor(5_000) { l.has("[링크 열기]") })
    val click = l.got.lastOrNull { it.text.plain.contains("[링크 열기]") }?.text?.spans?.firstNotNullOfOrNull { it.click }
    c.check("링크는 누르면 바로 보내는 명령 (${click?.action} ${click?.value})",
        click?.action == ChatClick.Action.RUN_COMMAND && kr.jamsuham.core.text.ClickRules.commandToRun(click.value) != null)
    if (click != null) s.sendChat(click.value)
    c.check("링크를 누르면 다이얼로그가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("공지 창") == true })
    s.closeMenu()
    waitFor(3_000) { l.menu == null }

    // (다) 서버 메뉴 = 게임의 빠른 동작 키·일시 정지 화면 버튼 (앱에는 그 키가 없어 버튼으로)
    c.check("상태에 서버 메뉴가 있음", l.status?.serverMenu == true)
    c.check("서버 메뉴 열기를 보냄", s.openServerMenu())
    c.check("서버 메뉴가 목록 창으로 열림 (빠른 동작 + 일시 정지 화면)", waitFor(5_000) { l.menu?.title?.plain?.contains("서버 메뉴") == true })
    val list = l.menu
    c.check("목록에 두 다이얼로그 (${list?.items?.joinToString { it.name.plain }})",
        list?.items?.any { it.name.plain.contains("빠른 메뉴") } == true && list.items.any { it.name.plain.contains("ESC 추가") })
    list?.items?.firstOrNull { it.name.plain.contains("빠른 메뉴") }?.let { s.clickMenu(it.slot) }
    c.check("목록에서 고르면 그 다이얼로그가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("도스 메뉴") == true })
    l.menu?.items?.firstOrNull { it.name.plain.contains("첫째 버튼") }?.let { s.clickMenu(it.slot) }
    c.check("그 다이얼로그의 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("menu-a") })
    s.closeMenu()
    waitFor(3_000) { l.menu == null }
    s.openServerMenu()
    waitFor(5_000) { l.menu?.title?.plain?.contains("서버 메뉴") == true }
    l.menu?.items?.firstOrNull { it.name.plain.contains("ESC 추가") }?.let { s.clickMenu(it.slot) }
    c.check("일시 정지 화면 다이얼로그(예/아니오)가 열림", waitFor(5_000) { l.menu?.title?.plain?.contains("일시 정지 추가") == true })
    l.menu?.items?.firstOrNull { it.name.plain == "예" }?.let { s.clickMenu(it.slot) }
    c.check("예 → 서버가 명령을 받음", waitFor(5_000) { l.has("pause-yes") })
    s.closeMenu()
    waitFor(3_000) { l.menu == null }

    // 서버가 태그를 비우고 다시 읽으면(/reload) 버튼이 사라진다
    val packDir = System.getenv("DIALOG_PACK")
    if (packDir != null) {
        val tags = File(packDir, "data/minecraft/tags/dialog")
        val saved = tags.listFiles()!!.associateWith { it.readText() }
        try {
            saved.keys.forEach { it.writeText("{\"values\":[]}") }
            s.sendChat("/reload")
            c.check("태그를 비우고 /reload → 서버 메뉴 없음", waitFor(10_000) { l.status?.serverMenu == false })
            c.check("서버 메뉴가 없으면 열기를 보내지 않음", !s.openServerMenu())
        } finally {
            saved.forEach { (f, t) -> f.writeText(t) }
            s.sendChat("/reload")
        }
        c.check("다시 채우고 /reload → 서버 메뉴 있음", waitFor(10_000) { l.status?.serverMenu == true })
    }

    c.check("끝까지 접속 유지", l.status?.state == SessionState.ONLINE)
    s.stop()
    Thread.sleep(500)
    return c.done()
}

/**
 * 서버 없이: 다이얼로그를 메뉴 창으로 바꾸다 난 오류를 알아보고 채팅 안내 글을 만드는지 — ViaBackwards 의 진짜 다이얼로그 해석기에 틀린 다이얼로그를 넣어 본다
 */
fun dialogNoteTest(): Boolean {
    val c = Checks("dialognote")
    fun fail(tag: com.viaversion.nbt.tag.CompoundTag): Throwable? = try {
        com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog(null, null, tag); null
    } catch (t: Throwable) { t }
    val unknownBody = com.viaversion.nbt.tag.CompoundTag().apply {
        putString("type", "minecraft:notice")
        put("body", com.viaversion.nbt.tag.CompoundTag().apply { putString("type", "doseonline:fancy") })
    }
    val e1 = fail(unknownBody)
    c.check("모르는 본문 종류는 해석기가 오류 (${e1?.toString().orEmpty().take(120)})", e1 != null)
    c.check("다이얼로그 오류로 알아봄", e1 != null && kr.jamsuham.core.via.ServerDialogs.isFailure(e1))
    val note = e1?.let { kr.jamsuham.core.via.ServerDialogs.failureNote(it) }.orEmpty()
    c.check("안내 글에 이유 (${note.take(160)})", note.startsWith("서버가 보낸 창(다이얼로그)을 열지 못했습니다: IllegalArgumentException: Unknown dialog body type"))
    val wrapped = RuntimeException("바깥", e1)
    c.check("감싼 오류도 알아봄 (원인 사슬)", kr.jamsuham.core.via.ServerDialogs.isFailure(wrapped))
    c.check("안내 글은 맨 안쪽 원인", kr.jamsuham.core.via.ServerDialogs.failureNote(wrapped) == note)
    val emptyActions = com.viaversion.nbt.tag.CompoundTag().apply {
        putString("type", "minecraft:multi_action")
        put("actions", com.viaversion.nbt.tag.ListTag(com.viaversion.nbt.tag.CompoundTag::class.java))
    }
    val e2 = fail(emptyActions)
    c.check("버튼 없는 multi_action 도 알아봄", e2 != null && kr.jamsuham.core.via.ServerDialogs.isFailure(e2))
    val huge = com.viaversion.nbt.tag.CompoundTag().apply {
        putString("type", "minecraft:notice")
        put("body", com.viaversion.nbt.tag.CompoundTag().apply { putString("type", "x".repeat(5_000)) })
    }
    val n3 = fail(huge)?.let { kr.jamsuham.core.via.ServerDialogs.failureNote(it) }.orEmpty()
    c.check("긴 이유는 자름 (${n3.length}자)", n3.length in 1..400)
    c.check("다른 오류는 다이얼로그로 보지 않음", !kr.jamsuham.core.via.ServerDialogs.isFailure(IllegalStateException("그냥")))
    return c.done()
}
