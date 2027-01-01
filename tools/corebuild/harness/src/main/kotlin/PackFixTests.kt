import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.pack.PackFonts
import java.io.File

/**
 * 리소스팩 읽기를 실제 게임에 맞춘 것 (`harness packfix`, 앱 2.8.2 / 클라우드 3.9.2 — 도스온라인 26.4 팩에서 칭호가 막대로 깨지던 것):
 * ① 보호된 팩이 목록에 "pack.mcmeta/"(폴더처럼, 앞 머리는 "PACK.MCMETA")로 숨긴 pack.mcmeta 와 그림도 자바 ZipFile 처럼 찾아 오버레이를 적용한다
 *    (부분 다운로드·통째로 받기 둘 다)
 * ② 한 글꼴 안에서 글자 하나는 먼저 나온 공급자가 정한다 — 빈칸과 그림 사이도 (바닐라)
 * ③ 글꼴이 빈칸으로 정한 글자는 다른 글꼴의 그림으로 바꾸지 않는다 ([PackFonts.FontSet.glyphFor])
 * ④ 여러 팩을 겹칠 때도 뒤의 팩이 정한 것(빈칸 또는 그림) 하나만 남는다
 */
fun packFixTest(): Boolean {
    val c = Checks("packfix")
    val server = RangeServer()
    val quiet = CoreLog { _, _, _ -> }
    fun load(zip: ByteArray, full: Boolean): PackFonts.FontSet {
        server.body = zip
        server.ranges = !full
        val cache = File("" + TMP + "/packfix-" + System.nanoTime())
        try {
            return PackFonts.load(server.url, null, cache, if (full) 16L shl 20 else 0, quiet)
        } finally {
            cache.deleteRecursively()
        }
    }
    fun json(s: String) = s.toByteArray()
    val meta = json(
        """{"pack":{"pack_format":64,"description":"t"},"overlays":{"entries":[""" +
            """{"directory":"old","formats":[18,34]},""" +
            """{"directory":"ov","formats":[97,9999],"min_format":[97,1],"max_format":9999}]}}""",
    )
    // 예전 판 글꼴: 빈칸 + 다른 그림 (오버레이가 통째로 바꾼다)
    val baseUi = json(
        """{"providers":[{"type":"space","advances":{"\uE000":1,"\uE010":-1}},""" +
            """{"type":"bitmap","file":"x:font/base.png","ascent":7,"height":8,"chars":["\uE100"]}]}""",
    )
    // 26.4 판 글꼴 (오버레이 ov): 점 그림 E5D2, 숨긴 그림 파일을 쓰는 E5D3
    val ovUi = json(
        """{"providers":[{"type":"space","advances":{"\uE000":1,"\uE010":-1}},""" +
            """{"type":"bitmap","file":"x:font/dot.png","ascent":6,"height":16,"chars":["\uE5D2"]},""" +
            """{"type":"bitmap","file":"x:font/hid.png","ascent":6,"height":16,"chars":["\uE5D3"]}]}""",
    )
    // 옛 버전용 오버레이 (적용하면 안 됨)
    val oldUi = json("""{"providers":[{"type":"bitmap","file":"x:font/base.png","ascent":7,"height":8,"chars":["\uE5D2\uE5D3"]}]}""")
    // 다른 글꼴: E000·E5D2·E777 을 그림으로 갖고 있다 (x:ui 의 빈칸 E000 을 이것으로 바꾸면 안 됨)
    val other = json("""{"providers":[{"type":"bitmap","file":"y:font/o.png","ascent":7,"height":8,"chars":["\uE000\uE5D2\uE777"]}]}""")
    // 같은 글꼴 안의 차례: E001 은 빈칸이 먼저, E003 은 그림이 먼저
    val order = json(
        """{"providers":[{"type":"space","advances":{"\uE001":3}},""" +
            """{"type":"bitmap","file":"z:font/a.png","ascent":7,"height":8,"chars":["\uE001\uE002"]},""" +
            """{"type":"bitmap","file":"z:font/a.png","ascent":7,"height":8,"chars":["\uE003"]},""" +
            """{"type":"space","advances":{"\uE003":9,"\uE004":5}}]}""",
    )
    val zip = craftZip(
        listOf(
            CraftEntry("pack.mcmeta/", meta, deflate = true, localName = "PACK.MCMETA"),
            CraftEntry("assets/x/font/ui.json", baseUi),
            CraftEntry("assets/x/textures/font/base.png", realPng(8, 8)),
            CraftEntry("old/assets/x/font/ui.json", oldUi),
            CraftEntry("ov/assets/x/font/ui.json", ovUi, deflate = true),
            CraftEntry("ov/assets/x/textures/font/dot.png", realPng(1, 16)),
            CraftEntry("ov/assets/x/textures/font/hid.png/", realPng(2, 16), localName = "OV/ASSETS/X/TEXTURES/FONT/HID.PNG"),
            CraftEntry("assets/y/font/other.json", other),
            CraftEntry("assets/y/textures/font/o.png", realPng(24, 8)),
            CraftEntry("assets/z/font/order.json", order),
            CraftEntry("assets/z/textures/font/a.png", realPng(16, 8)),
        ),
    )
    try {
        for (full in listOf(false, true)) {
            val how = if (full) "통째로 받기" else "부분 다운로드"
            val set = load(zip, full)
            val dot = set.glyph("x:ui", 0xE5D2)
            // 그림 경로는 논리 경로(assets/...)로 남는다. 기본 쪽에는 dot.png·hid.png 가 없으므로 그림이 읽혔으면 오버레이 것
            c.check("$how: 숨긴 pack.mcmeta 의 오버레이 적용 (E5D2 = 점 그림 h16)", dot != null && dot.image == "assets/x/textures/font/dot.png" && set.images[dot.image] != null && dot.height == 16 && dot.ascent == 6)
            val hid = set.glyph("x:ui", 0xE5D3)
            c.check("$how: 오버레이 안의 숨긴 그림 파일도 찾음 (E5D3)", hid != null && set.images[hid.image] != null)
            c.check("$how: 오버레이가 글꼴을 통째로 바꿈 (예전 판의 E100 없음)", set.glyph("x:ui", 0xE100) == null)
            c.check("$how: 옛 버전용 오버레이는 건너뜀", set.report?.contains("옛 버전용): old") == true && set.glyph("x:ui", 0xE5D2)?.image?.contains("base.png") != true)
            c.check("$how: 빈칸 E000 = +1, E010 = -1", set.advance("x:ui", 0xE000) == 1f && set.advance("x:ui", 0xE010) == -1f)
            c.check("$how: 빈칸 글자는 다른 글꼴의 그림으로 바꾸지 않음 (glyphFor E000 = 없음)", set.glyphFor("x:ui", 0xE000) == null && set.glyphAny(0xE000) != null)
            c.check("$how: 그 글꼴에 없는 글자는 다른 글꼴에서 (glyphFor E777)", set.glyphFor("x:ui", 0xE777)?.image == "assets/y/textures/font/o.png")
            c.check("$how: 빈칸이 먼저면 빈칸 (E001 = 3, 그림 없음)", set.advance("z:order", 0xE001) == 3f && set.glyph("z:order", 0xE001) == null)
            c.check("$how: 그림이 먼저면 그림 (E003 그림, 빈칸 없음)", set.glyph("z:order", 0xE003) != null && set.advance("z:order", 0xE003) == null)
            c.check("$how: 겹치지 않는 글자는 그대로 (E002 그림, E004 빈칸 5)", set.glyph("z:order", 0xE002) != null && set.advance("z:order", 0xE004) == 5f)
        }
        // 검토(2026-12-23)에서 더한 것: 오버레이가 64개를 넘으면 뒤의 64개만(뒤에 적힌 것이 우선 — 앞의 것을 뺀다),
        // 글꼴 설정은 게임처럼 목록에 보이는 것만(오버레이에 숨긴 같은 이름은 안 읽음 — 그림은 숨긴 것도 이름으로 찾는다),
        // 못 읽는 그림(너무 큼)의 공급자는 건너뛴다 → 그 글자는 뒤의 공급자가 정한다 (바닐라: 실패한 공급자는 빠진다)
        val many = (0 until 70).joinToString(",") { """{"directory":"o$it","formats":[97,9999]}""" }
        val bitmap = { file: String, chars: String -> """{"type":"bitmap","file":"$file","ascent":7,"height":8,"chars":["$chars"]}""" }
        val zip2 = craftZip(
            listOf(
                CraftEntry("pack.mcmeta", json("""{"pack":{"pack_format":64,"description":"t"},"overlays":{"entries":[$many]}}""")),
                CraftEntry("assets/c/textures/font/p.png", realPng(8, 8)),
                CraftEntry("o0/assets/c/font/first.json", json("""{"providers":[${bitmap("c:font/p.png", "\uE900")}]}""")),
                CraftEntry("o69/assets/c/font/last.json", json("""{"providers":[${bitmap("c:font/p.png", "\uE901")}]}""")),
                CraftEntry("assets/h/font/f.json", json("""{"providers":[${bitmap("h:font/base.png", "\uE950")}]}""")),
                CraftEntry("assets/h/textures/font/base.png", realPng(8, 8)),
                CraftEntry("o69/assets/h/font/f.json/", json("""{"providers":[${bitmap("h:font/ov.png", "\uE950\uE951")}]}"""), localName = "O69/ASSETS/H/FONT/F.JSON"),
                CraftEntry("assets/h/textures/font/ov.png", realPng(16, 8)),
                CraftEntry(
                    "assets/k/font/k.json",
                    json("""{"providers":[${bitmap("k:font/huge.png", "\uE960\uE961")},{"type":"space","advances":{"\uE960":3}},${bitmap("k:font/ok.png", "\uE961")}]}"""),
                ),
                CraftEntry("assets/k/textures/font/huge.png", fakePng(20000, 20000)),
                CraftEntry("assets/k/textures/font/ok.png", realPng(8, 8)),
            ),
        )
        for (full in listOf(false, true)) {
            val how = if (full) "통째로 받기" else "부분 다운로드"
            val set = load(zip2, full)
            c.check(
                "$how: 오버레이가 64개를 넘으면 뒤의 64개만 (o0 빠짐, o69 적용, 상태 글에 알림)",
                set.glyph("c:first", 0xE900) == null && set.glyph("c:last", 0xE901) != null && set.report?.contains("오버레이가 너무 많아") == true,
            )
            c.check(
                "$how: 글꼴 설정은 목록에 보이는 것 (오버레이에 숨긴 같은 이름은 안 읽음)",
                set.glyph("h:f", 0xE950)?.image == "assets/h/textures/font/base.png" && set.glyph("h:f", 0xE951) == null,
            )
            c.check("$how: 못 읽는 그림의 공급자는 건너뜀 → 뒤의 빈칸 (E960 = 3)", set.advance("k:k", 0xE960) == 3f && set.glyph("k:k", 0xE960) == null)
            c.check("$how: 못 읽는 그림의 공급자는 건너뜀 → 뒤의 그림 (E961)", set.glyph("k:k", 0xE961)?.image == "assets/k/textures/font/ok.png")
        }
        // 악의적인 pack.mcmeta: 같은 오버레이 5만 번 / 서로 다른 오버레이 4만 개 + 없는 그림을 가리키는 공급자 2,000개 — 오래 걸리지 않음
        // (예전에는 파일을 찾을 때마다 오버레이를 모두 훑어 몇 초~몇 시간)
        val missingFonts = json("{\"providers\":[" + (0 until 2000).joinToString(",") { bitmap("m:font/miss$it.png", "\uE000") } + "]}")
        for ((label, dirs) in listOf("같은 오버레이 5만 번" to List(50_000) { "d" }, "서로 다른 오버레이 4만 개" to List(40_000) { "d$it" })) {
            val meta3 = json("""{"pack":{"pack_format":64,"description":"t"},"overlays":{"entries":[""" + dirs.joinToString(",") { """{"directory":"$it"}""" } + "]}}")
            val t0 = System.nanoTime()
            val set = load(craftZip(listOf(CraftEntry("pack.mcmeta", meta3), CraftEntry("assets/m/font/m.json", missingFonts))), false)
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.check("$label + 없는 그림 2,000개: ${ms}ms (3초 안)", ms < 3000 && set.report?.contains("없는 그림 2000개") == true)
        }
        // 여러 팩 겹치기: 뒤의 팩이 정한 것 하나만
        val g = PackFonts.Glyph("a.png", 0, 0, 1, 1, 8, 7)
        val asGlyph = PackFonts.FontSet(mapOf("f:a" to mapOf(0xE050 to g)), emptyMap())
        val asSpace = PackFonts.FontSet(emptyMap(), emptyMap(), spaces = mapOf("f:a" to mapOf(0xE050 to 2f)))
        val m1 = PackFonts.FontSet.merge(listOf(asGlyph, asSpace))
        c.check("겹치기: 뒤의 팩이 빈칸이면 빈칸만", m1.glyph("f:a", 0xE050) == null && m1.advance("f:a", 0xE050) == 2f)
        val m2 = PackFonts.FontSet.merge(listOf(asSpace, asGlyph))
        c.check("겹치기: 뒤의 팩이 그림이면 그림만", m2.glyph("f:a", 0xE050) != null && m2.advance("f:a", 0xE050) == null)
        holes(c, ::load)
    } finally {
        server.stop()
    }
    return c.done()
}

/** 서버 창 그리기(3.16.0): 표에 없는 글자를 기본 글꼴로 그려도 되는 글꼴(plain)과, 다 읽지 못해 어떻게 보일지 모르는 글꼴(holes) */
private fun holes(c: Checks, load: (ByteArray, Boolean) -> PackFonts.FontSet) {
    val pic = """{"type":"bitmap","file":"p:font/a.png","ascent":7,"chars":["\uE001"]}"""
    fun ref(id: String) = """{"type":"reference","id":"$id"}"""
    fun vanilla(name: String, more: String) = """{"type":"bitmap","file":"minecraft:font/$name.png",$more,"chars":["AB"]}"""
    fun pack(fonts: Map<String, List<String>>, files: List<CraftEntry> = emptyList()) = craftZip(
        listOf(CraftEntry("assets/p/textures/font/a.png", realPng(8, 8))) + files +
            fonts.map { (id, list) -> CraftEntry("assets/${id.substringBefore(':')}/font/${id.substringAfter(':')}.json", """{"providers":[${list.joinToString(",")}]}""".toByteArray()) },
    )
    val fonts = mapOf(
        "p:lone" to listOf(pic),
        "p:text" to listOf(pic, ref("minecraft:default")),
        "p:text2" to listOf(ref("p:text")),
        "p:copied" to listOf(ref("minecraft:include/space"), ref("minecraft:include/default"), ref("minecraft:include/unifont")),
        "p:ttf" to listOf(pic, """{"type":"ttf","file":"p:x.ttf"}"""),
        "p:viattf" to listOf(ref("p:ttf")),
        "p:hex" to listOf("""{"type":"unihex","hex_file":"p:font/mine.zip"}"""),
        "p:hexvanilla" to listOf("""{"type":"unihex","hex_file":"minecraft:font/unifont.zip"}"""),
        "p:nopic" to listOf("""{"type":"bitmap","file":"p:font/none.png","ascent":7,"chars":["\uE009"]}"""),
        "p:badpic" to listOf("""{"type":"bitmap","file":"p:font/huge.png","ascent":7,"chars":["\uE00A"]}"""),
        "p:badpic2" to listOf("""{"type":"bitmap","file":"p:font/huge.png","ascent":7,"chars":["\uE00B"]}"""),
        "p:torn" to listOf("""{"type":"bitmap","file":"p:font/torn.png","ascent":7,"chars":["\uE00C"]}"""),
        "p:noref" to listOf(ref("q:none")),
        "p:uniform" to listOf(ref("minecraft:uniform")),
        "p:ascii" to listOf(vanilla("ascii", """"ascent":7""")),
        "p:lowered" to listOf(vanilla("ascii", """"ascent":-5""")),
        "p:tall" to listOf(vanilla("accented", """"ascent":10,"height":12""")),
        "p:squashed" to listOf(vanilla("accented", """"ascent":7""")),
        "minecraft:default" to listOf(pic, vanilla("nonlatin_european", """"ascent":7""")),
    )
    val set = load(pack(fonts, listOf(CraftEntry("assets/p/font/mine.zip", ByteArray(4)), CraftEntry("assets/p/textures/font/huge.png", fakePng(20000, 20000)), CraftEntry("assets/p/textures/font/torn.png", phantomOffset = 0xF0000000L, phantomSize = 1000))), false)
    c.check("기본 글꼴로 이어지는 글꼴 (${set.plain.sorted()})", set.plain == setOf("minecraft:default", "p:text", "p:text2", "p:copied", "p:hexvanilla", "p:ascii", "p:tall"))
    c.check("다 읽지 못한 글꼴 (${set.holes.sorted()})", set.holes == setOf("p:ttf", "p:viattf", "p:hex", "p:nopic", "p:badpic", "p:badpic2", "p:torn", "p:noref", "p:uniform", "p:lowered", "p:squashed"))
    c.check("읽은 그림은 그대로 씀", set.glyph("p:ttf", 0xE001) != null && set.glyph("p:text2", 0xE001) != null)

    // 바닐라의 글꼴 그림을 바꿔 치운 팩: 기본 글꼴이 어떻게 생겼는지 모른다. 기본 글꼴 설정에서 그 그림을 읽었으면 아는 것
    val ascii = CraftEntry("assets/minecraft/textures/font/ascii.png", realPng(128, 128))
    val swapped = load(pack(mapOf("p:text" to listOf(pic, ref("minecraft:default")), "p:lone" to listOf(pic)), listOf(ascii)), false)
    c.check("바닐라의 글꼴 그림을 바꾼 팩: 기본 글꼴과 그것으로 이어지는 글꼴 (${swapped.holes})", swapped.holes == setOf("minecraft:default", "p:text"))
    val read = load(pack(mapOf("minecraft:default" to listOf(pic, vanilla("ascii", """"ascent":7"""))), listOf(ascii)), false)
    c.check("그 그림을 글꼴 설정에서 읽었으면 괜찮음 (${read.holes})", read.holes.isEmpty() && read.glyph(null, 'A'.code) != null)

    val deep = load(pack((0..12).associate { "d:f$it" to listOf(if (it == 12) pic else ref("d:f${it + 1}")) }), false)
    c.check("참조를 끝까지 따라가지 못한 글꼴 (${deep.holes})", "d:f0" in deep.holes && "d:f12" !in deep.holes)
    val broken = load(craftZip(listOf(CraftEntry("assets/p/textures/font/a.png", realPng(8, 8)), CraftEntry("assets/p/font/ok.json", """{"providers":[$pic]}""".toByteArray()), CraftEntry("assets/p/font/bad.json", "{{{".toByteArray()))), false)
    c.check("설정을 읽지 못한 글꼴 (${broken.holes})", broken.holes == setOf("p:bad"))
    val crowd = (0 until 16).joinToString(",") { r -> "\"" + (0 until 16_000).joinToString("") { String(Character.toChars(0x10000 + r * 16_000 + it)) } + "\"" }
    val full = load(pack(mapOf("p:big" to listOf("""{"type":"bitmap","file":"p:font/a.png","ascent":7,"chars":[$crowd]}"""))), false)
    c.check("한도에 걸려 글자를 덜 읽은 글꼴 (${full.holes}, 글자 ${full.glyphCount})", full.holes == setOf("p:big"))
    // 그림 합계 한도(48MB): 일곱째 그림에서 넘고, 그 뒤의 그림은 보지도 않는다
    val heavy = load(craftZip((0..8).flatMap { listOf(CraftEntry("assets/p/textures/font/h$it.png", ByteArray(7_900_000), deflate = true), CraftEntry("assets/p/font/h$it.json", """{"providers":[${pic.replace("a.png", "h$it.png")}]}""".toByteArray())) }), false)
    c.check("그림이 너무 많아 못 읽은 글꼴 (${heavy.holes})", heavy.holes.size == 3 && (0..8).count { heavy.glyph("p:h$it", 0xE001) != null } == 6 && heavy.holes.none { heavy.glyph(it, 0xE001) != null })
    val long = """{"providers":[$pic]${" ".repeat(1_900_000)}}""".toByteArray()
    val many = load(craftZip(listOf(CraftEntry("assets/p/textures/font/a.png", realPng(8, 8))) + (0..6).map { CraftEntry("assets/p/font/f$it.json", long, deflate = true) }), false)
    c.check("설정이 너무 많아 뒤의 글꼴을 못 읽은 팩은 모든 글꼴 (${many.holes}, 읽은 글꼴 ${many.fonts.size})", many.holes == setOf("*") && many.fonts.size in 1..6)

    // 저장했다 읽어도, 겹쳐도 그대로
    val cache = File("$TMP/packholes-" + System.nanoTime())
    val s = RangeServer()
    try {
        s.body = pack(fonts)
        val first = PackFonts.load(s.url, null, cache, 0, CoreLog { _, _, _ -> })
        val again = PackFonts.load(s.url, null, cache, 0, CoreLog { _, _, _ -> })
        c.check("저장해 둔 것을 읽어도 같음", first.plain.isNotEmpty() && first.holes.isNotEmpty() && again.plain == first.plain && again.holes == first.holes)
    } finally {
        s.stop()
        cache.deleteRecursively()
    }
    fun with(plain: Set<String>, holes: Set<String>) = PackFonts.FontSet(emptyMap(), emptyMap(), plain = plain, holes = holes)
    val both = PackFonts.FontSet.merge(listOf(with(setOf("a:x"), setOf("a:y")), with(setOf("b:x"), setOf("minecraft:default"))))
    c.check("겹치기: 모두 모음, 기본 글꼴을 모르면 그것으로 이어지는 글꼴도 모름", both.plain == setOf("a:x", "b:x") && both.holes == setOf("a:y", "minecraft:default", "a:x", "b:x"))
}
