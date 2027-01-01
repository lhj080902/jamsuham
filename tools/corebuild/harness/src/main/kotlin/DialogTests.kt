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
    val actions = CopyOnWriteArrayList<String>()
    override fun onDialogAction(action: String, value: String) { actions += "$action $value"; println("    [창 동작] $action $value") }
}

/**
 * 1.21.6+ 다이얼로그 (`harness dialog <포트>`) — 실제 바닐라 서버(26.4.1 등)에 시험 데이터팩(`test:notice`·`test:menu`·`test:pause`,
 * 빠른 동작 태그에 menu, 일시 정지 화면 태그에 pause)을 넣고 Tester 를 op 로 띄운다. 띄우는 법은 docs/notes/build-and-tests.md "실제 바닐라 서버 시험".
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
        // 큰 상자(54칸) — 버튼 40개는 한 쪽에
        c.check("버튼 40개는 한 쪽에 (54칸 창 ${m.containerSlots}, 쪽 넘기기 없음)", m.containerSlots == 54 && m.items.any { it.name.plain == "버튼 39" } && m.items.none { it.slot == 53 })
        c.check("메뉴가 서버 창(다이얼로그)으로 표시됨", m.dialog)
        press("버튼 39")
        c.check("마지막 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("many-39") })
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
    // 누른 뒤 서버의 답을 기다리는 창(after_action wait_for_response): 바로 닫기 하나만 남은 화면으로, 그것을 누르면 닫힘
    show("wait", "기다리는 창")?.let {
        press("보내기")
        c.check("기다리는 창의 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("wait-ok") })
        val w = waitFor(3_000) { l.menu?.items?.size == 1 }
        val first = l.menu?.items?.singleOrNull()
        c.check("답을 기다리는 동안은 닫기 하나 (${first?.slot}:${first?.name?.plain})", w && first?.slot == 13 && l.menu?.title?.plain == "기다리는 창" &&
            (first.name.plain == "서버의 답을 기다리는 중…" || first.name.plain.startsWith("뒤로")))
        // 처음 1초는 누를 수 없고(게임과 같음) 그 뒤 "뒤로 (4)" … "뒤로"
        c.check("1초 뒤 닫기 단추 글 (${l.menu?.items?.singleOrNull()?.name?.plain})", waitFor(3_000) { l.menu?.items?.singleOrNull()?.name?.plain?.startsWith("뒤로 (") == true })
        c.check("5초 뒤 '뒤로'", waitFor(6_000) { l.menu?.items?.singleOrNull()?.name?.plain == "뒤로" })
        s.clickMenu(13)
        c.check("그 닫기를 누르면 창이 닫힘", waitFor(3_000) { l.menu == null })
    }
    shut()
    // 도스온라인처럼 창을 그림 글자로 그리고 누르는 곳은 본문 글뿐인 다이얼로그 → 버튼으로. 같은 창을 다시 보내면 그 창의 내용만 바꾼다
    show("glyph", "그림 메뉴")?.let { m ->
        c.check("본문의 누르는 글자가 버튼으로 (${m.items.size}칸)", m.items.any { it.name.plain == "항목 3" } && m.items.any { it.slot == 45 && it.name.plain == "닫기" })
        c.check("쪽 넘기기 칸은 한국어로 몇째 쪽인지 (${m.items.firstOrNull { it.slot == 53 }?.name?.plain})", m.items.firstOrNull { it.slot == 53 }?.name?.plain == "다음 쪽 ▶ (1/2)")
        press("항목 3")
        c.check("그 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("glyph-3") })
        val win = l.menu?.windowId
        s.clickMenu(53)
        c.check("다음 쪽", waitFor(5_000) { l.menu?.items?.any { it.slot == 0 && it.name.plain == "항목 43" } == true })
        s.clickMenu(0)
        c.check("둘째 쪽의 첫 칸 → 그 버튼", waitFor(5_000) { l.has("glyph-43") })
        Thread.sleep(500)
        c.check("창은 그대로 (닫기 버튼이 같이 눌리지 않음)", l.menu?.windowId == win)
        val opened = l.got.count { it.text.plain.contains("서버 메뉴 열림") }
        s.sendChat("/dialog show Tester test:glyph")
        Thread.sleep(1_500)
        c.check("같은 창을 다시 보내면 새 창을 열지 않음 (창 ${l.menu?.windowId} / $win)",
            l.menu?.windowId == win && l.got.count { it.text.plain.contains("서버 메뉴 열림") } == opened)
        c.check("보던 쪽 그대로", l.menu?.items?.any { it.slot == 0 && it.name.plain == "항목 43" } == true)
        s.clickMenu(53)
        c.check("마지막 쪽 다음은 첫 쪽", waitFor(5_000) { l.menu?.items?.any { it.name.plain == "항목 0" } == true })
        s.clickMenu(53)
        waitFor(5_000) { l.menu?.items?.any { it.name.plain == "카페" } == true }
        press("카페")
        c.check("주소 버튼 → 화면이 묻고 열게 넘김 (모루 창 아님)", waitFor(5_000) { "open_url https://example.com/cafe" in l.actions } && l.menu?.title?.plain == "그림 메뉴")
        press("주소 복사")
        c.check("복사 버튼 → 화면이 묻고 복사하게 넘김", waitFor(5_000) { "copy_to_clipboard 복사할 글" in l.actions } && l.menu?.title?.plain == "그림 메뉴")
        val goods = l.menu?.items?.firstOrNull { it.name.plain == "럭키박스" }
        c.check("상품 칸 = 아이템 이름 + 설명 줄 (${goods?.lore?.map { it.plain }})", goods != null && goods.lore.map { it.plain } == listOf("개봉하기", "다양한 아이템이 든 상자"))
        press("럭키박스")
        c.check("상품 버튼 → 서버가 명령을 받음", waitFor(5_000) { l.has("shop-0") })
        c.check("설명이 있는 버튼도 설명 줄 (${l.menu?.items?.firstOrNull { it.name.plain == "신호" }?.lore?.map { it.plain }})",
            l.menu?.items?.firstOrNull { it.name.plain == "신호" }?.lore?.map { it.plain } == listOf("서버로 신호만 보냅니다."))
    }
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

/** JSON → NBT (시험용: 객체 = CompoundTag, 배열 = 같은 종류의 ListTag(빈 배열은 CompoundTag 목록), 정수 = IntTag, 참거짓 = ByteTag) */
internal fun nbtOf(e: com.google.gson.JsonElement): com.viaversion.nbt.tag.Tag = when {
    e.isJsonObject -> com.viaversion.nbt.tag.CompoundTag().apply { for ((k, v) in e.asJsonObject.entrySet()) put(k, nbtOf(v)) }
    e.isJsonArray -> {
        // 종류가 섞인 목록은 1.21.5+ 서버처럼 묶음이 아닌 것을 {"": 값} 으로 싼다
        val items = e.asJsonArray.map { nbtOf(it) }.let { all ->
            if (all.map { it.javaClass }.toSet().size <= 1) all else all.map { if (it is com.viaversion.nbt.tag.CompoundTag) it else com.viaversion.nbt.tag.CompoundTag().apply { put("", it) } }
        }
        @Suppress("UNCHECKED_CAST")
        val list = com.viaversion.nbt.tag.ListTag((items.firstOrNull()?.javaClass ?: com.viaversion.nbt.tag.CompoundTag::class.java) as Class<com.viaversion.nbt.tag.Tag>)
        items.forEach { list.add(it) }
        list
    }
    e.asJsonPrimitive.isBoolean -> com.viaversion.nbt.tag.ByteTag(if (e.asBoolean) 1 else 0)
    e.asJsonPrimitive.isNumber -> e.asNumber.toDouble().let { d -> if (d == Math.floor(d) && Math.abs(d) < Int.MAX_VALUE) com.viaversion.nbt.tag.IntTag(d.toInt()) else com.viaversion.nbt.tag.DoubleTag(d) }
    else -> com.viaversion.nbt.tag.StringTag(e.asString)
}

internal fun dialogOf(json: String): com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog {
    val tag = nbtOf(com.google.gson.JsonParser.parseString(json)) as com.viaversion.nbt.tag.CompoundTag
    kr.jamsuham.core.via.DialogClicks.fixLabels(tag)
    return com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Dialog(null, null, tag)
}

/** 위젯을 시험에서 보기 좋게: 글 = "글:…", 버튼 = "버튼:이름[설명]{누르기}" */
private fun describeWidget(w: Any): String = when (w) {
    is com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget -> "글:" + w.label().toString()
    is com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button ->
        "버튼:" + ((w.label() as? com.viaversion.nbt.tag.StringTag)?.value ?: ("~" + kr.jamsuham.core.via.DialogClicks.plain(w.label()))) + (w.tooltip()?.let { "[" + (it as? com.viaversion.nbt.tag.StringTag)?.value + "]" } ?: "") + "{" + w.clickEvent() + "}"
    else -> w.javaClass.simpleName
}

/**
 * 서버 없이: 다이얼로그 본문의 누르는 글자를 버튼으로 (`harness dialogclicks [다이얼로그 json]`) — 도스온라인처럼 창을 그림 글자로 그리고
 * 누르는 곳은 본문의 custom 글자뿐인 다이얼로그. json 파일을 주면 그것을 바꾼 결과만 보여 준다(실제 서버에서 받은 것을 볼 때)
 */
fun dialogClicksTest(file: String?): Boolean {
    val c = Checks("dialogclicks")
    val fix = { t: com.viaversion.nbt.tag.Tag? -> com.viaversion.viabackwards.utils.ChatUtil.split(com.viaversion.viabackwards.utils.ChatUtil.fixStyle(t), "\n") }
    if (file != null) {
        val d = dialogOf(File(file).readText())
        val t0 = System.nanoTime()
        kr.jamsuham.core.via.DialogClicks.prepare(d)
        println("  바꾸는 데 ${(System.nanoTime() - t0) / 1_000_000}ms, 위젯 ${d.widgets().size}개, 닫기 = ${d.actionButton()?.label()}")
        d.widgets().forEach { println("  " + describeWidget(it).take(300)) }
        var ok = true
        for (w in d.widgets()) if (w is com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget) ok = ok && runCatching { fix(w.label()) }.isSuccess
        c.check("바꾼 본문을 해석기가 읽음", ok)
        return c.done()
    }
    val glyphMenu = """{"type":"minecraft:dialog_list","title":"","dialogs":[],
      "exit_action":{"label":"","width":1,"action":{"type":"minecraft:dynamic/custom","id":"test:menu","additions":{"a":"1|esc"}}},
      "body":{"type":"minecraft:plain_message","width":640,"contents":{"text":"","extra":[
        {"text":"\ue001\ue002","font":"test:ui","shadow_color":0},
        {"text":"환영합니다! ","click_event":{"action":"custom","id":"test:menu","payload":{"a":"1|info"}},
         "hover_event":{"action":"show_text","value":{"text":"내정보","bold":1,"extra":[{"text":"\n 내 정보를 확인합니다.","bold":0}]}}},
        {"text":"Tester","click_event":{"action":"custom","id":"test:menu","payload":{"a":"1|info"}}},
        {"text":"\ue010","font":"test:ui","click_event":{"action":"custom","id":"test:menu","payload":{"a":"1|warp"}},
         "hover_event":{"action":"show_text","value":"워프\n 서버 워프창을 오픈합니다."}},
        {"text":"X","click_event":{"action":"custom","id":"test:menu","payload":{"a":"1|close"}},"hover_event":{"action":"show_text","value":"닫기"}},
        {"text":"\n주간 인기도\ue014 +10 "},
        {"text":"배아진","color":"#D08A00","click_event":{"action":"run_command","command":"/say hi"}},
        {"text":"유램","click_event":{"action":"custom","id":"test:menu","payload":{"a":"1|run:유램"}},"hover_event":{"action":"show_text","value":"클릭 시, 유램 님의 정보를 봅니다."}},
        {"text":"\ue011","click_event":{"action":"show_dialog","dialog":"test:notice"}},
        {"text":" 링크","click_event":{"action":"open_url","url":"https://example.com"}},
        {"text":" 쪽","click_event":{"action":"change_page","page":2}},
        {"text":" 추천","click_event":{"action":"suggest_command","command":"/x"}}
      ]}}}"""
    val raw = nbtOf(com.google.gson.JsonParser.parseString(glyphMenu)) as com.viaversion.nbt.tag.CompoundTag
    val before = runCatching { fix((raw["body"] as com.viaversion.nbt.tag.CompoundTag)["contents"]) }.exceptionOrNull()
    c.check("고치기 전: 해석기가 custom 누르기를 몰라 오류 (${before?.javaClass?.simpleName})", before != null)
    val d = dialogOf(glyphMenu)
    kr.jamsuham.core.via.DialogClicks.prepare(d)
    val ws = d.widgets().map { describeWidget(it) }
    ws.forEach { println("    $it") }
    c.check("본문 글 + 버튼 7개 (custom 4·명령·창 열기·주소, 쪽 넘기기·채팅 칸 넣기는 뺌)", ws.size == 8 && ws.drop(1).all { it.startsWith("버튼:") })
    val body = (d.widgets()[0] as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget).label()
    c.check("그림 글자 본문은 읽을 수 있는 글만 (${body})", (body as? com.viaversion.nbt.tag.StringTag)?.value == "환영합니다! Tester X\n주간 인기도 +10 배아진유램 링크 쪽 추천")
    c.check("바꾼 본문은 해석기가 읽음", runCatching { fix(body) }.isSuccess)
    val wrapped = dialogOf("""{"type":"minecraft:notice","title":"t","body":{"type":"minecraft:plain_message","contents":{"text":"","extra":[{"text":"\ue001첫 줄","font":"test:ui"},{"":"\n"},{"text":"둘째 줄"},{"":""}]}}}""")
    kr.jamsuham.core.via.DialogClicks.prepare(wrapped)
    c.check("섞인 목록의 글({\"\": \"\\n\"})도 읽음 — 줄이 붙지 않음 (${describeWidget(wrapped.widgets()[0])})", describeWidget(wrapped.widgets()[0]).contains("첫 줄\n둘째 줄"))
    c.check("보이는 글이 이름, 설명은 마우스를 올렸을 때의 글", ws[1] == "버튼:환영합니다! Tester[내정보 / 내 정보를 확인합니다.]{${d.widgets().let { (it[1] as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button).clickEvent() }}}")
    val info = (d.widgets()[1] as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button).clickEvent()
    c.check("누르면 서버로 같은 신호 (custom id·payload)", info?.getString("action") == "custom" && info.getString("id") == "test:menu" &&
        (info["payload"] as? com.viaversion.nbt.tag.CompoundTag)?.getString("a") == "1|info")
    c.check("그림뿐인 버튼은 설명 첫 줄이 이름", ws[2].startsWith("버튼:워프[서버 워프창을 오픈합니다.]"))
    c.check("한 글자(X)는 설명이 이름", ws[3].startsWith("버튼:닫기{"))
    c.check("명령 버튼", ws[4].startsWith("버튼:배아진{") && ws[4].contains("run_command") && ws[4].contains("/say hi"))
    c.check("두 글자 이름은 그대로, 설명 앞의 '클릭 시,' 는 뺌", ws[5].startsWith("버튼:유램[유램 님의 정보를 봅니다.]{"))
    c.check("이름도 설명도 없는 창 열기", ws[6].startsWith("버튼:창 열기{") && ws[6].contains("show_dialog"))
    c.check("주소 버튼", ws[7].startsWith("버튼:링크{") && ws[7].contains("open_url"))
    c.check("이름이 빈 닫기(exit_action)는 '닫기'", (d.actionButton()?.label() as? com.viaversion.nbt.tag.StringTag)?.value == "닫기")
    kr.jamsuham.core.via.DialogClicks.prepare(d)
    c.check("두 번 고쳐도 같음", d.widgets().map { describeWidget(it) } == ws)

    // 그림 글자가 없는 본문: 모양(색)은 그대로 두고 누르기만 뺀다
    val plain = dialogOf("""{"type":"minecraft:notice","title":"공지","body":[
        {"type":"minecraft:plain_message","contents":{"text":"사이트: ","extra":[{"text":"여기","color":"aqua","click_event":{"action":"open_url","url":"https://e.com"}}]}},
        {"type":"minecraft:plain_message","contents":"그냥 글"}]}""")
    val plainBody = plain.widgets()[1]
    kr.jamsuham.core.via.DialogClicks.prepare(plain)
    val pw = plain.widgets().map { describeWidget(it) }
    pw.forEach { println("    $it") }
    c.check("글 + 버튼 + 글 (누르는 글자가 없는 글은 그대로)", pw.size == 3 && pw[1].startsWith("버튼:여기{") && plain.widgets()[2] === plainBody)
    c.check("색은 남고 누르기만 빠짐", pw[0].contains("aqua") && !pw[0].contains("click"))
    c.check("고친 글은 해석기가 읽음", runCatching { fix((plain.widgets()[0] as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget).label()) }.isSuccess)

    // 악의적인 다이얼로그: 누르는 글자 300개, 깊이 100, 조각 5만 개
    val many = StringBuilder("""{"type":"minecraft:dialog_list","title":"","dialogs":[],"body":{"type":"minecraft:plain_message","contents":{"text":"","extra":[""")
    for (i in 0 until 300) many.append(if (i > 0) "," else "").append("""{"text":"b$i","click_event":{"action":"custom","id":"t:x","payload":{"n":$i}}}""")
    many.append("]}}}")
    val dm = dialogOf(many.toString())
    kr.jamsuham.core.via.DialogClicks.prepare(dm)
    c.check("버튼은 200개까지 (${dm.widgets().size - 1})", dm.widgets().size == 201)
    var deep = """{"text":"끝","click_event":{"action":"custom","id":"t:x"}}"""
    repeat(100) { deep = """{"text":"\ue000","extra":[$deep]}""" }
    val dd = dialogOf("""{"type":"minecraft:notice","title":"t","body":{"type":"minecraft:plain_message","contents":$deep}}""")
    c.check("아주 깊은 글도 멈추지 않음", runCatching { kr.jamsuham.core.via.DialogClicks.prepare(dd) }.isSuccess)
    // 잠수 상점: 상품 칸은 그림뿐이고 마우스를 올리면 아이템(show_item) → 이름은 아이템 이름(색·그림 글자 그대로), 설명 줄은 아이템 설명
    val shop = dialogOf("""{"type":"minecraft:dialog_list","title":"","dialogs":[],"body":{"type":"minecraft:plain_message","contents":{"text":"","extra":[
        {"text":"\uE001","font":"test:ui","click_event":{"action":"custom","id":"test:shop","payload":{"a":"s0"}},"hover_event":{"action":"show_item","id":"minecraft:prismarine_shard","components":{"minecraft:custom_name":{"text":"럭키박스","color":"gold"},"minecraft:lore":[{"text":"\uE0A6"},{"text":"\uE4F4\uE215 개봉하기"},{"text":""},{"text":"다양한 아이템이 든 상자"}]}}},
        {"text":"\uE002","font":"test:ui","click_event":{"action":"custom","id":"test:shop","payload":{"a":"s1"}},"hover_event":{"action":"show_item","id":"minecraft:prismarine_shard","components":{"minecraft:custom_name":{"text":"\uE07C"},"minecraft:lore":[{"text":"칭호 교환서"}]}}},
        {"text":"\uE003","click_event":{"action":"custom","id":"test:shop","payload":{"a":"s2"}},"hover_event":{"action":"show_item","contents":{"id":"minecraft:paper","components":{"minecraft:item_name":"옛 모양"}}}},
        {"text":" 960P"}]}}}""")
    kr.jamsuham.core.via.DialogClicks.prepare(shop)
    val sw = shop.widgets()
    c.check("상품 버튼 3개 (${sw.map { describeWidget(it) }})", sw.size == 4 && sw.drop(1).all { it is kr.jamsuham.core.via.DialogClicks.LoreButton })
    val lucky = sw.getOrNull(1) as? kr.jamsuham.core.via.DialogClicks.LoreButton
    c.check("상품 이름 = 아이템 이름 (색 그대로)", (lucky?.label() as? com.viaversion.nbt.tag.CompoundTag)?.let { it.getString("text") == "럭키박스" && it.getString("color") == "gold" } == true)
    c.check("설명 줄 = 아이템 설명 (그림 줄·빈 줄 뺌) ${lucky?.lore}", lucky?.lore == listOf("개봉하기", "다양한 아이템이 든 상자"))
    val title = sw.getOrNull(2) as? kr.jamsuham.core.via.DialogClicks.LoreButton
    c.check("그림뿐인 이름은 그림 + 설명 끝줄 (${title?.label()})", title?.label()?.toString()?.contains("\uE07C") == true && kr.jamsuham.core.via.DialogClicks.plain(title.label()) == "칭호 교환서")
    c.check("옛 모양(contents)의 item_name", kr.jamsuham.core.via.DialogClicks.plain((sw.getOrNull(3) as? com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button)?.label()) == "옛 모양")
    c.check("상품 이름은 해석기가 읽음", sw.drop(1).all { w -> runCatching { fix((w as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.Button).label()) }.isSuccess })

    val big = StringBuilder("""{"type":"minecraft:notice","title":"t","body":{"type":"minecraft:plain_message","contents":{"text":"","extra":[""")
    for (i in 0 until 50_000) big.append(if (i > 0) "," else "").append("""{"text":"\ue000가"}""")
    big.append("]}}}")
    val db = dialogOf(big.toString())
    val t0 = System.nanoTime()
    kr.jamsuham.core.via.DialogClicks.prepare(db)
    val ms = (System.nanoTime() - t0) / 1_000_000
    c.check("조각 5만 개 (${ms}ms)", ms < 1500 && db.widgets().size == 1 &&
        ((db.widgets()[0] as com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.data.widget.TextWidget).label() as com.viaversion.nbt.tag.StringTag).value.split("\n").size <= 40)
    return c.done()
}
