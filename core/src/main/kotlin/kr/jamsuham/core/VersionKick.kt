package kr.jamsuham.core

import com.viaversion.viaversion.api.protocol.version.ProtocolVersion
import kr.jamsuham.core.via.ViaSetup
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 버전이 맞지 않는다며 들여보내지 않은 서버에, 어느 버전으로 다시 들어갈지 고른다.
 *
 * 벨로시티·번지코드 같은 프록시는 목록 핑에 **물어본 쪽의 번호를 그대로** 돌려준다 — 앱은 1.21.4 로 물으므로 늘 1.21.4 로 보인다 (도스온라인).
 * 그 뒤의 서버가 어느 버전을 받는지는 들어가 봐야 안다. 1.21.4 로 먼저 들어가는 것은 그대로 둔다 (받아 주는 서버에서는 변환이 가장 적다).
 */
object VersionKick {
    private val REFUSED = listOf(
        "outdated client", "outdated server", "incompatible client", // 바닐라·Paper·번지코드 (뒤에 버전을 적는다)
        "unsupported minecraft version", // ViaVersion 으로 막아 둔 버전 (어느 버전을 받는지는 안 적는다 — 도스온라인)
        "지원하지 않는 버전", "지원되지 않는 버전", "버전이 맞지 않",
    )
    /** 서버가 보낸 글은 앞쪽만 본다 — 악의적으로 긴 글이 세션 스레드를 붙잡지 않게 */
    private const val LOOK = 500
    private val NAME = Regex("""(?<![\d.])\d{1,2}\.\d{1,2}(?:\.\d{1,2})?(?!\.?\d)""")

    /** 버전 때문에 거절한 글인지. 버전 이야기에 아는 버전이 적혀 있어도 그렇게 본다 ("26.4.1 버전으로 접속해 주세요") */
    fun matches(kick: String): Boolean {
        val t = kick.take(LOOK).lowercase(Locale.ROOT)
        return REFUSED.any { it in t } || (("버전" in t || "version" in t) && named(t).isNotEmpty())
    }

    /**
     * 다시 들어갈 버전. 글에 버전이 적혀 있으면 그 가운데 가장 높은 것, 없으면 서버 목록에 보이는 이름([pingName] — "Velocity 1.7.2-26.4.1")의 가장 높은 것,
     * 그것도 없으면 앱이 아는 가장 새 버전. 이미 거절당한 것([refused])뿐이거나 모르는 버전을 달라고 하면 null.
     */
    fun next(kick: String, pingName: String, refused: Set<ProtocolVersion>): ProtocolVersion? {
        if (NAME.containsMatchIn(kick.take(LOOK))) return named(kick).filter { it !in refused }.maxOrNull()
        return named(pingName).filter { it !in refused }.maxOrNull()
            ?: ViaSetup.selectableVersions().first { ViaSetup.isSupported(it) }.takeIf { it !in refused }
    }

    /** 글에 적힌 버전들 가운데 앱이 들어갈 수 있는 것 */
    private fun named(text: String): List<ProtocolVersion> =
        NAME.findAll(text.take(LOOK)).mapNotNull { ViaSetup.versionByName(it.value) }.filter { ViaSetup.isSupported(it) }.toList()

    // ------------------------------------------------------------------ 거절당해서 바꾼 버전을 프로그램이 도는 동안 서버마다 기억한다 (다음에는 처음부터 그 버전으로)

    /** [pingProtocol] = 그때 핑이 알려 준 번호. 이것이 달라졌으면 서버가 바뀐 것이므로 핑을 믿는다 */
    private class Learned(val pingProtocol: Int, val version: ProtocolVersion)

    private val learned = ConcurrentHashMap<String, Learned>()

    fun remember(target: ResolvedTarget, pingProtocol: Int, version: ProtocolVersion) {
        if (learned.size >= 500) learned.clear()
        learned[key(target)] = Learned(pingProtocol, version)
    }

    fun remembered(target: ResolvedTarget, pingProtocol: Int): ProtocolVersion? =
        learned[key(target)]?.takeIf { it.pingProtocol == pingProtocol }?.version

    fun forget(target: ResolvedTarget) {
        learned.remove(key(target))
    }

    /** 이용자가 적은 주소로 (같은 주소의 IP 는 접속할 때마다 다를 수 있다) */
    private fun key(t: ResolvedTarget) = "${t.handshakeHost.lowercase(Locale.ROOT)}:${t.handshakePort}"
}
