package kr.jamsuham.core.via

import com.viaversion.viabackwards.ViaBackwardsConfig
import com.viaversion.viabackwards.ViaBackwardsPlatformImpl
import com.viaversion.viarewind.ViaRewindPlatformImpl
import com.viaversion.viaversion.ViaManagerImpl
import com.viaversion.viaversion.api.Via
import com.viaversion.viaversion.api.connection.UserConnection
import com.viaversion.viaversion.api.platform.ViaPlatformLoader
import com.viaversion.viaversion.api.protocol.packet.State
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion
import com.viaversion.viaversion.api.protocol.version.VersionProvider
import com.viaversion.viaversion.api.protocol.version.VersionType
import com.viaversion.viaversion.commands.ViaCommandHandler
import com.viaversion.viaversion.configuration.AbstractViaConfig
import com.viaversion.viaversion.platform.NoopInjector
import com.viaversion.viaversion.platform.UserConnectionViaVersionPlatform
import com.viaversion.viaversion.protocol.version.BaseVersionProvider
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ConnectionOptionsProvider
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.KeyExchangeProvider
import io.netty.util.AttributeKey
import kr.jamsuham.core.net.Pipe
import kr.jamsuham.core.window.ServerWindow
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/**
 * ViaVersion(+ViaBackwards, ViaRewind)을 "클라이언트 쪽 번역기"로 초기화한다.
 * 앱은 항상 [NATIVE] 버전으로 말하고, ViaVersion 이 서버 버전에 맞게 패킷을 바꿔 준다.
 */
object ViaSetup {

    /** 앱이 직접 구현한 프로토콜 버전 */
    val NATIVE: ProtocolVersion get() = ProtocolVersion.v1_21_4
    const val NATIVE_PROTOCOL = 769
    const val NATIVE_NAME = "1.21.4"

    /** 접속할 서버 버전. 채널을 만들 때 넣어 둔다. */
    val TARGET_VERSION: AttributeKey<ProtocolVersion> = AttributeKey.valueOf("jamsuham-target-version")

    /** 26.4+ 서버의 로그인을 맡을 쪽. 채널을 만들 때 넣어 둔다 (없으면 정품 서버 접속을 거절한다) */
    val LOGIN_HOOKS: AttributeKey<LoginHooks> = AttributeKey.valueOf("jamsuham-login-hooks")

    /** 서버 창(다이얼로그)의 일을 알릴 곳. 채널을 만들 때 넣어 둔다 */
    interface DialogHooks {
        /** 버튼이 주소 열기·복사를 하라고 함. [action] = open_url | copy_to_clipboard */
        fun action(action: String, value: String)

        /** 지금 띄운 창을 게임처럼 그릴 정보가 생기거나 바뀜. 버튼 목록이 그 창의 것이 아니게 되면(답 기다리기·글 쓰기) null */
        fun window(window: ServerWindow?)
    }
    val DIALOG_HOOKS: AttributeKey<DialogHooks> = AttributeKey.valueOf("jamsuham-dialog-hooks")

    /**
     * 26.4 부터 로그인이 바뀌었다: 키 교환이 X25519 이고, 세션 서버에 보내는 값도 다르며, 암호화·압축은 서버가
     * "켜라"(APPLY_OPTIONS·로그인 성공의 옵션)고 할 때 켠다. ViaBackwards 가 그 일을 이쪽(앱)에 넘긴다.
     * 모두 그 채널의 네티 스레드에서 불린다.
     */
    interface LoginHooks {
        /** 서버가 키 교환을 요청함. 필요하면 세션 서버에 [KeyExchangeProvider.KeyExchange.sessionKeys] 의 authenticationDigest 로 들어간 뒤 sendResponse() */
        fun keyExchange(kex: KeyExchangeProvider.KeyExchange)

        /** 서버에 "켰다"고 답하기 **전에** 받는 쪽 암호화·압축을 켠다 (options = ENCRYPTION 1 · COMPRESSION 2) */
        fun applyInbound(options: Int, compressionThreshold: Int)

        /** 답한 **뒤에** 보내는 쪽 암호화·압축을 켠다 */
        fun applyOutbound(options: Int, compressionThreshold: Int)
    }

    @Volatile
    private var initialized = false

    @Synchronized
    fun init(dataDir: File) {
        if (initialized) return
        dataDir.mkdirs()
        // 서버용 경고/업데이트 확인 등은 끈다
        Logger.getLogger("ViaVersion").level = Level.WARNING
        ViaManagerImpl.initAndLoad(
            AppViaPlatform(dataDir),
            AppInjector(),
            ViaCommandHandler(false),
            AppPlatformLoader(),
            Runnable { AppViaBackwards() },
            Runnable { ViaRewindPlatformImpl() },
        )
        // 메뉴 아이템을 1.21.4 형식으로 읽으려면 1.21.4 아이템 데이터가 준비돼 있어야 한다
        try {
            Via.getManager().protocolManager.completeMappingDataLoading(
                com.viaversion.viaversion.protocols.v1_21_2to1_21_4.Protocol1_21_2To1_21_4::class.java,
            )
        } catch (_: Throwable) {
        }
        initialized = true
    }

    val isInitialized: Boolean get() = initialized

    /** 선택 목록에 보여 줄 서버 버전들 (최신 → 1.8). */
    fun selectableVersions(): List<ProtocolVersion> =
        ProtocolVersion.getProtocols()
            .filter { it.versionType == VersionType.RELEASE && it.newerThanOrEqualTo(ProtocolVersion.v1_8) }
            .sortedDescending()

    /** 서버가 알려 준 프로토콜 번호를 ViaVersion 이 아는 버전으로 바꾼다. 모르면 null. */
    fun versionForProtocol(protocol: Int): ProtocolVersion? {
        if (!ProtocolVersion.isRegistered(VersionType.RELEASE, protocol)) return null
        val v = ProtocolVersion.getProtocol(VersionType.RELEASE, protocol)
        return if (isSupported(v)) v else null
    }

    fun isSupported(server: ProtocolVersion): Boolean {
        if (server == NATIVE) return true
        if (!server.isKnown || server.olderThan(ProtocolVersion.v1_8)) return false
        return Via.getManager().protocolManager.getProtocolPath(NATIVE, server) != null
    }

    /**
     * 변환 데이터는 백그라운드에서 읽히는데, 다 읽히기 전에 패킷이 오면 변환에 실패한다
     * (예: 1.21.6+ 대화창이 가끔 사라짐). 접속 전에 이번 경로에 필요한 것만 다 읽힐 때까지 기다린다.
     */
    fun prepare(server: ProtocolVersion) {
        try {
            val pm = Via.getManager().protocolManager
            val path = pm.getProtocolPath(NATIVE, server) ?: return
            for (entry in path) {
                try {
                    pm.completeMappingDataLoading(entry.protocol().javaClass)
                } catch (_: Throwable) {
                }
            }
            // 1.21.6+ 서버: 다이얼로그 처리를 바꿔 끼운다 (본문의 누르는 글자를 버튼으로, 다시 보낸 같은 창은 내용만, 쪽 넘기기 등).
            // 그 프로토콜의 패킷 처리는 위에서 변환 데이터를 다 읽은 뒤에야 등록돼 있다
            if (path.any { it.protocol() is com.viaversion.viabackwards.protocol.v1_21_6to1_21_5.Protocol1_21_6To1_21_5 }) AppDialogViewProvider.ensureInstalled()
        } catch (_: Throwable) {
        }
    }

    fun versionByName(name: String): ProtocolVersion? =
        selectableVersions().firstOrNull { it.name == name || it.includedVersions.contains(name) }
}

private class AppViaPlatform(dataDir: File) : UserConnectionViaVersionPlatform(dataDir) {
    override fun createLogger(name: String): Logger = Logger.getLogger(name)
    override fun getPlatformName(): String = "Jamsuham"
    override fun getPlatformVersion(): String = "1.0"
    override fun createConfig(): AbstractViaConfig = AppViaConfig(File(dataFolder, "viaversion.yml"), logger)

    override fun kickPlayer(connection: UserConnection, message: String): Boolean {
        connection.channel?.close()
        return true
    }
}

private class AppViaConfig(file: File, logger: Logger) : AbstractViaConfig(file, logger) {
    override fun isCheckForUpdates(): Boolean = false

    /**
     * ViaVersion 5.12.3 부터 기본으로 켜진 것: 1.20.5~1.21.4 클라이언트(= 우리 앱)가 보낸 창 클릭의 아이템 정보를 버리고
     * 상태 번호를 -1 로 바꿔 서버가 창 전체를 다시 보내게 한다 (서버를 악의적인 클라이언트에게서 지키는 설정).
     * 우리는 클라이언트라 지킬 것이 없고, 켜 두면 버리기·문 가방 옮기기의 클릭 뒤 서버의 답이 예전(5.12.2)과 달라진다 → 끈다
     */
    override fun ignore1_20_5To1_21_4ClickItems(): Boolean = false
}

/**
 * ViaBackwards 는 1.21.4 에 없는 생물을 비슷한 것으로 바꾸면서 진짜 이름을 늘 보이는 이름표로 붙인다 (`always-show-original-mob-name`, 처음 값 켜짐).
 * 우리는 이름표가 늘 보이는 온순한 생물을 NPC 로 보므로(`world/Npcs.kt`) 켜 두면 야생의 구리 골렘·앵무조개가 모두 NPC 로 보인다 → 끈다
 */
private class AppViaBackwards : ViaBackwardsPlatformImpl() {
    override fun init(configFile: File) = init(object : ViaBackwardsConfig(configFile, logger) {
        override fun alwaysShowOriginalMobName(): Boolean = false
    })
}

private class AppInjector : NoopInjector() {
    override fun getEncoderName(): String = Pipe.VIA
    override fun getDecoderName(): String = Pipe.VIA
}

private class AppPlatformLoader : ViaPlatformLoader {
    override fun load() {
        val providers = Via.getManager().providers
        providers.use(VersionProvider::class.java, AppVersionProvider())
        // ViaBackwards 가 먼저 "지원 안 함"으로 넣어 둔 것을 덮는다 (이 load 는 프로토콜이 모두 등록된 뒤에 불린다)
        providers.use(KeyExchangeProvider::class.java, AppKeyExchangeProvider())
        providers.use(ConnectionOptionsProvider::class.java, AppConnectionOptionsProvider())
        // 다이얼로그 처리는 여기서 바꾸지 않는다 — 변환 데이터가 있는 프로토콜은 패킷 처리를 데이터를 다 읽은 뒤에 등록하므로
        // 아직 없을 수 있다(PC 는 빨라서 있었고 안드로이드에서는 없어서 초기화 전체가 실패했다). → prepare 에서 그 프로토콜을 다 읽은 뒤에
    }

    override fun unload() {}
}

private fun hooksOf(connection: UserConnection): ViaSetup.LoginHooks? =
    connection.channel?.attr(ViaSetup.LOGIN_HOOKS)?.get()

private class AppKeyExchangeProvider : KeyExchangeProvider {
    override fun handleKeyExchange(connection: UserConnection, keyExchange: KeyExchangeProvider.KeyExchange) {
        val hooks = hooksOf(connection) ?: throw UnsupportedOperationException("26.4+ 로그인을 맡을 곳이 없습니다")
        hooks.keyExchange(keyExchange)
    }
}

private class AppConnectionOptionsProvider : ConnectionOptionsProvider {
    override fun applyInbound(connection: UserConnection, options: Byte, compressionThreshold: Int) {
        hooksOf(connection)?.applyInbound(options.toInt(), compressionThreshold)
    }

    override fun applyOutbound(connection: UserConnection, options: Byte, compressionThreshold: Int) {
        // ViaBackwards 5.13.2 의 버그 우회: 압축을 켜는 서버에서는 로그인 확인(LOGIN_ACKNOWLEDGED)을 ViaBackwards 가 다시 보내고 이것을 부르는데,
        // 다시 보낼 때 그 뒤에 남은 변환기(26.4.1 서버면 26.4.1→26.4)가 이미 설정 단계로 바뀐 상태에서 같은 번호(3)를 "설정 끝"으로 읽어
        // 클라이언트 상태를 PLAY 로 바꿔 버린다 → 그 뒤 설정 단계의 패킷이 모두 플레이 패킷으로 바뀌어 서버가 끊는다 (26.4 서버는 남은 변환기가 없어 괜찮음).
        // 제대로라면 여기서 클라이언트 PLAY·서버 CONFIGURATION 이 될 수 없으므로, 그때만 설정 단계로 되돌린다
        val info = connection.protocolInfo
        if (info.clientState == State.PLAY && info.serverState == State.CONFIGURATION) info.clientState = State.CONFIGURATION
        hooksOf(connection)?.applyOutbound(options.toInt(), compressionThreshold)
    }
}

private class AppVersionProvider : BaseVersionProvider() {
    override fun getClosestServerProtocol(connection: UserConnection): ProtocolVersion {
        return connection.channel?.attr(ViaSetup.TARGET_VERSION)?.get() ?: ViaSetup.NATIVE
    }
}
