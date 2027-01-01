import com.viaversion.viabackwards.ViaBackwards
import com.viaversion.viaversion.api.Via
import com.viaversion.viaversion.api.type.Types
import com.viaversion.viaversion.api.type.types.LongArrayType
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ConnectionOptionsProvider
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.KeyExchangeProvider
import io.netty.buffer.Unpooled
import kr.jamsuham.compat.X25519
import kr.jamsuham.core.AfkSession
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.LogLine
import kr.jamsuham.core.SessionConfig
import kr.jamsuham.core.SessionListener
import kr.jamsuham.core.SessionState
import kr.jamsuham.core.SessionStatus
import kr.jamsuham.core.via.ViaSetup
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.Doors
import java.io.File
import java.lang.reflect.Modifier
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLClassLoader
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.NamedParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.security.spec.XECPrivateKeySpec
import java.security.spec.XECPublicKeySpec
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.KeyAgreement

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/** 자바의 XDH(PC 에만 있음)로 X25519(k, u) — 우리 계산과 견주는 기준 */
private fun jdkX25519(k: ByteArray, u: ByteArray): ByteArray {
    val kf = KeyFactory.getInstance("XDH")
    val priv = kf.generatePrivate(XECPrivateKeySpec(NamedParameterSpec.X25519, k))
    val uu = u.clone().also { it[31] = (it[31].toInt() and 0x7f).toByte() }
    val pub = kf.generatePublic(XECPublicKeySpec(NamedParameterSpec.X25519, BigInteger(1, uu.reversedArray())))
    val ka = KeyAgreement.getInstance("XDH")
    ka.init(priv)
    ka.doPhase(pub, true)
    return ka.generateSecret()
}

/** 우리 키 쌍과 같은 값의 자바 XDH 키 쌍 (원본 SessionKeys26_4 에 넣을 것) */
private fun jdkPair(p: KeyPair): KeyPair {
    val kf = KeyFactory.getInstance("XDH")
    return KeyPair(kf.generatePublic(X509EncodedKeySpec(p.public.encoded)), kf.generatePrivate(PKCS8EncodedKeySpec(p.private.encoded)))
}

/** 클래스·멤버의 JVM 설명자 (via-replaced.txt 와 같은 모양) */
private fun desc(c: Class<*>): String = when {
    c == Void.TYPE -> "V"
    c == java.lang.Boolean.TYPE -> "Z"
    c == java.lang.Byte.TYPE -> "B"
    c == java.lang.Character.TYPE -> "C"
    c == java.lang.Short.TYPE -> "S"
    c == java.lang.Integer.TYPE -> "I"
    c == java.lang.Long.TYPE -> "J"
    c == java.lang.Float.TYPE -> "F"
    c == java.lang.Double.TYPE -> "D"
    c.isArray -> "[" + desc(c.componentType)
    else -> "L" + c.name.replace('.', '/') + ";"
}

private fun membersOf(c: Class<*>): Set<String> {
    val out = HashSet<String>()
    fun visible(m: Int) = Modifier.isPublic(m) || Modifier.isProtected(m)
    fun st(m: Int) = if (Modifier.isStatic(m)) "static " else ""
    c.declaredFields.filter { visible(it.modifiers) && !it.isSynthetic }.forEach { out += "F ${st(it.modifiers)}${it.name}:${desc(it.type)}" }
    c.declaredMethods.filter { visible(it.modifiers) && !it.isSynthetic && !it.isBridge }.forEach {
        out += "M ${st(it.modifiers)}${it.name}(${it.parameterTypes.joinToString("") { p -> desc(p) }})${desc(it.returnType)}"
    }
    c.declaredConstructors.filter { visible(it.modifiers) && !it.isSynthetic }.forEach {
        out += "M <init>(${it.parameterTypes.joinToString("") { p -> desc(p) }})V"
    }
    return out
}

/** 원본 ViaVersion jar 의 SessionKeys26_4 (VIA_ORIGINAL=<원본 jar> 일 때만 — 원본은 자바의 XDH 를 쓰므로 PC 에서는 돈다) */
private class Upstream(jar: File) {
    private val cls = URLClassLoader(arrayOf(jar.toURI().toURL()), ClassLoader.getPlatformClassLoader())
        .loadClass("com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4")

    fun decode(b: ByteArray): PublicKey = cls.getMethod("decodePublicKey", ByteArray::class.java).invoke(null, b) as PublicKey

    fun create(server: Boolean, own: KeyPair, ownName: String, peer: PublicKey, peerName: String, protocol: Int, salt: Long, auth: Boolean): Any =
        cls.getMethod("create", java.lang.Boolean.TYPE, KeyPair::class.java, String::class.java, PublicKey::class.java, String::class.java,
            Integer.TYPE, java.lang.Long.TYPE, java.lang.Boolean.TYPE).invoke(null, server, own, ownName, peer, peerName, protocol, salt, auth)

    fun summary(keys: Any): String {
        val integrity = cls.getMethod("integrityDigest").invoke(keys) as ByteArray
        val auth = cls.getMethod("authenticationDigest").invoke(keys) as String
        val c2s = cls.getMethod("serverboundCipher", Integer.TYPE).invoke(keys, Cipher.ENCRYPT_MODE) as Cipher
        val s2c = cls.getMethod("clientboundCipher", Integer.TYPE).invoke(keys, Cipher.ENCRYPT_MODE) as Cipher
        return summaryOf(integrity, auth, c2s, s2c)
    }
}

private val PLAIN = "jamsu-test-plaintext-0123456789".toByteArray()

private fun summaryOf(integrity: ByteArray, auth: String, c2s: Cipher, s2c: Cipher) =
    "integrity=${hex(integrity)} auth=$auth c2s=${hex(c2s.doFinal(PLAIN))} s2c=${hex(s2c.doFinal(PLAIN))}"

private fun summary(k: SessionKeys26_4) =
    summaryOf(k.integrityDigest(), k.authenticationDigest(), k.serverboundCipher(Cipher.ENCRYPT_MODE), k.clientboundCipher(Cipher.ENCRYPT_MODE))

/** 고정한 입력 (원본으로 만든 기대값 [GOLDEN] 과 견줌) */
private class Fixed(val protocol: Int, val salt: Long, val auth: Boolean, val serverName: String)

private val FIXED = listOf(Fixed(779, 0x0123456789abcdefL, true, "server"), Fixed(778, -42L, false, ""))
private val CLIENT_PRIV = MessageDigest.getInstance("SHA-256").digest("jamsu-client".toByteArray())
private val SERVER_PRIV = MessageDigest.getInstance("SHA-256").digest("jamsu-server".toByteArray())

/**
 * ViaVersion 5.13.2 의 원본 SessionKeys26_4 로 만든 값 (VIA_ORIGINAL 로 원본을 돌려 얻은 것 — 우리 것이 원본과 한 바이트도 다르지 않아야 한다).
 * 원본을 바꿨으면 `VIA_ORIGINAL=<원본 ViaVersion jar> harness kex26` 이 찍는 GOLDEN 줄로 바꾼다
 */
private val GOLDEN = listOf(
    "integrity=19108285ef9f42e4f5a15f83afafc684109605b417c9934d76a75f0f9e9bc26f auth=K2JHFBAPC46VT85HS0IV8VQ2ERE4LDSD0OGAJ347 c2s=a5866a5ce598f7ff8e3ec88b429111d238a3253cd760645b1e313b7c4238b4 s2c=9a9f11921be259c712881d950acc20f0d72ca3f6509d47ccdb1646ab03053b",
    "integrity=76ce9656ca58140b805bec52bce0eb48c2cfb331251b46ee0ab5e11e33941616 auth=KRUIGMFH000GBCG101GFSICJC17JOEAD3DSBE2CG c2s=456917354283e5c1ed1a5a2a920e15473b24639b345ea7beb1d3315a457aa8 s2c=ddb0e4cf6be06d5caa9081cac7ad469d28093f3928156eae682d2390cda989",
)

/**
 * 26.4 로그인 키 교환과 Via 를 안드로이드용으로 바꾼 것 (`harness kex26`, 서버 없이):
 * X25519(RFC 7748 값·자바 XDH 와 견줌), SessionKeys26_4(원본과 같은 값·서버 쪽과 맞음), LongArrayType(VarHandle 없이 같은 바이트),
 * 대신한 클래스가 원본의 멤버를 모두 가짐(core/libs/via-replaced.txt), 26.4·26.4.1 을 알아봄, 로그인 제공자를 우리 것으로 바꿈
 */
fun kex26Test(): Boolean {
    val c = Checks("kex26")

    // --- X25519 ---
    val vectors = listOf(
        Triple("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4", "e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c",
            "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552"),
        Triple("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d", "e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493",
            "95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957"),
    )
    for ((i, v) in vectors.withIndex()) {
        val got = hex(X25519.scalarMult(unhex(v.first), unhex(v.second)))
        c.check("X25519 RFC 7748 5.2 값 ${i + 1} (우리 $got, 자바 ${hex(jdkX25519(unhex(v.first), unhex(v.second)))})", got == v.third)
    }
    val alice = X25519.keyPairOf(unhex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a"))
    val bob = X25519.keyPairOf(unhex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb"))
    c.check("X25519 RFC 7748 6.1 공개 키", hex((alice.public as X25519.XPublicKey).u()) == "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a" &&
        hex((bob.public as X25519.XPublicKey).u()) == "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
    c.check("X25519 RFC 7748 6.1 공유 비밀", hex(X25519.agree(alice.private, bob.public)) == "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742" &&
        hex(X25519.agree(bob.private, alice.public)) == "4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")
    var k = ByteArray(32).also { it[0] = 9 }
    var u = k.clone()
    for (n in 1..1000) {
        val r = X25519.scalarMult(k, u)
        u = k
        k = r
        if (n == 1) c.check("X25519 RFC 7748 5.2 되풀이 1번", hex(k) == "422c8e7a6227d7bca1350b3e2bb7279f7897b87bb6854b783c60e80311ae3079")
    }
    c.check("X25519 RFC 7748 5.2 되풀이 1000번", hex(k) == "684cf59ba83309552800ef566f2f4d3c1c3887c49360e3875f2eb94d99532c51")

    val rnd = SecureRandom()
    var same = 0
    var encodings = 0
    val t0 = System.nanoTime()
    repeat(200) {
        val mine = X25519.generateKeyPair(rnd)
        val jdk = java.security.KeyPairGenerator.getInstance("X25519").generateKeyPair()
        // 우리 공개 키를 자바가 읽고, 자바 공개 키를 우리가 읽는다
        val jdkReadsMine = KeyFactory.getInstance("XDH").generatePublic(X509EncodedKeySpec(mine.public.encoded))
        val mineReadsJdk = X25519.decodePublicKey(jdk.public.encoded)
        if (jdkReadsMine.encoded.contentEquals(mine.public.encoded) && mineReadsJdk.encoded.contentEquals(jdk.public.encoded)) encodings++
        val ka = KeyAgreement.getInstance("XDH")
        ka.init(jdk.private)
        ka.doPhase(jdkReadsMine, true)
        if (ka.generateSecret().contentEquals(X25519.agree(mine.private, mineReadsJdk))) same++
    }
    val ms = (System.nanoTime() - t0) / 1_000_000
    c.check("X25519 무작위 200쌍: 자바 XDH 와 같은 공유 비밀 ($same)", same == 200)
    c.check("X25519 키 바이트: 자바와 같은 X.509 ($encodings)", encodings == 200)
    println("  (X25519 200쌍 ${ms}ms — 키 만들기 + 공유 비밀, 자바 XDH 포함)")
    fun rejects(b: ByteArray) = try { X25519.decodePublicKey(b); false } catch (_: GeneralSecurityException) { true }
    val good = alice.public.encoded
    c.check("다른 곡선(Ed25519)·길이가 다른 키는 거절", rejects(good.clone().also { it[8] = 0x70 }) && rejects(good.copyOf(43)) && rejects(good.copyOf(45)) && rejects(ByteArray(0)))
    c.check("작은 차수의 점(0)은 거절", try { X25519.agree(alice.private, X25519.decodePublicKey(good.copyOf(12) + ByteArray(32))); false } catch (_: GeneralSecurityException) { true })

    // --- SessionKeys26_4 ---
    val client = X25519.keyPairOf(CLIENT_PRIV)
    val server = X25519.keyPairOf(SERVER_PRIV)
    val ours = FIXED.map { f ->
        val ck = SessionKeys26_4.create(false, client, "Tester", SessionKeys26_4.decodePublicKey(server.public.encoded), f.serverName, f.protocol, f.salt, f.auth)
        val sk = SessionKeys26_4.create(true, server, f.serverName, SessionKeys26_4.decodePublicKey(client.public.encoded), "Tester", f.protocol, f.salt, f.auth)
        val roundTrip = ck.serverboundCipher(Cipher.ENCRYPT_MODE).doFinal(PLAIN).let { sk.serverboundCipher(Cipher.DECRYPT_MODE).doFinal(it) }.contentEquals(PLAIN) &&
            sk.clientboundCipher(Cipher.ENCRYPT_MODE).doFinal(PLAIN).let { ck.clientboundCipher(Cipher.DECRYPT_MODE).doFinal(it) }.contentEquals(PLAIN)
        c.check("세션 키(${f.protocol}, 인증 ${f.auth}): 서버 쪽과 같은 확인 값·인증 값, 양쪽 암호가 맞음",
            ck.integrityDigest().contentEquals(sk.integrityDigest()) && ck.authenticationDigest() == sk.authenticationDigest() && roundTrip)
        c.check("세션 키 인증 값은 base32hex 40자 (${ck.authenticationDigest()})", Regex("[0-9A-V]{40}").matches(ck.authenticationDigest()))
        summary(ck)
    }
    val original = System.getenv("VIA_ORIGINAL")?.let { File(it) }?.takeIf { it.isFile }
    if (original != null) {
        val up = Upstream(original)
        FIXED.forEachIndexed { i, f ->
            val ref = up.summary(up.create(false, jdkPair(client), "Tester", up.decode(server.public.encoded), f.serverName, f.protocol, f.salt, f.auth))
            println("GOLDEN \"$ref\",")
            c.check("원본 SessionKeys26_4 와 같은 값 (고정 입력 ${i + 1})", ref == ours[i])
        }
        var match = 0
        repeat(30) {
            val cp = X25519.generateKeyPair(rnd)
            val sp = X25519.generateKeyPair(rnd)
            val name = "P" + rnd.nextInt(100000)
            val salt = rnd.nextLong()
            val auth = rnd.nextBoolean()
            val mine = summary(SessionKeys26_4.create(false, cp, name, SessionKeys26_4.decodePublicKey(sp.public.encoded), "server", 779, salt, auth))
            val ref = up.summary(up.create(false, jdkPair(cp), name, up.decode(sp.public.encoded), "server", 779, salt, auth))
            if (mine == ref) match++
        }
        c.check("원본 SessionKeys26_4 와 같은 값 (무작위 30번: $match)", match == 30)
    } else {
        println("  (VIA_ORIGINAL 이 없어 원본과는 미리 적어 둔 값으로만 견줌)")
    }
    c.check("미리 적어 둔 원본의 값과 같음 (${GOLDEN.size}개)", GOLDEN.size == FIXED.size && GOLDEN == ours)

    // --- LongArrayType ---
    var longs = 0
    for (n in listOf(0, 1, 5, 31, 32, 33, 100, 1000)) {
        val v = LongArray(n) { rnd.nextLong() }
        val buf = Unpooled.buffer()
        Types.LONG_ARRAY_PRIMITIVE.write(buf, v)
        val expect = Unpooled.buffer().also { b -> writeVar(b, n); v.forEach { b.writeLong(it) } }
        val sameBytes = io.netty.buffer.ByteBufUtil.equals(buf, expect)
        val back = Types.LONG_ARRAY_PRIMITIVE.read(buf)
        if (sameBytes && back.contentEquals(v) && !buf.isReadable) longs++
    }
    c.check("LongArrayType: 길이 0~1000 쓰고 읽기 (32 이상은 원본이 VarHandle 을 쓰던 길) — $longs/8", longs == 8)
    val fixed = LongArrayType(4)
    val fb = Unpooled.buffer()
    fixed.write(fb, longArrayOf(1, 2, 3, 4))
    c.check("LongArrayType(4): 길이 없이 32바이트, 길이가 다르면 거절",
        fb.readableBytes() == 32 && fixed.read(fb).contentEquals(longArrayOf(1, 2, 3, 4)) &&
            try { fixed.write(Unpooled.buffer(), longArrayOf(1)); false } catch (_: IllegalArgumentException) { true })
    c.check("LongArrayType: 남은 바이트보다 긴 길이는 거절", try { Types.LONG_ARRAY_PRIMITIVE.read(Unpooled.buffer().also { writeVar(it, 5) }); false } catch (_: IllegalArgumentException) { true })
    c.check("LongArrayType 에 VarHandle 이 없음 (안드로이드 12 이하)", LongArrayType::class.java.declaredFields.none { it.type.name == "java.lang.invoke.VarHandle" })

    // --- 대신한 클래스가 원본의 멤버를 모두 가짐 ---
    val list = File("core/libs/via-replaced.txt")
    if (!list.isFile) {
        c.check("core/libs/via-replaced.txt 를 찾음 (저장소 맨 위에서 실행할 것)", false)
    } else {
        var cls: String? = null
        val want = LinkedHashMap<String, MutableList<String>>()
        list.readLines().forEach { line ->
            when {
                line.startsWith("#") || line.isBlank() -> {}
                !line.startsWith(" ") -> { cls = line.trim(); want[cls!!] = ArrayList() }
                else -> want[cls!!]!! += line.trim()
            }
        }
        c.check("via-replaced.txt 에 대신한 클래스 2개", want.keys == setOf("com/viaversion/viaversion/api/type/types/LongArrayType",
            "com/viaversion/viaversion/protocols/v26_3to26_4/crypto/SessionKeys26_4"))
        for ((name, members) in want) {
            val have = membersOf(Class.forName(name.replace('/', '.')))
            val missing = members.filter { it !in have }
            c.check("${name.substringAfterLast('/')}: 원본의 멤버 ${members.size}개가 모두 있음${if (missing.isEmpty()) "" else " — 없음 $missing"}", missing.isEmpty())
        }
    }

    // --- Via 설정 ---
    ViaSetup.init(File("$TMP/via-kex26"))
    c.check("26.4 (778)·26.4.1 (779) 을 알아봄", ViaSetup.versionForProtocol(778)?.name == "26.4" && ViaSetup.versionForProtocol(779)?.name == "26.4.1")
    c.check("버전 목록 맨 위가 26.4.1", ViaSetup.selectableVersions().firstOrNull()?.name == "26.4.1")
    c.check("26.3·1.8 은 그대로", ViaSetup.versionForProtocol(777)?.name == "26.3" && ViaSetup.versionForProtocol(47)?.name == "1.8.x")
    val kex = Via.getManager().providers.get(KeyExchangeProvider::class.java)
    val opts = Via.getManager().providers.get(ConnectionOptionsProvider::class.java)
    c.check("26.4 로그인 제공자를 우리 것으로 바꿈 (${kex?.javaClass?.simpleName}, ${opts?.javaClass?.simpleName})",
        kex != null && kex !== KeyExchangeProvider.UNSUPPORTED && opts != null && opts !== ConnectionOptionsProvider.NOOP &&
            kex.javaClass.name.startsWith("kr.jamsuham") && opts.javaClass.name.startsWith("kr.jamsuham"))
    c.check("창 클릭의 아이템 정보를 버리는 설정은 끔", !Via.getConfig().ignore1_20_5To1_21_4ClickItems())
    c.check("다른 생물로 바꿔 보이는 생물에 진짜 이름을 늘 보이게 붙이지 않음 (야생 생물이 모두 NPC 로 보이지 않게)", !ViaBackwards.getConfig().alwaysShowOriginalMobName())
    return c.done()
}

private class VLines : SessionListener {
    val got = CopyOnWriteArrayList<String>()
    @Volatile var state: SessionState? = null
    @Volatile var version: String? = null
    @Volatile var message: String = ""
    @Volatile var inventory: Inventory = Inventory.EMPTY
    override fun onLine(line: LogLine) { got += line.text.plain; println("    | ${line.text.plain}") }
    override fun onStatus(status: SessionStatus) {
        state = status.state
        message = status.message
        if (status.serverVersion != null) version = status.serverVersion
    }
    override fun onInventory(inventory: Inventory) { this.inventory = inventory }
    fun has(text: String) = got.any { it.contains(text) }
}

/** 오프라인 UUID 가 아닌 시험용 정품 계정 (가짜 인증 서버만 받는다 — 바닐라 서버의 ops.json 에도 이 값) */
val ONLINE_TEST_UUID: UUID = UUID.fromString("6a0f1e2d-3c4b-4a59-8687-9a8b7c6d5e4f")

/**
 * 실제 바닐라 서버에 붙어 보기 (`harness vanilla <포트> <online|offline> [기대 버전]`) — 시험 서버(node)로는 못 보는 26.4+ 를 위해.
 * 서버는 모장의 server.jar 를 평평한 땅·Tester op 로 띄운다 (docs/notes/build-and-tests.md 의 "실제 바닐라 서버 시험").
 * online: 가짜 인증 서버(`tools/test-server/fake-session.js`)를 보게 띄우고, 이 프로그램에는 JAVA_OPTS=-Djamsuham.sessionServer=… —
 * 세션 서버에 들어간 값이 26.4+ 는 base32hex 40자(authenticationDigest), 26.3 이하는 16진수(SHA-1)인지도 본다.
 * 확인: 들어감·버전·청크·채팅·문 열기(우클릭)·아이템 버리기(창 클릭)·걷기(서버가 되돌리지 않음)·NPC([vanillaNpcs])·끝까지 접속 유지
 */
fun vanillaTest(port: String, mode: String, expectVersion: String?): Boolean {
    val c = Checks("vanilla")
    val online = mode == "online"
    val l = VLines()
    val creds = if (online) JoinCredentials("Tester", ONLINE_TEST_UUID, "test-token") else JoinCredentials.offline("Tester")
    val s = AfkSession(File("$TMP/data"), SessionConfig("127.0.0.1:$port", walkOnJoin = false), { creds }, l,
        log = CoreLog { level, msg, t -> if (level >= CoreLog.WARN || System.getenv("VIA_DEBUG") != null) println("    [log] $msg ${t ?: ""}") }, dns = null)
    if (System.getenv("VIA_DEBUG") != null) {
        // ViaVersion 이 주고받는 패킷을 상태와 함께 모두 찍는다 (원인 찾기용)
        ViaSetup.init(File("$TMP/data/via"))
        java.util.logging.Logger.getLogger("ViaVersion").level = java.util.logging.Level.ALL
        Via.getManager().debugHandler().setEnabled(true)
        Via.getManager().debugHandler().setLogPostPacketTransform(true)
    }
    s.start()
    c.check("서버에 들어감 (${l.message})", waitFor(60_000) { l.state == SessionState.ONLINE })
    if (expectVersion != null) c.check("버전 자동 감지 = $expectVersion (${l.version})", l.version == expectVersion)
    c.check("청크·위치를 받음", waitFor(20_000) { s.liveConnection?.canWalk == true })
    val conn = s.liveConnection
    if (conn == null) { s.stop(); return c.done() }
    if (online) {
        val joins = (URL((System.getProperty("jamsuham.sessionServer") ?: "") + "/debug/joins").openConnection() as HttpURLConnection)
            .inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        val serverId = Regex("\"serverId\":\"([^\"]*)\"").findAll(joins).lastOrNull()?.groupValues?.get(1) ?: ""
        val v264 = ViaSetup.versionForProtocol(778)!!
        val modern = ViaSetup.versionByName(l.version ?: "")?.newerThanOrEqualTo(v264) ?: false
        c.check("세션 서버에 보낸 값이 ${if (modern) "26.4+ 인증 값(base32hex 40자)" else "예전 SHA-1 16진수"} ($serverId)",
            if (modern) Regex("[0-9A-V]{40}").matches(serverId) else Regex("-?[0-9a-f]{1,40}").matches(serverId))
    }
    s.sendChat("hello jamsu ${port}")
    c.check("채팅이 돌아옴", waitFor(8_000) { l.has("hello jamsu $port") })
    // 귓말은 게임과 같은 글로 (나에게 보내면 보낸 것과 받은 것이 둘 다 온다)
    s.sendChat("/tell Tester 안녕하세요")
    waitFor(8_000) { l.has("Tester에게서 받은 귓속말: 안녕하세요") && l.has("Tester에게 보낸 귓속말: 안녕하세요") }
    c.check("귓말: 보낸 것과 받은 것 (${l.got.toList().filter { "안녕하세요" in it }})", l.has("Tester에게 보낸 귓속말: 안녕하세요") &&
        l.got.toList().mapNotNull { kr.jamsuham.core.text.Whispers.read(it, null) } == listOf(kr.jamsuham.core.text.Whisper("Tester", "안녕하세요")))

    // 문: 동쪽 2칸에 나무 문을 놓고(op 명령) 우클릭으로 연다
    val bx = kotlin.math.floor(conn.currentX).toInt() + 2
    val by = kotlin.math.floor(conn.currentY).toInt()
    val bz = kotlin.math.floor(conn.currentZ).toInt()
    // 같은 월드로 다시 돌릴 수 있게 먼저 비운다 (지난번 문·흙이 남아 있음)
    s.sendChat("/setblock $bx ${by + 1} $bz minecraft:air")
    s.sendChat("/setblock $bx $by $bz minecraft:air")
    s.sendChat("/clear Tester")
    Thread.sleep(500)
    s.sendChat("/setblock $bx $by $bz minecraft:oak_door[facing=west,half=lower]")
    s.sendChat("/setblock $bx ${by + 1} $bz minecraft:oak_door[facing=west,half=upper]")
    fun door() = Doors.of(conn.world.stateAt(bx, by, bz))
    c.check("op 명령으로 놓은 문이 보임", waitFor(8_000) { door() != null })
    Thread.sleep(500)
    val used = s.useDoor()
    c.check("문 우클릭을 보냄 (${used.result})", used.result == DoorUse.SENT)
    c.check("서버가 문을 열어 줌", waitFor(5_000) { door()?.open == true })

    // 버리기: 흙 5개를 받고(op 명령) 하나를 버린다 (창 0 의 THROW 클릭)
    s.sendChat("/give Tester minecraft:dirt 5")
    fun dirt() = l.inventory.slots.firstOrNull { it.itemId.contains("dirt") }
    c.check("흙 5개를 받음", waitFor(8_000) { dirt()?.count == 5 })
    val slot = dirt()?.slot ?: -1
    c.check("하나 버리기 클릭을 보냄", slot >= 0 && s.dropItem(slot, false))
    c.check("서버가 받아 4개가 됨", waitFor(5_000) { dirt()?.count == 4 })

    // 걷기: 서쪽으로 1.5초 → 서버가 제자리로 되돌리지 않는지
    val x0 = conn.currentX
    s.setStick(-1f, 0f)
    Thread.sleep(1500)
    s.setStick(0f, 0f)
    Thread.sleep(800)
    val x1 = conn.currentX
    Thread.sleep(2500)
    val x2 = conn.currentX
    c.check("걷기: 서쪽으로 ${"%.2f".format(x0 - x1)}칸, 서버가 되돌리지 않음 (멈춘 뒤 ${"%.3f".format(x2 - x1)})", x0 - x1 > 1.5 && kotlin.math.abs(x2 - x1) < 0.01)
    vanillaNpcs(c, s, conn, l.got)
    // VANILLA_STAY=초 면 가만히 그만큼 더 두고 본다 (가만히 있을 때의 1초 위치 알림·틱 끝으로 끊기지 않는지)
    System.getenv("VANILLA_STAY")?.toLongOrNull()?.let { sec ->
        Thread.sleep(sec * 1000)
        c.check("가만히 ${sec}초 더 둠", l.state == SessionState.ONLINE)
    }
    c.check("끝까지 접속 유지", l.state == SessionState.ONLINE)
    s.stop()
    Thread.sleep(500)
    return c.done()
}
