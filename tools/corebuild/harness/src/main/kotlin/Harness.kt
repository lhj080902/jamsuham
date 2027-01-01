import kr.jamsuham.core.*
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class Rec : SessionListener {
    val vitals = CopyOnWriteArrayList<Vitals?>()
    val deaths = CopyOnWriteArrayList<DeathInfo>()
    override fun onVitals(vitals: Vitals?) { this.vitals += vitals; println("${ts()} [체력] $vitals") }
    override fun onDeath(death: DeathInfo) { deaths += death; println("${ts()} [사망] $death / ${death.describe()}") }
    val states = CopyOnWriteArrayList<SessionStatus>()
    val lines = CopyOnWriteArrayList<String>()
    val t0 = System.currentTimeMillis()
    fun ts() = "%5.1fs".format((System.currentTimeMillis() - t0) / 1000.0)
    override fun onStatus(status: SessionStatus) { states += status; println("${ts()} [상태] ${status.state} ${status.message}") }
    override fun onLine(line: LogLine) { lines += line.text.plain; println("${ts()} [줄] ${line.kind} ${line.text.plain}") }
    override fun onMenu(menu: Menu?) { }
}


/** 시험용 임시 폴더 (캐시·데이터). 환경 변수 HARNESS_TMP 로 바꿀 수 있음 */
val TMP: String = System.getenv("HARNESS_TMP") ?: (System.getProperty("java.io.tmpdir") + "/jamsuham-harness")

fun session(addr: String, rec: Rec) = AfkSession(File("" + TMP + "/data"),
    SessionConfig(addr), { JoinCredentials.offline("Tester") }, rec, log = CoreLog { _, _, _ -> }, dns = null)

fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(100) }
    return cond()
}

fun main(args: Array<String>) {
    // 클라우드 Main 과 같게 (Packs 가 평문 http 를 확인한 IP 로 붙으며 Host 머리를 보낸다)
    System.setProperty("sun.net.http.allowRestrictedHeaders", "true")
    val mode = args[0]
    if (System.getenv("EN") == "1") kr.jamsuham.core.Lang.english = true
    val rec = Rec()
    var ok: Boolean
    when (mode) {
        "dupe" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            ok = waitFor(60_000) { rec.states.lastOrNull()?.state == SessionState.STOPPED }
            Thread.sleep(15_000) // 재접속을 시도하지 않는지 지켜봄
            val joins = rec.lines.count { it == "서버에 들어갔습니다" }
            ok = ok && joins == 1 && rec.states.last().state == SessionState.STOPPED && rec.lines.any { it.contains("다른 곳(PC 등)") }
            println("RESULT dupe joins=$joins ok=$ok final=${rec.states.last().state} lines=${rec.lines.takeLast(4)}")
        }
        "authkick" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            ok = waitFor(150_000) { rec.states.lastOrNull()?.state == SessionState.STOPPED }
            val retries = rec.lines.count { it.contains("정품 인증에 실패했습니다") }
            ok = ok && retries == 2 && rec.lines.any { it.contains("3번 이어져서 멈춥니다") }
            println("RESULT authkick retries=$retries ok=$ok")
        }
        "full" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            ok = waitFor(150_000) { rec.states.lastOrNull()?.state == SessionState.STOPPED }
            val joins = rec.lines.count { it == "서버에 들어갔습니다" }
            ok = ok && joins == 3 && rec.lines.any { it.contains("차단·화이트리스트") }
            println("RESULT full joins=$joins ok=$ok")
        }
        "stop" -> {
            // 응답 없는 주소(블랙홀) → 핑이 6초 기다리는 중에 끊기
            val s = session(args.getOrElse(1) { "10.255.255.1:25565" }, rec); s.start()
            waitFor(10_000) { rec.states.any { it.message.contains("서버 확인") } }
            Thread.sleep(500)
            val t = System.currentTimeMillis(); s.stop()
            ok = waitFor(10_000) { rec.states.lastOrNull()?.state == SessionState.STOPPED }
            val ms = System.currentTimeMillis() - t
            Thread.sleep(9_000) // 늦게 끝난 핑이 상태를 덮어쓰지 않는지
            ok = ok && ms < 500 && rec.states.last().state == SessionState.STOPPED
            println("RESULT stop latencyMs=$ms final=${rec.states.last().state} ok=$ok")
        }
        "backoff" -> {
            val k = CloseReason.Kicked(kr.jamsuham.core.text.ChatText.of("Server is full"), false)
            val a = CloseReason.Kicked(kr.jamsuham.core.text.ChatText.of("You are already connected to this proxy!"), false)
            val l = CloseReason.Lost("x")
            val d = kr.jamsuham.core.text.ChatText.of("다른 곳에서 같은 계정으로 접속했습니다")
            println("kick60  " + (1..12).map { AfkSession.computeBackoff(k, it, 60) })
            println("kick300 " + (1..12).map { AfkSession.computeBackoff(k, it, 300) })
            println("lost300 " + (1..10).map { AfkSession.computeBackoff(l, it, 300) })
            println("already " + (1..10).map { AfkSession.computeBackoff(a, it, 60) })
            println("dupe=${AfkSession.isDuplicateLogin(d.plain)} alreadyOnDupe=${AfkSession.isAlreadyConnected(CloseReason.Kicked(d,false))} " +
                "permBan=${AfkSession.isPermanentKick("You are banned")} permAuth=${AfkSession.isPermanentKick("Failed to verify username!")} auth=${AfkSession.isAuthKick("Failed to verify username!")}")
            ok = true
        }
        "miny" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            waitFor(30_000) { rec.states.lastOrNull()?.state == SessionState.ONLINE }
            Thread.sleep(3000)
            val w = s.liveConnection?.world
            val f = s.liveConnection!!.javaClass.getDeclaredField("dimensionMinY").apply { isAccessible = true }
            println("REG dimensionMinY=${f.get(s.liveConnection)}")
            println("RESULT miny minY=${w?.minY} creds=${JoinCredentials("A", java.util.UUID.randomUUID(), "SECRET-TOKEN")}")
            ok = w?.minY == -64
            s.stop(); Thread.sleep(500)
        }
        "report" -> {
            val set = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:${args[1]}/x.zip", null, File("" + TMP + "/packcache-rep-" + System.nanoTime()), (System.getenv("MAXFULL") ?: "0").toLong())
            println("REPORT glyphs=${set.glyphCount}\n${set.report}")
            ok = set.report != null
            println("RESULT report ok=$ok")
        }
        "stick" -> {
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}", walkOnJoin = false), { JoinCredentials.offline("Tester") }, rec, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            fun pos(n: String) = s.liveConnection?.let { c -> if (n == "x") c.currentX else c.currentZ } ?: Double.NaN
            waitFor(15_000) { s.liveConnection?.canWalk == true }
            Thread.sleep(300)
            val x0 = pos("x"); val z0 = pos("z")
            s.setStick(0.7071f, -0.7071f) // 북동
            Thread.sleep(1000)
            s.setStick(0f, 0f)
            Thread.sleep(600) // 손을 떼도 0.35초쯤 미끄러진다 (실제 게임의 마찰)
            val x1 = pos("x"); val z1 = pos("z")
            Thread.sleep(500)
            val x2 = pos("x")
            println("RESULT stick dx=${x1 - x0} dz=${z1 - z0} afterStop=${x2 - x1}")
            ok = x1 - x0 > 2.0 && z0 - z1 > 2.0 && kotlin.math.abs((x1 - x0) - (z0 - z1)) < 0.5 && x2 == x1
            s.stop(); Thread.sleep(500)
        }
        "png" -> {
            // 정상 PNG 를 만들고 → CRC·adler32 를 망가뜨림 → 고친 뒤 픽셀이 같은지
            val img = java.awt.image.BufferedImage(16, 8, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            for (x in 0 until 16) for (y in 0 until 8) img.setRGB(x, y, if (x < 6) 0xFFFF0000.toInt() else 0x400000FF)
            val good = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
            val bad = good.copyOf()
            // 모든 조각의 CRC 를 뒤집고, IDAT 끝 4바이트(adler32)도 뒤집는다
            var p = 8
            while (p + 8 <= bad.size) {
                val len = java.nio.ByteBuffer.wrap(bad, p, 4).int
                val type = String(bad, p + 4, 4)
                if (type == "IDAT") for (i in 1..4) bad[p + 8 + len - i] = (bad[p + 8 + len - i].toInt() xor 0x5A).toByte()
                for (i in 0 until 4) bad[p + 8 + len + i] = (bad[p + 8 + len + i].toInt() xor 0xFF).toByte()
                p += 12 + len
            }
            val badReads = runCatching { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(bad)) }.getOrNull() != null
            val fixed = kr.jamsuham.core.pack.PackFonts.repairPng(bad)
            val back = fixed?.let { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(it)) }
            val same = back != null && (0 until 16).all { x -> (0 until 8).all { y -> back.getRGB(x, y) == img.getRGB(x, y) } }
            // 고친 PNG 의 CRC 가 모두 맞는지 직접 검사 (안드로이드 libpng 처럼)
            var crcOk = fixed != null
            if (fixed != null) { var q = 8; while (q + 8 <= fixed.size) { val len = java.nio.ByteBuffer.wrap(fixed, q, 4).int; val c = java.util.zip.CRC32().apply { update(fixed, q + 4, 4 + len) }.value.toInt(); if (c != java.nio.ByteBuffer.wrap(fixed, q + 8 + len, 4).int) crcOk = false; q += 12 + len } }
            val goodToo = kr.jamsuham.core.pack.PackFonts.repairPng(good)?.let { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(it)) } != null
            println("RESULT png badReadsBefore=$badReads fixedSame=$same crcOk=$crcOk goodStillOk=$goodToo")
            ok = same && crcOk && goodToo
        }
        "msa" -> {
            val c = net.raphimc.minecraftauth.msa.model.MsaApplicationConfig("12345678-1234-1234-1234-123456789abc", net.raphimc.minecraftauth.msa.data.MsaConstants.SCOPE_OFFLINE_ACCESS, null, null, net.raphimc.minecraftauth.msa.data.MsaEnvironment.MICROSOFT_ONLINE_CONSUMERS)
            println("URL " + c.environment.authorizeUrl + " params=" + c.authCodeParameters + " redirect=" + (c.redirectUri ?: c.environment.nativeClientUrl) + " title=" + c.isTitleClientId)
            ok = !c.isTitleClientId
        }
        "prune" -> {
            val dir = File("" + TMP + "/packcache-prune-" + System.nanoTime())
            val a = "http://127.0.0.1:${args[1]}/a.zip"; val b = "http://127.0.0.1:${args[1]}/b.zip"
            kr.jamsuham.core.pack.PackFonts.load(a, null, dir, 0); kr.jamsuham.core.pack.PackFonts.load(b, null, dir, 0)
            val before = dir.list()!!.sorted()
            val freed = kr.jamsuham.core.pack.PackFonts.pruneCache(dir, listOf(b to null))
            val after = dir.list()!!.sorted()
            val fromCache = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:1/x.zip".let { b }, null, dir, 0).glyphCount
            println("RESULT prune before=$before after=$after freed=$freed bGlyphsFromCache=$fromCache")
            ok = before.size == 2 && after == listOf(kr.jamsuham.core.pack.PackFonts.cacheName(b, null)) && freed > 0 && fromCache == 5
        }
        "spaces" -> {
            val dir = File("" + TMP + "/packcache-space-" + System.nanoTime())
            val u = "http://127.0.0.1:${args[1]}/space.zip"
            val a = kr.jamsuham.core.pack.PackFonts.load(u, null, dir, 0)
            val b = kr.jamsuham.core.pack.PackFonts.load(u, null, dir, 0) // 두 번째는 캐시에서
            println("RESULT spaces fresh=${a.advance(null, 0xE011)},${a.advance(null, 0xE012)} cached=${b.advance(null, 0xE011)} glyphs=${a.glyphCount}")
            ok = a.advance(null, 0xE011) == -40f && a.advance(null, 0xE012) == -1f && b.advance(null, 0xE011) == -40f && a.glyphCount == 2
        }
        "walk" -> {
            val lines = CopyOnWriteArrayList<String>()
            val r2 = object : SessionListener { override fun onLine(line: LogLine) { lines += line.text.plain } }
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}"), { JoinCredentials.offline("Tester") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            fun pos(n: String) = s.liveConnection?.let { c -> if (n == "x") c.currentX else c.currentZ } ?: Double.NaN
            val zs = CopyOnWriteArrayList<Double>()
            val t0 = System.currentTimeMillis()
            while (System.currentTimeMillis() - t0 < 30_000 && lines.none { "걸음" in it }) { zs += pos("z"); Thread.sleep(50) }
            // 미끄러짐이 끝날 때까지 — PC 가 바쁘면 틱이 밀려서 정해 둔 시간으로는 모자랄 수 있다
            val t1 = System.currentTimeMillis()
            do { val z = pos("z"); Thread.sleep(250); zs += pos("z") } while (z != zs.last() && System.currentTimeMillis() - t1 < 5_000)
            val start = zs.firstOrNull { !it.isNaN() && it != 0.0 } ?: Double.NaN
            val minZ = zs.filter { !it.isNaN() }.minOrNull() ?: Double.NaN
            println("RESULT walk start=$start minZ=$minZ end=${zs.last()} line=${lines.firstOrNull { "걸음" in it }}")
            ok = lines.any { "걸음" in it } && start - minZ > 1.0 && kotlin.math.abs(zs.last() - start) < 0.01
            s.stop(); Thread.sleep(500)
        }
        "world" -> {
            val w = kr.jamsuham.core.world.World()
            fun section(buf: io.netty.buffer.ByteBuf, blockValue: Int) {
                buf.writeShort(4096)            // non-air
                buf.writeByte(0); writeVar(buf, blockValue); writeVar(buf, 0) // 블록: 한 가지 값
                buf.writeByte(0); writeVar(buf, 1); writeVar(buf, 0)          // 바이옴
            }
            val b1 = io.netty.buffer.Unpooled.buffer(); repeat(24) { section(b1, 1) }
            val b2 = io.netty.buffer.Unpooled.buffer(); repeat(24) { section(b2, 1) }
            w.setDimensionMinY(-64)
            w.loadChunk(0, 0, b1); w.loadChunk(1, 0, b2)
            val before = w.stateAt(5, 0, 5) == 1 && w.stateAt(20, 0, 5) == 1
            w.setBlock(5, 0, 5, 9)
            val cow = w.stateAt(5, 0, 5) == 9 && w.stateAt(6, 0, 5) == 1 && w.stateAt(20, 0, 5) == 1
            // 잘못된 청크: 팔레트 개수가 엄청 큼 → 예외 없이 그 청크만 버림
            val bad = io.netty.buffer.Unpooled.buffer(); bad.writeShort(10); bad.writeByte(4); writeVar(bad, 2_000_000_000)
            val noCrash = runCatching { w.loadChunk(5, 5, bad) }.isSuccess && w.stateAt(5 * 16, 0, 5 * 16) == -1
            println("RESULT world shared=$before copyOnWrite=$cow badChunkDropped=$noCrash")
            ok = before && cow && noCrash
        }
        "vitals" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            waitFor(30_000) { rec.deaths.isNotEmpty() }
            Thread.sleep(800)
            val d = rec.deaths.firstOrNull()
            val v = rec.vitals.filterNotNull().firstOrNull { it.maxHealth == 40f && it.absorption == 4f }
            println("RESULT vitals vital=$v death=${d?.describe()} log=${rec.lines.firstOrNull { it.contains("사망") }}")
            ok = v != null && v.health == 31.5f && v.food == 17 && d?.killer == "좀비" && d.cause == "공격당함"
            s.stop(); Thread.sleep(500)
        }
        "deathparse" -> {
            val cases = listOf(
                """{"translate":"death.attack.arrow.item","with":[{"text":"Steve"},{"text":"Alex"},{"translate":"chat.square_brackets","with":[{"translate":"item.minecraft.bow"}]}]}""",
                """{"translate":"death.fell.accident.ladder","with":[{"text":"Steve"}]}""",
                """{"translate":"death.attack.lava","with":[{"text":"Steve"}]}""",
                """{"text":"Steve가 함정에 빠졌다"}""",
                """{"text":""}""",
            )
            for (c in cases) { val d = kr.jamsuham.core.text.DeathMessages.parseJson(c, 0); println("CASE ${d.describe()}  | msg=${d.message}") }
            println("CHAT " + kr.jamsuham.core.text.ChatText.fromJson(cases[0]).plain)
            ok = true
        }
        "idle" -> {
            val s = session("127.0.0.1:${args[1]}", rec); s.start()
            waitFor(30_000) { rec.states.lastOrNull()?.state == SessionState.ONLINE }
            Thread.sleep(2500) // 텔레포트(100.5, 70, 100.5)까지 기다림
            val c = s.liveConnection!!
            // 발밑(청크 6,6)에 y -64~63 이 전부 돌인 평평한 지형을 넣는다
            val buf = io.netty.buffer.Unpooled.buffer()
            repeat(24) { i ->
                val stone = i < 8
                buf.writeShort(if (stone) 4096 else 0)
                buf.writeByte(0); writeVar(buf, if (stone) 1 else 0); writeVar(buf, 0)
                buf.writeByte(0); writeVar(buf, 1); writeVar(buf, 0)
            }
            c.world.setDimensionMinY(-64)
            c.world.loadChunk(6, 6, buf)
            val f = c.javaClass.getDeclaredField("positionTask").apply { isAccessible = true }
            fun delays(n: Int): List<Long> = (1..n).map { Thread.sleep(150); (f.get(c) as java.util.concurrent.ScheduledFuture<*>).getDelay(java.util.concurrent.TimeUnit.MILLISECONDS) }
            val idle1 = delays(8)
            val y0 = c.currentY
            s.setMovement(1) // 북쪽으로 걷기
            val moving = delays(8)
            s.setMovement(0)
            Thread.sleep(3000) // 땅에 떨어져 멈출 시간
            val y1 = c.currentY
            val idle2 = delays(8)
            val t = s.traffic
            println("RESULT idle idleDelays=$idle1 movingDelays=$moving idleAgain=$idle2 y=$y0->$y1 traffic=$t")
            ok = idle1.max() > 300 && moving.max() <= 50 && idle2.max() > 300 && y1 == 64.0 && t.received > 0 && t.sent > 0
            Thread.sleep(6000) // 서버가 가만히 있는 동안 받는 위치 패킷 수를 세도록
            s.stop(); Thread.sleep(800)
        }
        "click" -> {
            val cases = listOf(
                """{"text":"","extra":[{"text":"[수락]","color":"green","clickEvent":{"action":"run_command","value":"/tpaccept"},"hoverEvent":{"action":"show_text","contents":{"text":"눌러서 수락"}}},{"text":" "},{"text":"[거절]","clickEvent":{"action":"run_command","value":"/tpdeny"}}]}""",
                """{"text":"디스코드: https://discord.gg/abc123. 놀러오세요"}""",
                """{"text":"https://discord.gg/abc에서 확인 (https://a.kr/x?y=1&z=2)"}""",
                """{"translate":"death.attack.badRespawnPoint.message","with":[{"text":"Steve"},{"translate":"death.attack.badRespawnPoint.link"}]}""",
                """{"text":"사이트","click_event":{"action":"open_url","url":"https://example.com"}}""",
                """{"text":"§a[복사]§r 코드","clickEvent":{"action":"copy_to_clipboard","value":"ABC-123"}}""",
                """{"text":"명령어 제안","clickEvent":{"action":"suggest_command","value":"/msg Steve "}}""",
            )
            for (c in cases) {
                val t = kr.jamsuham.core.text.ChatText.fromJson(c)
                println("CASE " + t.spans.joinToString(" | ") { "'${it.text}'" + (it.click?.let { k -> " ->${k.action}:${k.value}" } ?: "") + (it.hover?.let { h -> " (설명:$h)" } ?: "") })
            }
            val t1 = kr.jamsuham.core.text.ChatText.fromJson(cases[0]).spans
            val t2 = kr.jamsuham.core.text.ChatText.fromJson(cases[1]).spans
            val t4 = kr.jamsuham.core.text.ChatText.fromJson(cases[5]).spans
            ok = t1.first { it.text == "[수락]" }.click?.value == "/tpaccept" && t1.first { it.text == "[수락]" }.hover == "눌러서 수락" &&
                t1.first { it.text == "[거절]" }.click?.value == "/tpdeny" &&
                t2.any { it.text == "https://discord.gg/abc123" && it.click?.action == kr.jamsuham.core.text.ChatClick.Action.OPEN_URL } &&
                t4.all { it.click?.value == "ABC-123" }
            println("RESULT click ok=$ok")
        }
        "drop" -> {
            // 아이템 버리기: 1개(Q) → THROW 버튼 0, 전부(Ctrl+Q) → 버튼 1. 1.8 서버면 ViaRewind 가 옛 형식으로 바꿔 보낸다
            val got = CopyOnWriteArrayList<String>()
            val r2 = object : SessionListener { override fun onLine(line: LogLine) { got += line.text.plain } }
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}", walkOnJoin = false), { JoinCredentials.offline("Tester") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            waitFor(15_000) { got.any { it.contains("READY") } }
            Thread.sleep(300)
            val badSlot = s.dropItem(3, false) // 제작 칸은 거절
            val one = s.dropItem(37, false)
            Thread.sleep(400)
            val all = s.dropItem(9, true)
            waitFor(5_000) { got.count { it.contains("CLICK") } >= 2 }
            val clicks = got.filter { it.contains("CLICK") }
            println("RESULT drop badSlot=$badSlot one=$one all=$all clicks=$clicks")
            ok = !badSlot && one && all && clicks.size == 2 &&
                clicks[0].contains("window=0 slot=37 button=0 mode=4") && clicks[1].contains("window=0 slot=9 button=1 mode=4")
            s.stop(); Thread.sleep(500)
        }
        "showcase" -> {
            // 스토어 스크린샷 장면(showcase.js)이 앱 엔진에서 제대로 읽히는지: 채팅·접속자·인벤토리·지도 블록·메뉴(파일로 열기)
            val lines = CopyOnWriteArrayList<LogLine>()
            var players = PlayerList.EMPTY; var inv = Inventory.EMPTY; var menu: Menu? = null; var vit: Vitals? = null
            val r2 = object : SessionListener {
                override fun onLine(line: LogLine) { lines += line; println("[줄] ${line.text.plain}") }
                override fun onPlayers(list: PlayerList) { players = list }
                override fun onInventory(inventory: Inventory) { inv = inventory }
                override fun onMenu(m: Menu?) { menu = m }
                override fun onVitals(vitals: Vitals?) { if (vitals != null) vit = vitals }
            }
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}", walkOnJoin = false, joinCommands = listOf("/잠수"), joinCommandDelaySec = 2),
                { JoinCredentials.offline("Jamsu_Diver") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            waitFor(20_000) { lines.any { it.text.plain.contains("잠수 걸어 뒀어요") } }
            Thread.sleep(500)
            val w = s.liveConnection?.world
            fun st(x: Int, y: Int, z: Int) = w?.stateAt(x, y, z) ?: -2
            val blocks = listOf(st(10, 63, -4), st(10, 64, -4), st(-8, 63, 14), st(20, 63, -12), st(16, 64, -12), st(-20, 64, -20), st(10, 63, -2), st(40, 63, 40))
            val click = lines.any { l -> l.text.spans.any { it.click?.value == "/tpaccept" } }
            val afk = lines.any { it.text.plain.contains("잠수 모드가 켜졌습니다") }
            File(args[2]).writeText("open")
            waitFor(8_000) { menu != null && menu!!.items.count { it.slot < 27 } == 6 }
            val m = menu
            println("RESULT showcase lines=${lines.size} click=$click afk=$afk players=${players.players.size} inv=${inv.slots.size} vitals=$vit blocks=$blocks menu=${m?.title?.plain} ${m?.items?.filter { it.slot < 27 }?.map { it.name.plain }}")
            ok = click && afk && players.players.size == 8 && inv.slots.size == 18 && vit?.health == 17f &&
                blocks == listOf(9, 0, 86, 15, 14, 4340, 13526, 9) && m?.title?.plain == "바다마을 메뉴" && m.items.count { it.slot < 27 } == 6
            s.stop(); Thread.sleep(500)
        }
        "clicknet" -> {
            val got = CopyOnWriteArrayList<LogLine>()
            val r2 = object : SessionListener { override fun onLine(line: LogLine) { got += line } }
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}"), { JoinCredentials.offline("Tester") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            waitFor(20_000) { got.any { l -> l.text.spans.any { it.click != null } } }
            val line = got.firstOrNull { l -> l.text.spans.any { it.click != null } }
            println("RESULT clicknet " + (line?.text?.spans?.joinToString(" | ") { "'${it.text}'" + (it.click?.let { k -> " ->${k.action}:${k.value}" } ?: "") + (it.hover?.let { h -> " (설명:$h)" } ?: "") } ?: "없음"))
            ok = line != null && line.text.spans.any { it.click?.value == "/tpaccept" && it.hover == "눌러서 수락" } && line.text.spans.any { it.click?.value == "https://example.com" }
            s.stop(); Thread.sleep(500)
        }
        "joincmd" -> {
            val sent = CopyOnWriteArrayList<Pair<Long, String>>()
            var sess: AfkSession? = null
            val r2 = object : SessionListener {
                override fun onLine(line: LogLine) { val t = line.text.plain; if (t.startsWith("자동 실행")) { sent += System.currentTimeMillis() to t; println("${rec.ts()} $t") } }
                override fun onMenu(menu: Menu?) { if (menu != null) Thread { Thread.sleep(300); sess?.clickMenu(13) }.start() } // 리소스팩 창 닫기
            }
            sess = AfkSession(File("" + TMP + "/data"),
                SessionConfig("127.0.0.1:${args[1]}", joinCommands = listOf("/one", "/two", "/three"), joinCommandDelaySec = 1, joinCommandIntervalSec = 3),
                { JoinCredentials.offline("Tester") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            sess.start()
            waitFor(40_000) { sent.size >= 3 }
            val gaps = sent.zipWithNext { a, b -> b.first - a.first }
            println("RESULT joincmd sent=${sent.map { it.second }} gapsMs=$gaps")
            ok = sent.size == 3 && gaps.all { it in 2900..3500 }
            sess.stop(); Thread.sleep(500)
        }
        "probe" -> {
            val addr = args[1]
            val target = try { kr.jamsuham.core.net.AddressResolver.resolve(addr, kr.jamsuham.core.net.AddressResolver.UdpDns(listOf("1.1.1.1", "8.8.8.8"))) } catch (t: Throwable) { println("RESOLVE FAIL $t"); kr.jamsuham.core.net.AddressResolver.resolve(addr, null) }
            println("TARGET $target")
            kr.jamsuham.core.via.ViaSetup.init(File("" + TMP + "/data/via"))
            val newest = com.viaversion.viaversion.api.protocol.version.ProtocolVersion.getProtocols().filter { it.isKnown && it.version > 0 }.maxOf { it.version }
            for ((name, proto) in listOf("1.8" to 47, "1.12.2" to 340, "1.20.4" to 765, "1.21.4" to 769, "최신" to newest)) {
                try {
                    val p = kr.jamsuham.core.net.StatusPinger.ping(target, proto)
                    println("PING as $name($proto) -> server says protocol=${p.protocol} version='${p.versionName}' players=${p.online}/${p.max}")
                } catch (t: Throwable) { println("PING as $name($proto) FAIL ${t.javaClass.simpleName}: ${t.message}") }
            }
            ok = true
        }
        "packtest" -> {
            val port = args[1]
            val cache = File("" + TMP + "/packcache-" + System.nanoTime())
            fun stats(): Long = java.net.URL("http://127.0.0.1:$port/stats").readText().toLong()
            fun describe(set: kr.jamsuham.core.pack.PackFonts.FontSet) = set.fonts.entries.joinToString("; ") { (f, m) -> f + "=" + m.entries.joinToString(",") { (cp, g) -> "U+%04X->%s[%d,%d of %dx%d h%d]".format(cp, g.image.substringAfterLast('/'), g.col, g.row, g.cols, g.rows, g.height) } }
            stats()
            val ranged = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:$port/pack.zip", "a".repeat(40), cache, 0, CoreLog { _, m, _ -> println("LOG $m") })
            val rangedBytes = stats()
            println("RANGED bytes=$rangedBytes glyphs=${ranged.glyphCount} ${describe(ranged)}")
            val full = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:$port/pack.zip?norange", "b".repeat(40), cache, 50L shl 20)
            val fullBytes = stats()
            println("FULL bytes=$fullBytes glyphs=${full.glyphCount}")
            val noFull = runCatching { kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:$port/pack.zip?norange", "c".repeat(40), cache, 0) }
            println("NOFULL ${noFull.exceptionOrNull()?.message}")
            val cached = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:1/unreachable.zip", "a".repeat(40), cache, 0)
            println("CACHED glyphs=${cached.glyphCount} imgSize=${kr.jamsuham.core.pack.PackFonts.pngSize(cached.images.values.first())}")
            val ct = kr.jamsuham.core.text.ChatText.fromJson("""{"text":"\ue001[VIP] 철수 \u9c57","extra":[{"text":"\ue100","font":"server:rank","color":"gold"},{"text":" 안녕"}]}""")
            println("CHAT plain='${ct.plain}' spans=" + ct.spans.joinToString(" | ") { "'${it.text}'" + (it.glyphs?.let { g -> " glyphs=" + g.codePoints().toArray().joinToString(",") { "U+%04X".format(it) } } ?: "") + (it.font?.let { " font=$it" } ?: "") })
            val d = ranged.fonts["minecraft:default"]; val r = ranged.fonts["server:rank"]
            ok = rangedBytes < 200_000 && ranged.glyphCount == 5 && d?.containsKey(0xE001) == true && d.containsKey(0x9C57) && r?.containsKey(0xE100) == true && r.containsKey(0xE001) &&
                full.glyphCount == 5 && noFull.isFailure && cached.glyphCount == 5 &&
                ct.plain == "[VIP] 철수 \u9c57 안녕" && ct.spans.any { it.glyphs == "\ue100" && it.font == "server:rank" } && ct.spans.first().glyphs == "\ue001"
            println("RESULT packtest ok=$ok")
        }
        "overlay" -> {
            val set = kr.jamsuham.core.pack.PackFonts.load("http://127.0.0.1:${args[1]}/overlay.zip", null, File("" + TMP + "/packcache-ov-" + System.nanoTime()), 0, CoreLog { _, m, _ -> println("LOG $m") })
            val d = set.fonts["minecraft:default"]
            println("RESULT overlay keys=${d?.keys?.map { "%04X".format(it) }} img=${d?.values?.map { it.image }?.toSet()}")
            ok = d != null && d.keys == setOf(0xE500, 0xE501) && d.values.all { it.image == "assets/minecraft/textures/font/new.png" }
        }
        "packnet" -> {
            val packs = CopyOnWriteArrayList<Pair<String, String>>()
            val got = CopyOnWriteArrayList<LogLine>()
            val r2 = object : SessionListener {
                override fun onLine(line: LogLine) { got += line }
                override fun onResourcePack(url: String, hash: String) { packs += url to hash }
            }
            val s = AfkSession(File("" + TMP + "/data"), SessionConfig("127.0.0.1:${args[1]}"), { JoinCredentials.offline("Tester") }, r2, log = CoreLog { _, _, _ -> }, dns = null)
            s.start()
            waitFor(20_000) { packs.isNotEmpty() && got.any { l -> l.text.spans.any { it.glyphs != null } } }
            val line = got.firstOrNull { l -> l.text.spans.any { it.glyphs != null } }
            val set = packs.firstOrNull()?.let { (u, h) -> kr.jamsuham.core.pack.PackFonts.load(u, h, File("" + TMP + "/packcache-net-" + System.nanoTime()), 0) }
            // 채팅의 그림 글자가 팩에서 다 찾아지는지 (앱이 그림으로 그릴 수 있는지)
            val found = line?.text?.spans?.flatMap { sp -> (sp.glyphs ?: "").codePoints().toArray().map { cp -> set?.glyph(sp.font, cp) != null } + (sp.text.codePoints().toArray().filter { it == 0x9C57 }.map { cp -> set?.glyph(sp.font, cp) != null }) }
            println("RESULT packnet packs=${packs.map { it.first }} plain='${line?.text?.plain}' glyphSpans=${line?.text?.spans?.count { it.glyphs != null }} allFound=$found")
            ok = packs.isNotEmpty() && line != null && found != null && found.isNotEmpty() && found.all { it }
            s.stop(); Thread.sleep(500)
        }
        "cloud" -> ok = cloudTest(args[1], args[2], args.getOrNull(3), args.getOrNull(4), args.getOrNull(5), args.getOrNull(6), args.getOrNull(7))
        "wire" -> ok = wireTest()
        "chatlimit" -> ok = chatLimitTest()
        "sched" -> ok = schedTest()
        "linkcrypto" -> ok = linkCryptoTest()
        "cloudnode" -> ok = cloudNodeTest(args[1], args[2], args[3])
        "linknet" -> ok = linkNetTest()
        "nodeunit" -> ok = nodeUnitTest()
        "members" -> ok = membersTest()
        "webapi" -> ok = webApiTest()
        "gamelink" -> ok = gameLinkTest()
        "applink" -> ok = appLinkTest()
        "phonelink" -> ok = phoneLinkTest()
        "chatlog" -> ok = chatLogTest()
        "mapgrid" -> ok = mapGridTest()
        "license" -> ok = licenseTest()
        "feedback" -> ok = feedbackTest()
        "feedbackapp" -> ok = feedbackAppTest()
        "demo" -> ok = demoTest()
        "blockmatch" -> ok = blockMatchTest()
        "lockkey" -> ok = lockKeyTest()
        "whisper" -> ok = whisperTest()
        "whisperline" -> ok = whisperLineTest(args[1])
        "push" -> ok = pushTest()
        "pingpong" -> ok = pingPongTest()
        "playupdate" -> ok = playUpdateTest()
        "patchnotes" -> ok = patchNotesTest()
        "errorreport" -> ok = errorReportTest()
        "hardening" -> ok = hardeningTest()
        "packlimits" -> ok = packLimitsTest()
        "packweb" -> ok = packWebTest()
        "packfix" -> ok = packFixTest()
        "glyphrun" -> ok = glyphRunTest()
        "window" -> ok = if (args.size > 1) windowFile(args[1]) else windowTest()
        "windowline" -> ok = windowLineTest(args[1])
        "shapes" -> ok = shapesTest()
        "physics" -> ok = physicsTest()
        "tape" -> ok = tapeTest()
        "tapewalk" -> ok = tapeWalkTest(args[1])
        "steps" -> ok = stepsTest(args[1])
        "near" -> ok = nearTest()
        "walktrace" -> ok = walkTrace(args[1])
        "pilot" -> ok = pilotTest(args[1], args[2], args[3])
        "knock" -> ok = knockTest(args[1])
        "sneak" -> ok = sneakTest(args[1])
        "sneakroof" -> ok = sneakRoofTest(args[1])
        "doors" -> ok = doorsTest()
        "door" -> ok = doorTest(args[1])
        "doorvia" -> ok = doorViaTest(args[1])
        "npcs" -> ok = npcsTest()
        "npc" -> ok = npcTest(args[1])
        "npcvia" -> ok = npcViaTest(args[1])
        "chatsearch" -> ok = chatSearchTest()
        "goback" -> ok = goBackTest()
        "version" -> ok = versionTest()
        "lobby" -> ok = lobbyTest(args[1].toInt(), args.getOrElse(2) { "1.21.4" })
        "kex26" -> ok = kex26Test()
        "vanilla" -> ok = vanillaTest(args[1], args.getOrElse(2) { "offline" }, args.getOrNull(3))
        "dialog" -> ok = dialogTest(args[1])
        "dialognote" -> ok = dialogNoteTest()
        "dialogclicks" -> ok = dialogClicksTest(args.getOrNull(1))
        else -> error(mode)
    }
    System.exit(if (ok) 0 else 1)
}

fun writeVar(buf: io.netty.buffer.ByteBuf, v0: Int) { var v = v0; while (true) { if (v and 0x7F.inv() == 0) { buf.writeByte(v); return }; buf.writeByte((v and 0x7F) or 0x80); v = v ushr 7 } }


/** 약관 동의 (나이는 만 19세 이상): 동의하기 전에는 로그인·me·로그아웃·탈퇴 말고는 403 terms_required 라서, 시험은 로그인 뒤 이것부터 부른다 */
fun acceptTerms(c: kr.jamsuham.core.cloud.CloudClient) {
    c.request("POST", "terms", com.google.gson.JsonObject().apply { addProperty("version", c.info().get("termsVersion").asInt); addProperty("age", "adult") })
}

/**
 * 클라우드 서버(cloud/) 시험: 앱이 쓰는 CloudClient 로 실제 서버에 붙어 본다.
 * 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 <mc포트> stay` (+ 중복 로그인 확인용 `<dupe포트> dupe`),
 * 클라우드 서버 (JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true, maxAccountsPerTarget=2)
 * 실행: harness cloud <클라우드 주소> <mc포트> [dupe포트] [walk포트] [door포트] [pack포트] [npc포트]   (walk포트 = `node server.js 1.21.4 <포트> walk`, 이동 시험 /
 * door포트 = `… door`, 조작 시험 / pack포트 = `PACK_URL=http://127.0.0.1:<팩포트>/pack.zip node server.js 1.21.4 <포트> pack` + `node pack/serve.js <팩포트> pack/pack.zip`, 칭호 그림 시험 /
 * npc포트 = `… npc`, NPC 누르기 시험)
 */
fun cloudTest(base: String, mcPort: String, dupePort: String?, walkPort: String? = null, doorPort: String? = null, packPort: String? = null, npcPort: String? = null): Boolean {
    val W = kr.jamsuham.core.cloud.Wire
    val results = ArrayList<Pair<String, Boolean>>()
    fun check(name: String, pass: Boolean) { results += name to pass; println((if (pass) "  통과  " else "  실패  ") + name) }
    fun codeOf(block: () -> Unit): String? = try { block(); null } catch (e: kr.jamsuham.core.cloud.CloudException) { e.code }

    class Seen : kr.jamsuham.core.cloud.CloudStream.Listener {
        val events = CopyOnWriteArrayList<Pair<String, com.google.gson.JsonObject>>()
        @Volatile var lastSeq = 0L
        @Volatile var authLost = false
        @Volatile var connected = false
        override fun onConnection(connected: Boolean, error: String?) { this.connected = connected }
        override fun onEvent(type: String, data: com.google.gson.JsonObject, id: Long?) { events += type to data; if (id != null) lastSeq = id }
        override fun onAuthLost() { authLost = true }
        fun states(sid: String) = events.filter { it.first == "status" && it.second.get("sid")?.asString == sid }.map { W.parseStatus(it.second.getAsJsonObject("status")).state }
        fun lines(sid: String) = events.filter { it.first == "line" && it.second.get("sid")?.asString == sid }.map { W.parseLine(it.second).second.text.plain }
        fun presence(): List<kr.jamsuham.core.cloud.CloudClient.Holder> = events.lastOrNull { it.first == "presence" || it.first == "hello" }?.let { kr.jamsuham.core.cloud.CloudClient.parseHolders(it.second) } ?: emptyList()
    }

    val address = "127.0.0.1:$mcPort"
    // 주소 정리 규칙
    check("https 가 아닌 공개 주소는 거절", try { kr.jamsuham.core.cloud.CloudClient("http://example.com"); false } catch (_: IllegalArgumentException) { true })
    check("주소 키: 대소문자·기본 포트 무시", W.addressKey("Play.Example.KR:25565") == "play.example.kr")

    val app = kr.jamsuham.core.cloud.CloudClient(base)
    check("서버 확인(info)", app.info().get("api").asInt == W.API)
    check("로그인 전에는 거절(401)", codeOf { app.me() } == "login_required")
    val login = app.loginDev("Tester", "시험폰")
    check("시험 로그인 → 토큰", login.token.length > 30 && login.account.get("name").asString == "Tester")
    check("약관 동의 전 실시간 연결 거절(403)", codeOf { app.stream(null, {}, { true }) { _, _, _ -> } } == "terms_required")
    acceptTerms(app)
    check("me 에 member·accounts", app.me().let { it.getAsJsonObject("member")?.get("id")?.asString?.isNotEmpty() == true && it.getAsJsonArray("accounts")?.size() == 1 })

    val seen = Seen()
    val stream = kr.jamsuham.core.cloud.CloudStream(app, { seen.lastSeq.takeIf { it > 0 } }, seen)
    stream.start()
    check("실시간 연결: hello 수신", waitFor(5000) { seen.events.any { it.first == "hello" } })
    check("hello 에 member", seen.events.firstOrNull { it.first == "hello" }?.second?.has("member") == true)

    val entry = kr.jamsuham.core.cloud.CloudEntry(id = "h1", name = "하네스 서버", address = address, joinCommands = listOf("/잠수"))
    app.putEntry(entry)
    check("서버 올리기 → entry 이벤트", waitFor(3000) { seen.events.any { it.first == "entry" && W.parseEntry(it.second.getAsJsonObject("session").getAsJsonObject("entry")) == entry } })

    app.start("h1")
    check("클라우드 시작 → ONLINE", waitFor(20000) { SessionState.ONLINE in seen.states("h1") })
    check("채팅 줄 수신", waitFor(5000) { seen.lines("h1").any { it.contains("반가워요") } })
    check("목록에 cloud 표시", waitFor(3000) { seen.presence().any { it.holder == "cloud" && it.sid == "h1" } })
    check("같은 주소의 다른 서버는 차단(in_use/cloud)", run {
        app.putEntry(entry.copy(id = "h1b", name = "같은 주소"))
        val c = codeOf { app.start("h1b") }
        app.deleteEntry("h1b")
        c == "in_use"
    })
    check("채팅 보내기", codeOf { app.chat("h1", "하네스에서 보낸 채팅") } == null)
    check("메뉴 수신", waitFor(5000) { seen.events.any { it.first == "menu" && W.parseMenu(it.second.get("menu"))?.title?.plain == "리소스팩 적용" } })
    check("메뉴 클릭", codeOf { app.menuClick("h1", 13) } == null && waitFor(5000) { seen.events.last { it.first == "menu" }.second.get("menu").isJsonNull })
    check("자동완성", app.suggest("h1", "/s")?.matches == listOf("spawn", "server"))
    check("접속자 수신", waitFor(5000) { seen.events.any { it.first == "players" && W.parsePlayers(it.second.getAsJsonObject("players")).players.size == 2 } })

    // 다른 기기(웹)에서 같은 계정으로 들어오면 같은 상태가 보여야 한다. 끊겼다 붙으면 놓친 줄만 이어 받아야 한다
    val web = kr.jamsuham.core.cloud.CloudClient(base)
    web.loginDev("Tester", "다른기기")  // 같은 회원이라 약관을 다시 묻지 않는다
    val seen2 = Seen()
    val seqBefore = seen.lastSeq
    val t2 = Thread { try { web.stream(seqBefore - 1, {}, { true }) { t, d, id -> seen2.onEvent(t, d, id) } } catch (_: Exception) {} }.apply { isDaemon = true; start() }
    check("다른 기기: hello 에 ONLINE 세션", waitFor(5000) { seen2.events.firstOrNull { it.first == "hello" }?.second?.getAsJsonArray("sessions")?.any { W.parseStatus(it.asJsonObject.getAsJsonObject("status")).state == SessionState.ONLINE } == true })
    check("다른 기기: since 뒤의 줄만 이어 받음", waitFor(3000) { seen2.events.any { it.first == "ready" } } && seen2.events.count { it.first == "line" } == 1)
    web.closeStream(); t2.join(2000)

    // 같은 서버 자리 수는 회원마다 (maxAccountsPerTarget=2, 3.6.4): 다른 회원은 셋째여도 시작 — 예전에는 클라우드 전체로 세어 셋째가 막혔다.
    // 한 회원 안의 수·targetLimits 전체 상한은 harness nodeunit (가짜 실행기)
    val b = kr.jamsuham.core.cloud.CloudClient(base).also { it.loginDev("Tester_B", "B"); acceptTerms(it) }
    val c = kr.jamsuham.core.cloud.CloudClient(base).also { it.loginDev("Tester_C", "C"); acceptTerms(it) }
    b.putEntry(entry); c.putEntry(entry)
    val bStart = codeOf { b.start("h1") }
    val cStart = codeOf { c.start("h1") }
    println("        → B: $bStart / C: $cStart")
    check("서버별 계정 수는 회원마다: 다른 회원은 둘째·셋째도 시작", bStart == null && cStart == null)
    b.stop("h1"); c.stop("h1"); b.request("DELETE", "account"); c.request("DELETE", "account")

    // 다른 클라이언트(PC 게임)가 들어와 밀려난 경우 → 표시 + 다시 시작할 때 확인
    if (dupePort != null) {
        val d = kr.jamsuham.core.cloud.CloudEntry(id = "h2", name = "중복 로그인 서버", address = "127.0.0.1:$dupePort", walkOnJoin = false)
        app.putEntry(d)
        app.start("h2")
        check("중복 로그인 킥 → 멈춤", waitFor(25000) { seen.states("h2").let { SessionState.ONLINE in it && it.last() == SessionState.STOPPED } })
        check("목록에 other(PC 게임 등) 표시", waitFor(3000) { seen.presence().any { it.holder == "other" && it.sid == "h2" } })
        var other: kr.jamsuham.core.cloud.CloudException? = null
        try { app.start("h2") } catch (e: kr.jamsuham.core.cloud.CloudException) { other = e }
        println("        → ${other?.message}")
        check("다시 시작하면 확인 요청(in_use/other, canForce)", other?.code == "in_use" && other?.data?.get("holder")?.asString == "other" && other?.data?.get("canForce")?.asBoolean == true)
        check("확인하고 시작(force)", codeOf { app.start("h2", force = true) } == null)
        app.stop("h2")
    }

    // 이동: 평평한 땅만 있는 시험 서버에서 동쪽으로 걷고, 입력을 끊으면 스스로 멈추는지
    if (walkPort != null) {
        val w = kr.jamsuham.core.cloud.CloudEntry(id = "h3", name = "걷기 서버", address = "127.0.0.1:$walkPort", walkOnJoin = false)
        app.putEntry(w)
        app.start("h3")
        fun pos() = seen.events.lastOrNull { it.first == "pos" && it.second.get("sid")?.asString == "h3" }?.let { W.parsePos(it.second.get("pos")) }
        check("걷기 서버 접속 + 위치 수신", waitFor(25000) { pos() != null })
        // 지도 (3.4.0): walk 장면 = 청크 x·z −2~2(블록 −32~47), y 63 까지 돌
        val stonePlain = kr.jamsuham.core.world.BlockColors.of(1) and 0xFFFFFF
        fun mapView(r: Int, k: String? = null) = app.request("POST", "servers/h3/map", com.google.gson.JsonObject().apply { addProperty("r", r); k?.let { addProperty("k", it) } })
            .get("view")?.let { it as? com.google.gson.JsonObject }?.let { kr.jamsuham.core.cloud.MapView.parse(it) }
        fun cellAt(v: kr.jamsuham.core.cloud.MapView?, x: Int, z: Int): Pair<Int, Int>? {
            val g = v?.grid ?: return null
            if (x - g.x0 !in 0 until g.size || z - g.z0 !in 0 until g.size) return null
            val i = ((z - g.z0) * g.size + (x - g.x0)) * 4
            return (((g.cells[i].toInt() and 0xFF) shl 16) or ((g.cells[i + 1].toInt() and 0xFF) shl 8) or (g.cells[i + 2].toInt() and 0xFF)) to g.cells[i + 3].toInt()
        }
        val m40 = mapView(40)
        val mbx = Math.floor(m40?.x ?: 0.0).toInt()
        val mbz = Math.floor(m40?.z ?: 0.0).toInt()
        val m60 = mapView(60)
        println("        → 지도 r40 size=${m40?.grid?.size} 가운데 ${cellAt(m40, mbx, mbz)} x−30 ${cellAt(m40, -30, mbz)} / r60 x−50 ${cellAt(m60, -50, mbz)}")
        check("지도: walk 장면 → 격자 2r+1, 가운데 칸 돌 색·dy −1, 청크 밖은 빈칸",
            m40?.grid?.size == 81 && cellAt(m40, mbx, mbz) == (stonePlain to -1) && cellAt(m40, -30, mbz) == (stonePlain to -1) && cellAt(m60, -50, mbz) == (0 to -128))
        val mapAgain = mapView(40, m40?.key)
        check("지도: 같은 k 로 다시 물으면 격자 없이 위치만", mapAgain != null && mapAgain.grid == null && mapAgain.key == m40?.key)
        val x0 = pos()?.x ?: 0.0
        val z0 = pos()?.z ?: 0.0
        // 1.6초 동안 동쪽(+X)으로: 누르고 있는 것처럼 0.4초마다 다시 보낸다
        var sendErr: String? = null
        repeat(4) { sendErr = sendErr ?: codeOf { app.move("h3", 1f, 0f) }; Thread.sleep(400) }
        val x1 = pos()?.x ?: 0.0
        println("        → x ${"%.1f".format(x0)} → ${"%.1f".format(x1)} (z ${"%.1f".format(z0)} → ${"%.1f".format(pos()?.z ?: 0.0)})")
        check("동쪽으로 걸음 (x 가 4칸 이상 늘고 z 는 그대로)", sendErr == null && x1 - x0 > 4.0 && Math.abs((pos()?.z ?: 0.0) - z0) < 0.3)
        // 손 뗌을 보내지 않고 그냥 둔다 → 1.5초 뒤 스스로 멈춰야 한다
        Thread.sleep(2500)
        val x2 = pos()?.x ?: 0.0
        Thread.sleep(1500)
        val x3 = pos()?.x ?: 0.0
        println("        → 입력이 끊긴 뒤 x ${"%.1f".format(x2)} → ${"%.1f".format(x3)}")
        check("입력이 끊기면 스스로 멈춤", x2 == x3 && x2 - x1 < 9.0)
        // 북서쪽으로 걷다가 멈춤을 보내면 바로 멈춤
        app.move("h3", -1f, -1f); Thread.sleep(400); app.move("h3", -1f, -1f); Thread.sleep(400)
        app.move("h3", 0f, 0f)
        Thread.sleep(700)
        val p4 = pos(); Thread.sleep(800); val p5 = pos()
        check("대각선 이동 뒤 멈춤 명령 → 멈춤", p4 != null && p4 == p5 && p4.x < x3 - 1.0 && p4.z < z0 - 1.0)
        check("범위를 벗어난 값·숫자가 아닌 값도 받아 줌(잘라서)", codeOf { app.request("POST", "servers/h3/move", com.google.gson.JsonParser.parseString("""{"east":999,"south":"x","jump":"y"}""").asJsonObject) } == null && run { app.move("h3", 0f, 0f); true })
        appWalkTest(app, "h3", { seen.events }, ::pos, ::check)
        app.stop("h3")
        check("끊은 서버에서는 이동 거절", waitFor(8000) { seen.states("h3").lastOrNull() == SessionState.STOPPED } && codeOf { app.move("h3", 1f, 0f) } == "not_sent")
    }

    // 조작 (3.1.0): 문 장면(tools/test-server/door.js) — 손이 닿는 문, 문 누르기(1.5초 확인), 웅크리기 유지·풀림, 버리기·잠금·사용
    if (doorPort != null) {
        app.putEntry(kr.jamsuham.core.cloud.CloudEntry(id = "h4", name = "문 서버", address = "127.0.0.1:$doorPort", walkOnJoin = false))
        app.start("h4")
        fun aim() = seen.events.lastOrNull { it.first == "door" && it.second.get("sid")?.asString == "h4" }?.second?.get("door")?.takeIf { it.isJsonPrimitive }?.asString
        fun saw(text: String, from: Int) = seen.lines("h4").drop(from).any { it.contains(text) }
        fun body(json: String) = com.google.gson.JsonParser.parseString(json).asJsonObject
        check("문 서버 접속 + 손이 닿는 문 소식 = 나무 문 열기", waitFor(25000) { aim() == "open" })
        val n0 = seen.lines("h4").size
        val r1 = app.request("POST", "servers/h4/door", com.google.gson.JsonObject())
        check("문 누르기 → SENT·확인 없음, 서버가 USE 와 DOOR open 을 받음", r1.get("result")?.asString == "SENT" && r1.get("check") == null &&
            waitFor(3000) { saw("USE ", n0) && saw("DOOR open", n0) })
        check("열린 뒤 손이 닿는 문 소식 = 문 닫기", waitFor(3000) { aim() == "close" })
        app.chat("h4", "tp iron")
        check("철문 앞 → 철문 열기", waitFor(5000) { aim() == "ironOpen" })
        val r2 = app.request("POST", "servers/h4/door", com.google.gson.JsonObject())
        println("        → 철문: ${r2}")
        check("철문 누르기 → SENT, 1.5초 뒤 확인 not_opened·철문", r2.get("result")?.asString == "SENT" && r2.get("check")?.asString == "not_opened" && r2.get("iron")?.asBoolean == true)
        val n1 = seen.lines("h4").size
        app.request("POST", "servers/h4/move", body("""{"east":0,"south":0,"sneak":true}"""))
        check("웅크리기 한 번 → 서버가 SNEAK on", waitFor(3000) { saw("SNEAK on", n1) })
        check("다시 보내지 않으면 스스로 풂 → SNEAK off", waitFor(4000) { saw("SNEAK off", n1) })
        // 앱의 지도 화면으로 (CloudWalk): 서서 웅크리기는 켜 둔 동안 계속, 끄면 바로
        val screen = WalkScreen(app, "h4", { seen.events }, { null })
        val nw = seen.lines("h4").size
        screen.walk.press(0, 0, kr.jamsuham.core.cloud.CloudWalk.SNEAK)
        screen.run(2600)
        check("앱: 웅크리기를 켜 둔 동안(2.6초) 계속 웅크림", saw("SNEAK on", nw) && !saw("SNEAK off", nw))
        screen.walk.press(0, 0, 0)
        screen.run(700)
        check("앱: 웅크리기를 끄면 바로 풀림", saw("SNEAK off", nw))
        val n2 = seen.lines("h4").size
        app.request("POST", "servers/h4/inventory/drop", body("""{"slot":36,"item":"minecraft:stone"}"""))
        check("버리기 → 창 0 THROW 클릭", waitFor(3000) { saw("CLICK window=0 slot=36 button=0 mode=4", n2) })
        app.request("POST", "servers/h4/inventory/lock", body("""{"slot":36,"item":"minecraft:stone","on":true}"""))
        check("잠근 아이템 버리기 → 409 locked", codeOf { app.request("POST", "servers/h4/inventory/drop", body("""{"slot":36,"item":"minecraft:stone"}""")) } == "locked")
        check("화면이 본 것과 다른 아이템 → 409 changed", codeOf { app.request("POST", "servers/h4/inventory/use", body("""{"slot":37,"item":"minecraft:stone"}""")) } == "changed")
        val n3 = seen.lines("h4").size
        app.request("POST", "servers/h4/inventory/use", body("""{"slot":37,"item":"minecraft:dirt"}"""))
        check("사용 → 핫바 1 을 듦 (HELD 1)", waitFor(3000) { saw("HELD 1", n3) })
        app.stop("h4")
        waitFor(8000) { seen.states("h4").lastOrNull() == SessionState.STOPPED }
    }

    // NPC (3.14.0): npc 장면(tools/test-server/npc.js) — 누를 것 소식, 지도의 NPC, 누르기
    if (npcPort != null) {
        app.putEntry(kr.jamsuham.core.cloud.CloudEntry(id = "h6", name = "NPC 서버", address = "127.0.0.1:$npcPort", walkOnJoin = false))
        app.start("h6")
        fun aim() = seen.events.lastOrNull { it.first == "npc" && it.second.get("sid")?.asString == "h6" }?.second?.get("npc")?.let { kr.jamsuham.core.cloud.npcRef(it) }
        fun saw(text: String, from: Int) = seen.lines("h6").drop(from).any { it.contains(text) }
        check("NPC 서버 접속", waitFor(25000) { saw("READY", 0) })
        app.chat("h6", "put villager 101 9.5 64 6.5 상점")
        check("누를 NPC 소식 = 앞에 선 주민", waitFor(5000) { aim() == kr.jamsuham.core.cloud.NpcRef(101, "상점") })
        val view = app.map("h6", 20, null, null)
        check("지도에 NPC 의 이름·자리와 누를 것", view?.npcs?.map { listOf(it.id, it.name, it.x, it.z) } == listOf(listOf(101, "상점", 9.5, 6.5)) && view.npc == 101)
        val n = seen.lines("h6").size
        val pressed = app.npc("h6", 101, null)
        check("NPC 누르기 → $pressed, 서버가 우클릭(AT·USE)을 받음", pressed == "SENT" && waitFor(3000) { saw("AT 101 ", n) && saw("USE 101 ", n) })
        val n2 = seen.lines("h6").size
        check("누른 차례가 이미 끝난 녹음이면 바로 누름", app.npc("h6", 101, kr.jamsuham.core.cloud.TapeSpot("gone-1", 3)) == "SENT" && waitFor(3000) { saw("USE 101 ", n2) })
        app.chat("h6", "gone 101")
        check("사라지면 누를 것 없음 → NO_NPC", waitFor(3000) { aim() == null } && app.npc("h6", 101, null) == "NO_NPC" && app.map("h6", 20, null, null)?.npcs?.isEmpty() == true)
        app.stop("h6")
        waitFor(8000) { seen.states("h6").lastOrNull() == SessionState.STOPPED }
    }

    // 칭호 그림 (3.5.0): pack 장면 — 본 서버가 리소스팩을 받아 그림 글자 표·그림을 내주는지 (시험 팩 = 기본 글꼴 U+E001·鱗, server:rank U+E100 + 참조)
    if (packPort != null) {
        app.putEntry(kr.jamsuham.core.cloud.CloudEntry(id = "h5", name = "팩 서버", address = "127.0.0.1:$packPort", walkOnJoin = false))
        app.start("h5")
        fun packNow() = seen.events.lastOrNull { it.first == "pack" && it.second.get("sid")?.asString == "h5" }
            ?.second?.getAsJsonArray("packs")?.firstOrNull()?.asJsonObject
        val ready = waitFor(30000) { packNow()?.get("state")?.asString == "ready" }
        val pk = packNow()
        println("        → 팩: $pk")
        check("팩 서버 접속 → pack 소식 ready·그림 글자 5개·글꼴 2개", ready && pk?.get("glyphs")?.asInt == 5 && pk.get("fonts")?.asInt == 2 && (pk.get("gen")?.asLong ?: 0) > 0)
        val http = java.net.http.HttpClient.newHttpClient()
        fun get(path: String) = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("${base.trimEnd('/')}/api/$path"))
            .header("Authorization", "Bearer ${app.token}").GET().build(), java.net.http.HttpResponse.BodyHandlers.ofByteArray())
        val pid = pk?.get("id")?.asString
        val gen = pk?.get("gen")?.asLong
        val table = try {
            val r = get("pack/$pid/fonts?g=$gen")
            if (r.statusCode() == 200) com.google.gson.JsonParser.parseString(r.body().toString(Charsets.UTF_8)).asJsonObject else null
        } catch (e: Exception) { null }
        fun cps(font: String) = table?.getAsJsonObject("fonts")?.getAsJsonArray(font)?.map { it.asJsonArray[0].asInt }?.toSet() ?: emptySet()
        println("        → 표: 기본 글꼴 ${cps("minecraft:default").map { "%04X".format(it) }} · server:rank ${cps("server:rank").map { "%04X".format(it) }}")
        check("표: 기본 글꼴에 U+E001·鱗, server:rank 에 U+E100", cps("minecraft:default").containsAll(listOf(0xE001, 0x9C57)) && 0xE100 in cps("server:rank"))
        val img = try { get("pack/$pid/img/0?g=$gen") } catch (e: Exception) { null }
        check("그림 img/0 → PNG", img?.statusCode() == 200 && img.headers().firstValue("Content-Type").orElse(null) == "image/png" &&
            img.body().take(4).map { it.toInt() and 0xFF } == listOf(0x89, 0x50, 0x4E, 0x47))
        check("SYSTEM 줄: 리소스팩 그림 글자 5개를 불러왔습니다", waitFor(3000) { seen.lines("h5").any { it == "리소스팩 그림 글자 5개를 불러왔습니다" } })
        app.stop("h5")
        waitFor(8000) { seen.states("h5").lastOrNull() == SessionState.STOPPED }
    }

    app.stop("h1")
    check("끊기 → STOPPED", waitFor(8000) { seen.states("h1").lastOrNull() == SessionState.STOPPED })
    check("끊은 뒤 목록에서 cloud 빠짐", waitFor(3000) { seen.presence().none { it.holder == "cloud" && it.sid == "h1" } })
    check("꺼진 서버에 채팅 → 거절", codeOf { app.chat("h1", "안 가야 함") } == "not_sent")

    app.request("DELETE", "account")
    check("연결 해제 → bye 받고 로그인 풀림", waitFor(5000) { seen.events.any { it.first == "bye" } } && codeOf { app.me() } == "login_required")
    check("연결 해제 뒤 실시간 연결은 다시 붙지 않음", waitFor(20000) { seen.authLost })
    stream.stop()

    val failed = results.filter { !it.second }
    println("RESULT cloud ${results.size - failed.size}/${results.size}" + if (failed.isEmpty()) "" else " 실패: ${failed.map { it.first }}")
    return failed.isEmpty()
}


/** 클라우드와 주고받는 JSON(Wire)이 만들었다 읽어도 같은 값으로 돌아오는지 (서버 없이 확인) */
fun wireTest(): Boolean {
    val W = kr.jamsuham.core.cloud.Wire
    val T = kr.jamsuham.core.text.ChatText
    val text = kr.jamsuham.core.text.ChatText(listOf(
        kr.jamsuham.core.text.ChatSpan("[수락]", 0x55FF55, bold = true, click = kr.jamsuham.core.text.ChatClick(kr.jamsuham.core.text.ChatClick.Action.RUN_COMMAND, "/tpaccept"), hover = "눌러서 수락"),
        kr.jamsuham.core.text.ChatSpan(" 한글 \"따옴표\" \\ 줄\n바꿈 ", italic = true),
        kr.jamsuham.core.text.ChatSpan("", glyphs = "\uE001\uF80C", font = "server:rank"),
        kr.jamsuham.core.text.ChatSpan("https://example.com/a?b=1", 0x5555FF, click = kr.jamsuham.core.text.ChatClick(kr.jamsuham.core.text.ChatClick.Action.OPEN_URL, "https://example.com/a?b=1")),
    ))
    val checks = ArrayList<Pair<String, Boolean>>()
    checks += "글자" to (W.parseText(W.text(text)) == text)
    val line = LogLine(1795737160465, LogLine.Kind.ERROR, text)
    checks += "줄" to (W.parseLine(W.line(line, 42)) == (42L to line))
    val st = SessionStatus(SessionState.WAITING_RECONNECT, "30초 뒤 다시 접속합니다", "1.21.4", null, 1795737190465, 3, 7200000)
    checks += "상태" to (W.parseStatus(W.status(st)) == st)
    checks += "상태(온라인)" to (SessionStatus(SessionState.ONLINE, "접속 중", "1.8.9", 5L).let { W.parseStatus(W.status(it)) == it })
    val players = PlayerList(listOf(
        PlayerInfo(java.util.UUID.randomUUID(), "Jamsu_Kim", text, 120, 0, "http://textures.minecraft.net/texture/abc123", 0),
        PlayerInfo(java.util.UUID.randomUUID(), "Notch", null, 42, 1, null, 1),
    ), T.of("머리말", 0xFFAA00), T.of("꼬리말"))
    checks += "접속자" to (W.parsePlayers(W.players(players)) == players)
    checks += "접속자(빈 목록)" to (W.parsePlayers(W.players(PlayerList.EMPTY)) == PlayerList.EMPTY)
    val vitals = Vitals(31.5f, 40f, 4f, 17, 2.5f)
    checks += "체력" to (W.parseVitals(W.vitals(vitals)) == vitals && W.parseVitals(W.vitals(null)) == null)
    val items = listOf(MenuItem(13, "minecraft:lime_concrete", 2, text, listOf(T.of("설명 1"), text)), MenuItem(40, "minecraft:stick", 1, T.of("막대기"), emptyList()))
    val menu = Menu(7, T.of("리소스팩 적용", 0x00AA00), 27, items)
    checks += "메뉴" to (W.parseMenu(W.menu(menu)) == menu && W.parseMenu(W.menu(null)) == null)
    val inv = Inventory(items, 3)
    checks += "인벤토리" to (W.parseInventory(W.inventory(inv)) == inv)
    val death = DeathInfo(1795737160465, "좀비", "공격당함", null, "Tester이(가) 좀비에게 살해당했습니다")
    checks += "사망" to (W.parseDeath(W.death(death)) == death && W.parseDeath(W.death(null)) == null)
    val entry = kr.jamsuham.core.cloud.CloudEntry("abc-123_X", "내 서버", "play.example.kr", "1.20.4", listOf("/잠수", "/server afk"), 5, 2, false, true, listOf("리소스팩 > 적용", "* > #13"), false)
    checks += "서버 설정" to (W.parseEntry(W.entry(entry)) == entry)
    // 사용자가 보낸 엉터리 값: 길이·개수를 자르고, id 가 이상하면 거절
    val bad = com.google.gson.JsonParser.parseString("""{"id":"../../etc","address":"x"}""").asJsonObject
    checks += "이상한 id 거절" to (W.parseEntry(bad) == null)
    val big = com.google.gson.JsonObject().apply {
        addProperty("id", "ok"); addProperty("name", "가".repeat(500)); addProperty("address", "a".repeat(900)); addProperty("joinDelaySec", 99999)
        add("joinCommands", com.google.gson.JsonArray().apply { repeat(50) { add("/명령어$it") } })
    }
    val cut = W.parseEntry(big)
    checks += "길이·개수 자르기" to (cut != null && cut.name.length == 60 && cut.address.length == 255 && cut.joinDelaySec == 120 && cut.joinCommands.size == 10)
    // 틀린 모양이 와도 예외 없이 기본값
    val junk = com.google.gson.JsonParser.parseString("""{"state":123,"spans":"x","players":{"players":[1,"a",{"u":"not-a-uuid"}]},"kind":"??"}""").asJsonObject
    checks += "틀린 모양에도 안 죽음" to (try {
        W.parseStatus(junk).state == SessionState.IDLE && W.parseLine(junk).second.text.spans.isEmpty() && W.parsePlayers(junk.getAsJsonObject("players")).players.isEmpty()
    } catch (t: Throwable) { false })
    checks += "주소 키" to (W.addressKey(" Play.Example.KR:25565 ") == "play.example.kr" && W.addressKey("mc.example.com.") == "mc.example.com" && W.addressKey("a.b:25566") == "a.b:25566")
    for ((name, pass) in checks) println((if (pass) "  통과  " else "  실패  ") + name)
    val failed = checks.filter { !it.second }
    println("RESULT wire ${checks.size - failed.size}/${checks.size}")
    return failed.isEmpty()
}


/** 서버가 보낸 악의적인 채팅(겹겹이 쌓은 번역 글, 조각 수십만 개)에도 해석이 금방 끝나는지, 보통 채팅은 그대로인지 */
fun chatLimitTest(): Boolean {
    val T = kr.jamsuham.core.text.ChatText
    val checks = ArrayList<Pair<String, Boolean>>()
    fun timed(block: () -> Unit): Long { val t = System.currentTimeMillis(); block(); return System.currentTimeMillis() - t }

    // 1) 번역 글을 12단으로 쌓고 단마다 인자를 8번씩 쓴다 → 한도가 없으면 8^12 번 풀어야 한다
    var bomb = "\"x\""
    repeat(12) { bomb = """{"translate":"%1${'$'}s%1${'$'}s%1${'$'}s%1${'$'}s%1${'$'}s%1${'$'}s%1${'$'}s%1${'$'}s","with":[$bomb]}""" }
    var out1: kr.jamsuham.core.text.ChatText? = null
    val t1 = timed { out1 = T.fromJson(bomb) }
    println("        겹친 번역 글 ${bomb.length}바이트 → ${t1}ms, ${out1!!.plain.length}글자")
    checks += "겹친 번역 글이 1초 안에 끝남" to (t1 < 1000 && out1!!.plain.length <= 70_000)

    // 2) 조각 20만 개짜리 한 줄
    val flat = buildString { append("{\"text\":\"\",\"extra\":["); repeat(200_000) { if (it > 0) append(','); append("{\"text\":\"ab\"}") }; append("]}") }
    var out2: kr.jamsuham.core.text.ChatText? = null
    val t2 = timed { out2 = T.fromJson(flat) }
    println("        조각 20만 개 ${flat.length / 1000}KB → ${t2}ms, 조각 ${out2!!.spans.size}개, ${out2!!.plain.length}글자")
    checks += "조각 20만 개가 2초 안에 끝나고 잘림" to (t2 < 2000 && out2!!.plain.length <= 70_000 && out2!!.spans.size == 1)

    // 3) 같은 모양 조각 8천 개 (한도 안): 하나로 이어 붙고, 느려지지 않는지
    val many = buildString { append("["); append("\"\""); repeat(8_000) { append(",{\"text\":\"가나\"}") }; append("]") }
    var out3: kr.jamsuham.core.text.ChatText? = null
    val t3 = timed { out3 = T.fromJson(many) }
    println("        조각 8천 개 → ${t3}ms, 조각 ${out3!!.spans.size}개, ${out3!!.plain.length}글자")
    checks += "조각 8천 개 이어 붙이기" to (t3 < 1500 && out3!!.spans.size == 1 && out3!!.plain.length == 16_000)

    // 4) 깊이 200단 extra
    var deep = "{\"text\":\"끝\"}"
    repeat(200) { deep = "{\"text\":\"a\",\"extra\":[$deep]}" }
    val out4 = T.fromJson(deep)
    println("        200단 겹친 글 → ${out4.plain.length}글자 '${out4.plain.take(12)}…'")
    checks += "해석 못 하는 큰 JSON 은 짧게만 보여 줌" to (out4.plain.length <= 400)
    var deep2 = "{\"text\":\"끝\"}"
    repeat(100) { deep2 = "{\"text\":\"a\",\"extra\":[$deep2]}" }
    val out4b = T.fromJson(deep2)
    println("        100단 겹친 글 → ${out4b.plain.length}글자")
    checks += "깊게 겹친 글은 한도(48단)에서 자름" to (out4b.plain.all { it == 'a' } && out4b.plain.length in 40..50)

    // 5) 설명 글 속에 또 설명 글… (겹친 hover)
    var hov = "\"h\""
    repeat(12) { hov = """{"text":"t","hoverEvent":{"action":"show_text","contents":[$hov,$hov]}}""" }
    val t5 = timed { T.fromJson(hov) }
    checks += "겹친 설명 글이 1초 안에 끝남" to (t5 < 1000)

    // 6) 보통 채팅은 그대로
    val normal = T.fromJson("""{"text":"","extra":[{"text":"[","color":"gray"},{"text":"VIP","color":"gold","bold":true},{"text":"] ","color":"gray"},{"text":"Steve","color":"white"},{"text":": 안녕 ","color":"white"},{"text":"https://example.com","color":"white"}]}""")
    println("        보통 채팅: " + normal.spans.joinToString(" | ") { it.text + (if (it.click != null) "(링크)" else "") })
    checks += "보통 채팅 그대로" to (normal.plain == "[VIP] Steve: 안녕 https://example.com" && normal.spans.size == 5 &&
        normal.spans[1].let { it.text == "VIP" && it.bold && it.color == 0xFFAA00 } && normal.spans[3].text == "Steve: 안녕 " && normal.spans[4].click?.value == "https://example.com")
    val tr = T.fromJson("""{"translate":"chat.type.text","with":[{"text":"Alex","color":"aqua"},"반가워요"]}""")
    checks += "번역 글 그대로" to (tr.plain == "<Alex> 반가워요" && tr.spans.any { it.text == "Alex" && it.color == 0x55FFFF })
    val glyph = T.fromJson("""{"text":"","extra":[{"text":"\uE001","font":"server:rank"},{"text":" 닉네임"}]}""")
    checks += "그림 글자 조각은 합치지 않음" to (glyph.spans.size == 2 && glyph.spans[0].glyphs == "\uE001" && glyph.spans[0].text.isEmpty() && glyph.spans[1].text == " 닉네임")
    val legacy = T.fromLegacy("§a초록 §l굵게§r 보통")
    checks += "§ 색 코드 그대로" to (legacy.plain == "초록 굵게 보통" && legacy.spans.size == 3 && legacy.spans[1].bold)

    for ((name, pass) in checks) println((if (pass) "  통과  " else "  실패  ") + name)
    val failed = checks.filter { !it.second }
    println("RESULT chatlimit ${checks.size - failed.size}/${checks.size}")
    return failed.isEmpty()
}
