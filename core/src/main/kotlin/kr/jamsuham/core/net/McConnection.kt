package kr.jamsuham.core.net

import kr.jamsuham.core.tr
import com.viaversion.viabackwards.protocol.v1_21_9to1_21_7.Protocol1_21_9To1_21_7
import com.viaversion.viabackwards.protocol.v1_21_9to1_21_7.storage.MannequinData
import com.viaversion.viaversion.api.data.entity.EntityTracker
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion
import com.viaversion.viaversion.platform.ViaChannelInitializer
import com.viaversion.viaversion.platform.ViaCodecHandler
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ConnectionOptionsProvider
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.KeyExchangeProvider
import io.netty.bootstrap.Bootstrap
import io.netty.buffer.ByteBuf
import io.netty.channel.Channel
import io.netty.channel.ChannelFutureListener
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInitializer
import io.netty.channel.ChannelOption
import io.netty.channel.EventLoopGroup
import io.netty.channel.SimpleChannelInboundHandler
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.channel.socket.nio.NioSocketChannel
import io.netty.handler.timeout.ReadTimeoutException
import io.netty.handler.timeout.ReadTimeoutHandler
import io.netty.util.concurrent.DefaultThreadFactory
import kr.jamsuham.core.CloseReason
import kr.jamsuham.core.CoreLog
import kr.jamsuham.core.AutoClickRule
import kr.jamsuham.core.JoinCredentials
import kr.jamsuham.core.Inventory
import kr.jamsuham.core.Menu
import kr.jamsuham.core.MenuItem
import kr.jamsuham.core.PlayerInfo
import kr.jamsuham.core.PlayerList
import kr.jamsuham.core.Place
import kr.jamsuham.core.ResolvedTarget
import kr.jamsuham.core.Vitals
import kr.jamsuham.core.DeathInfo
import kr.jamsuham.core.text.DeathMessages
import kr.jamsuham.core.text.ChatText
import kr.jamsuham.core.via.ServerDialogs
import kr.jamsuham.core.via.ViaSetup
import kr.jamsuham.core.window.ServerWindow
import kr.jamsuham.core.world.Body
import kr.jamsuham.core.world.Collision
import kr.jamsuham.core.world.DoorAim
import kr.jamsuham.core.world.DoorRules
import kr.jamsuham.core.world.DoorTargeting
import kr.jamsuham.core.world.DoorUse
import kr.jamsuham.core.world.DoorUseResult
import kr.jamsuham.core.world.Doors
import kr.jamsuham.core.world.InputTape
import kr.jamsuham.core.world.MoveState
import kr.jamsuham.core.world.NpcAim
import kr.jamsuham.core.world.NpcTargeting
import kr.jamsuham.core.world.NpcUse
import kr.jamsuham.core.world.TapeFrame
import kr.jamsuham.core.world.World
import kr.jamsuham.core.world.aimBefore
import java.io.IOException
import java.math.BigInteger
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher

/** 연결 하나에서 일어나는 일을 세션에 알려 준다. Netty 스레드에서 불린다. */
interface ConnectionEvents {
    fun onJoined()
    fun onChat(text: ChatText, system: Boolean)
    fun onInfo(message: String)
    fun onClosed(reason: CloseReason)
    fun onPlayers(list: PlayerList) {}
    fun onMenu(menu: Menu?) {}
    fun onInventory(inventory: Inventory) {}
    fun onVitals(vitals: Vitals) {}
    fun onDeath(death: DeathInfo) {}
    /** 서버가 리소스팩을 보내라고 함 (그림 글자를 읽어 오는 데 씀). [hash] = SHA-1 (없으면 빈 글자) */
    fun onResourcePack(url: String, hash: String) {}
    /** 서버 메뉴(1.21.6+ 빠른 동작·일시 정지 화면 다이얼로그)가 있는지 바뀜 — [McConnection.openServerMenu] */
    fun onServerMenu(available: Boolean) {}
    /** 서버 창(다이얼로그)의 버튼: 주소 열기(open_url)·복사(copy_to_clipboard) — [SessionListener.onDialogAction] */
    fun onDialogAction(action: String, value: String) {}
    /** 지금 메뉴로 보여 주는 서버 창(다이얼로그)을 게임처럼 그릴 정보 — [SessionListener.onWindow] */
    fun onWindow(window: ServerWindow?) {}
    /** 접속은 그대로인데 서버가 월드나 서버를 바꿔 [from] 에서 [to] 로 옮겼다 ([died] = 죽어서 되살아난 것). 같은 자리로 올 때도 있다 */
    fun onMoved(from: Place, to: Place, died: Boolean) {}
}

/**
 * 마인크래프트 서버 접속 하나. 앱은 1.21.4(프로토콜 769)로 말하고, 서버 버전이 다르면
 * 파이프라인 중간의 ViaVersion 이 패킷을 변환한다.
 *
 * 하는 일: 로그인/암호화/압축, 설정 단계 응답, keep-alive, 텔레포트 확인,
 * 리소스팩 "적용 완료" 응답, 사망 시 리스폰, 채팅 수신/전송, 서명 채팅 확인 응답.
 */
class McConnection(
    private val target: ResolvedTarget,
    private val serverVersion: ProtocolVersion,
    private val credentials: JoinCredentials,
    private val events: ConnectionEvents,
    private val log: CoreLog,
    private val transferIntent: Boolean = false,
    private val autoClickRules: List<AutoClickRule> = emptyList(),
) {
    private enum class State { HANDSHAKE, LOGIN, CONFIG, PLAY }

    @Volatile private var channel: Channel? = null
    /** 이 연결의 ViaVersion 쪽 (서버 메뉴 다이얼로그를 ViaBackwards 에서 꺼내는 데 씀) */
    @Volatile private var viaUser: com.viaversion.viaversion.api.connection.UserConnection? = null
    /** 서버 메뉴가 있는지 (마지막으로 알린 값, 네티 스레드에서만 바꿈) */
    @Volatile var serverMenu = false
        private set
    @Volatile private var state = State.HANDSHAKE
    private val closed = AtomicBoolean(false)
    @Volatile private var closeReason: CloseReason? = null
    @Volatile private var joined = false

    // 플레이 상태 (위치·속도·땅에 있는지는 body 가 들고 있다)
    private var x: Double
        get() = body.x
        set(value) { body.x = value }
    private var y: Double
        get() = body.y
        set(value) { body.y = value }
    private var z: Double
        get() = body.z
        set(value) { body.z = value }
    private var yaw = 0f
    private var pitch = 0f
    private var hasPosition = false
    private var needPlayerLoaded = false
    private var respawnPending = false
    private var pendingChatAcks = 0
    private var positionTask: ScheduledFuture<*>? = null
    private val random = SecureRandom()
    // 열린 메뉴
    @Volatile private var menuId = -1

    /** 이 서버가 정품 인증(모장 세션 서버)을 요구했는지 */
    @Volatile var usedSessionServer = false
        private set

    /** 지금 있는 월드 이름 (예: minecraft:overworld, 멀티버스 월드면 minecraft:월드이름) */
    @Volatile var worldName: String = ""
        private set
    private var invStateId = 0
    /** 창 0 전체(CONTAINER_SET_CONTENT)를 받은 횟수 — 가방으로 옮기는 클릭에 서버가 답했는지 본다 (이벤트 루프에서만) */
    private var invContentCount = 0
    private var useSequence = 1

    /** 서버 메뉴(상자 창)가 열려 있는지. 열려 있는 동안에는 접속 후 자동 명령어를 미룬다 */
    val hasOpenMenu: Boolean get() = menuId > 0

    /** 마지막으로 메뉴가 닫힌 시각 (닫힌 직후에는 서버가 리소스팩 적용 등을 처리하므로 잠깐 기다린다) */
    @Volatile var lastMenuClosedMs = 0L
        private set
    private var menuTitle = ChatText(emptyList())
    private var menuType = 0
    private var menuDialog = false
    private var menuStateId = 0
    private var menuSlots: Array<MenuItem?> = emptyArray()
    private var menuAutoClicked = false
    private var menuFlushPending = false
    /** 마지막으로 알린 메뉴 — 서버가 똑같은 것을 다시 보내면(도스온라인의 창은 0.45초마다) 다시 알리지 않는다 */
    private var menuTold: Menu? = null
    private var window: ServerWindow? = null
    /** 사용자가 창을 열 수 있는 일(☰·명령어·아이템·단추)을 한 때. 그 뒤 5초 안에 열린 서버 창은 사용자가 연 것으로 본다 — [closeUnseenWindow] */
    @Volatile var askedAtMs = Long.MIN_VALUE / 2
    private var windowMine = false
    private var windowGoneMs = 0L

    /** 내 인벤토리 (창 0번, 46칸) */
    private val invSlots = arrayOfNulls<MenuItem>(46)
    private var heldSlot = 0
    private var invFlushPending = false

    /** 주변 블록과 다른 플레이어 위치 (이동·미니맵용) */
    val world = World()
    /** 내 몸: 위치·속도와 한 틱의 움직임 (걷기·낙하·넉백) */
    private val body = Body(world)

    /** 설정 단계에서 받은 차원 종류 목록 순서대로 각 차원의 아래 끝 높이 (접속·리스폰 패킷이 이 목록의 번호를 알려 준다) */
    private val dimensionMinY = ArrayList<Int?>()
    private val players = LinkedHashMap<UUID, PlayerInfo>()
    private val listedPlayers = HashSet<UUID>()
    private var tabHeader = ChatText(emptyList())
    private var tabFooter = ChatText(emptyList())
    private var playersFlushPending = false
    private var nextSuggestionId = 1
    private val pendingSuggestions = HashMap<Int, (CommandSuggestions?) -> Unit>()

    fun connect() {
        val bootstrap = Bootstrap()
            .group(group)
            .channel(NioSocketChannel::class.java)
            .option(ChannelOption.TCP_NODELAY, true)
            .option(ChannelOption.SO_KEEPALIVE, true)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
            .attr(ViaSetup.TARGET_VERSION, serverVersion)
            .handler(object : ChannelInitializer<Channel>() {
                override fun initChannel(ch: Channel) {
                    val p = ch.pipeline()
                    // 맨 앞: 실제로 주고받은 바이트(압축·암호화된 그대로)를 센다
                    p.addLast("traffic", TrafficCounter())
                    p.addLast(Pipe.TIMEOUT, ReadTimeoutHandler(READ_TIMEOUT_SEC.toLong(), TimeUnit.SECONDS))
                    p.addLast(Pipe.FRAME, FrameCodec())
                    ch.attr(ViaSetup.LOGIN_HOOKS).set(LoginHooks26(ch))
                    ch.attr(ViaSetup.DIALOG_HOOKS).set(object : ViaSetup.DialogHooks {
                        override fun action(action: String, value: String) = events.onDialogAction(action, value)
                        override fun window(window: ServerWindow?) = showWindow(window)
                    })
                    val user = ViaChannelInitializer.createUserConnection(ch, true)
                    viaUser = user
                    p.addLast(Pipe.VIA, SafeViaCodec(user, log) { events.onInfo(it) })
                    p.addLast(Pipe.HANDLER, Handler())
                }
            })
        log.i("접속 시도: ${target.connectHost}:${target.connectPort} (서버 버전 ${serverVersion.name})")
        bootstrap.connect(target.connectHost, target.connectPort).addListener(ChannelFutureListener { f ->
            if (!f.isSuccess) {
                finish(CloseReason.Lost(tr("접속 실패: ${describe(f.cause())}", "Connection failed: ${describe(f.cause())}")))
            } else {
                channel = f.channel()
                if (closed.get()) f.channel().close()
            }
        })
    }

    /** 사용자가 끊음 */
    fun disconnect() {
        closeReason = CloseReason.User
        val ch = channel
        if (ch == null) finish(CloseReason.User) else ch.close()
    }

    /** 채팅 또는 명령어(/로 시작) 보내기 */
    fun sendChat(text: String): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY || !ch.isActive) return false
        val msg = text.trim()
        if (msg.isEmpty()) return false
        ch.eventLoop().execute {
            if (msg.startsWith("/")) {
                send(PlayOut.CHAT_COMMAND) { it.writeMcString(msg.substring(1).take(32767)) }
            } else {
                val offset = pendingChatAcks
                pendingChatAcks = 0
                send(PlayOut.CHAT) {
                    it.writeMcString(msg.take(256))
                    it.writeLong(System.currentTimeMillis())
                    it.writeLong(random.nextLong())
                    it.writeBoolean(false) // 서명 없음
                    it.writeVarInt(offset)
                    it.writeZero(3) // 확인한 메시지 비트셋(20비트)
                }
            }
        }
        return true
    }

    /**
     * 게임에서 Tab 을 누른 것처럼 서버에 명령어 후보를 묻는다. 결과는 Netty 스레드에서 [callback] 으로 온다.
     * 3초 안에 답이 없으면 null.
     */
    fun requestSuggestions(text: String, callback: (CommandSuggestions?) -> Unit): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY || !ch.isActive) return false
        ch.eventLoop().execute {
            val id = nextSuggestionId++
            pendingSuggestions[id] = callback
            send(PlayOut.COMMAND_SUGGESTION) {
                it.writeVarInt(id)
                it.writeMcString(text.take(32500))
            }
            ch.eventLoop().schedule({ pendingSuggestions.remove(id)?.invoke(null) }, 3, TimeUnit.SECONDS)
        }
        return true
    }

    private fun finish(reason: CloseReason) {
        if (!closed.compareAndSet(false, true)) return
        positionTask?.cancel(false)
        channel?.let { if (it.isOpen) it.close() }
        endNpcJob(NpcUse.NOT_READY)
        events.onClosed(reason)
    }

    /** 틱 안에서 보낸 패킷을 모아 두었다가 틱 끝에 한 번에 내보내는 중인지 (이벤트 루프에서만) — [scheduleTick] */
    private var batching = false

    private fun send(id: Int, body: (ByteBuf) -> Unit = {}) {
        val ch = channel ?: return
        val buf = ch.alloc().buffer()
        buf.writeVarInt(id)
        body(buf)
        val sent = if (batching && ch.eventLoop().inEventLoop()) ch.write(buf) else ch.writeAndFlush(buf)
        sent.addListener(ChannelFutureListener { f ->
            if (f.isSuccess) return@ChannelFutureListener
            val cause = f.cause()
            // 접속 중(플레이 단계)에 보낸 패킷 하나가 ViaVersion 변환에서 실패한 것이면(아이템 사용·메뉴 클릭 등)
            // 받는 쪽처럼 그 패킷만 버리고 잠수는 이어 간다. 네트워크 오류나 로그인 단계 실패는 예전처럼 연결을 닫는다
            if (state == State.PLAY && cause !is IOException) {
                log.w("보내는 패킷 0x${Integer.toHexString(id)} 변환 실패, 버리고 계속합니다", cause)
            } else {
                f.channel().pipeline().fireExceptionCaught(cause)
            }
        })
    }

    private inner class Handler : SimpleChannelInboundHandler<ByteBuf>() {

        override fun channelActive(ctx: ChannelHandlerContext) {
            channel = ctx.channel()
            // 핸드셰이크 (ViaVersion 이 여기서 서버 버전으로 바꿔 보낸다)
            send(0x00) {
                it.writeVarInt(ViaSetup.NATIVE_PROTOCOL)
                it.writeMcString(target.handshakeHost)
                it.writeShort(target.handshakePort)
                it.writeVarInt(if (transferIntent) 3 else 2)
            }
            state = State.LOGIN
            send(LoginOut.HELLO) {
                it.writeMcString(credentials.name)
                it.writeUuid(credentials.uuid)
            }
        }

        override fun channelInactive(ctx: ChannelHandlerContext) {
            finish(closeReason ?: CloseReason.Lost(if (joined) tr("서버와 연결이 끊어졌습니다", "Lost connection to the server") else tr("로그인 중 연결이 끊어졌습니다", "Connection lost while logging in")))
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun exceptionCaught(ctx: ChannelHandlerContext, cause: Throwable) {
            val reason = when (cause) {
                is ReadTimeoutException -> CloseReason.Lost(tr("서버 응답 없음 (${READ_TIMEOUT_SEC}초)", "Server not responding (${READ_TIMEOUT_SEC}s)"))
                is IOException -> CloseReason.Lost(tr("네트워크 오류: ${describe(cause)}", "Network error: ${describe(cause)}"))
                else -> {
                    log.e("패킷 처리 오류", cause)
                    CloseReason.Lost(tr("패킷 처리 오류: ${describe(cause)}", "Packet handling error: ${describe(cause)}"))
                }
            }
            if (closeReason == null) closeReason = reason
            ctx.close()
        }

        override fun channelRead0(ctx: ChannelHandlerContext, buf: ByteBuf) {
            val id = buf.readVarInt()
            when (state) {
                State.LOGIN -> handleLogin(ctx, id, buf)
                State.CONFIG -> handleConfig(id, buf)
                State.PLAY -> handlePlay(id, buf)
                State.HANDSHAKE -> {}
            }
        }
    }

    // ------------------------------------------------------------------ login

    private fun handleLogin(ctx: ChannelHandlerContext, id: Int, buf: ByteBuf) {
        when (id) {
            LoginIn.DISCONNECT -> kick(ChatText.fromJson(buf.readMcString()))
            LoginIn.HELLO -> handleEncryption(ctx, buf)
            LoginIn.FINISHED -> {
                val uuid = buf.readUuid()
                val name = buf.readMcString(16)
                log.i("로그인 성공: $name ($uuid)")
                // 상태를 먼저 바꾼다: ViaVersion 이 이 응답을 보내는 도중에
                // 대기시켜 둔 패킷들을 바로 넘겨주기 때문이다 (1.20.1 이하 서버)
                state = State.CONFIG
                send(LoginOut.ACK)
                sendClientInformation(ConfigOut.CLIENT_INFORMATION)
                send(ConfigOut.CUSTOM_PAYLOAD) {
                    it.writeMcString("minecraft:brand")
                    it.writeMcString("vanilla")
                }
            }
            LoginIn.COMPRESSION -> {
                val threshold = buf.readVarInt()
                setCompression(ctx.channel(), threshold)
            }
            LoginIn.CUSTOM_QUERY -> {
                val messageId = buf.readVarInt()
                send(LoginOut.CUSTOM_QUERY_ANSWER) {
                    it.writeVarInt(messageId)
                    it.writeBoolean(false) // 모르는 요청
                }
            }
            LoginIn.COOKIE_REQUEST -> {
                val key = buf.readMcString()
                send(LoginOut.COOKIE_RESPONSE) {
                    it.writeMcString(key)
                    it.writeBoolean(false)
                }
            }
        }
    }

    private fun handleEncryption(ctx: ChannelHandlerContext, buf: ByteBuf) {
        val serverId = buf.readMcString(20)
        val publicKeyBytes = buf.readByteArrayVar()
        val verifyToken = buf.readByteArrayVar()
        val shouldAuthenticate = if (buf.isReadable) buf.readBoolean() else true
        val secret = ByteArray(16).also { random.nextBytes(it) }
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKeyBytes))

        // 비정품 계정이면 세션 인증 없이 진행한다. 정품 전용 서버라면 서버가
        // "Failed to verify username" 같은 킥을 보내고, 세션이 그걸 보고 멈춘다.
        val doJoin = shouldAuthenticate && credentials.online
        if (shouldAuthenticate && !credentials.online) {
            events.onInfo(tr("서버가 암호화를 요청했지만 비정품 계정이라 인증 없이 진행합니다", "The server requested encryption, but this is an offline account, so continuing without authentication"))
        }
        val ch = ctx.channel()
        blocking.execute {
            try {
                if (doJoin) {
                    usedSessionServer = true
                    joinSession(credentials, serverHash(serverId, secret, publicKeyBytes))
                }
                val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                rsa.init(Cipher.ENCRYPT_MODE, publicKey)
                val encSecret = rsa.doFinal(secret)
                rsa.init(Cipher.ENCRYPT_MODE, publicKey)
                val encToken = rsa.doFinal(verifyToken)
                ch.eventLoop().execute {
                    send(LoginOut.KEY) {
                        it.writeByteArrayVar(encSecret)
                        it.writeByteArrayVar(encToken)
                    }
                    // 이 응답부터 양방향 암호화
                    ch.pipeline().addBefore(Pipe.FRAME, Pipe.DECRYPT, DecryptHandler(secret))
                    ch.pipeline().addBefore(Pipe.FRAME, Pipe.ENCRYPT, EncryptHandler(secret))
                }
            } catch (t: Throwable) {
                encryptionFailed(ch, t)
            }
        }
    }

    /** 세션 서버 들어가기·암호화 준비가 실패함 → 이유를 남기고 끊는다 */
    private fun encryptionFailed(ch: Channel, t: Throwable) {
        if (t is SessionJoinException) {
            closeReason = when {
                t.tokenProblem -> CloseReason.AuthFailed(t.message ?: tr("인증 실패", "Authentication failed"))
                t.rateLimited -> CloseReason.RateLimited(t.message ?: tr("모장 요청 제한", "Mojang rate limit"))
                t.serviceDown -> CloseReason.ServiceDown(t.message ?: tr("모장 인증 서버 장애", "Mojang auth server outage"))
                else -> CloseReason.Lost(t.message ?: tr("인증 실패", "Authentication failed"))
            }
        } else {
            log.e("암호화 처리 실패", t)
            closeReason = CloseReason.Lost(tr("암호화 처리 실패: ${describe(t)}", "Encryption setup failed: ${describe(t)}"))
        }
        ch.close()
    }

    /**
     * 26.4+ 서버의 로그인 (ViaBackwards 가 넘겨줌, 모두 이 채널의 네티 스레드에서 불린다).
     * 키 교환은 X25519 이고 세션 서버에는 [SessionKeys26_4.authenticationDigest] 를 보낸다.
     * 암호화·압축은 서버가 켜라고 할 때 받는 쪽 먼저 켜고, 답을 보낸 뒤 보내는 쪽을 켠다 (26.3 이하는 [handleEncryption]·[setCompression]).
     */
    private inner class LoginHooks26(private val ch: Channel) : ViaSetup.LoginHooks {
        @Volatile private var keys: SessionKeys26_4? = null

        override fun keyExchange(kex: KeyExchangeProvider.KeyExchange) {
            keys = kex.sessionKeys()
            // 비정품 계정이면 세션 인증 없이 진행한다 (26.3 이하와 같음 — 정품 전용 서버면 서버가 킥한다)
            val doJoin = kex.shouldAuthenticate() && credentials.online
            if (kex.shouldAuthenticate() && !credentials.online) {
                events.onInfo(tr("서버가 암호화를 요청했지만 비정품 계정이라 인증 없이 진행합니다", "The server requested encryption, but this is an offline account, so continuing without authentication"))
            }
            if (!doJoin) {
                // 지금은 ViaBackwards 가 키 요청 패킷을 처리하는 도중이라, 그것이 끝난 뒤에 답한다
                ch.eventLoop().execute { if (ch.isActive) kex.sendResponse() }
                return
            }
            blocking.execute {
                try {
                    usedSessionServer = true
                    joinSession(credentials, kex.sessionKeys().authenticationDigest())
                    ch.eventLoop().execute { if (ch.isActive) kex.sendResponse() }
                } catch (t: Throwable) {
                    encryptionFailed(ch, t)
                }
            }
        }

        override fun applyInbound(options: Int, compressionThreshold: Int) {
            val p = ch.pipeline()
            if (options and ConnectionOptionsProvider.ENCRYPTION.toInt() != 0) {
                val k = keys ?: throw IllegalStateException("서버가 암호화를 켜라고 했지만 키 교환을 하지 않았습니다")
                p.addBefore(Pipe.FRAME, Pipe.DECRYPT, DecryptHandler(k.clientboundCipher(Cipher.DECRYPT_MODE)))
            }
            if (options and ConnectionOptionsProvider.COMPRESSION.toInt() != 0 && compressionThreshold >= 0) {
                val d = p.get(Pipe.DECOMPRESS)
                if (d is DecompressHandler) d.setCompressionThreshold(compressionThreshold)
                else p.addBefore(Pipe.VIA, Pipe.DECOMPRESS, DecompressHandler(compressionThreshold))
            }
        }

        override fun applyOutbound(options: Int, compressionThreshold: Int) {
            val p = ch.pipeline()
            if (options and ConnectionOptionsProvider.ENCRYPTION.toInt() != 0) {
                val k = keys ?: throw IllegalStateException("서버가 암호화를 켜라고 했지만 키 교환을 하지 않았습니다")
                p.addBefore(Pipe.FRAME, Pipe.ENCRYPT, EncryptHandler(k.serverboundCipher(Cipher.ENCRYPT_MODE)))
            }
            if (options and ConnectionOptionsProvider.COMPRESSION.toInt() != 0 && compressionThreshold >= 0) {
                val c = p.get(Pipe.COMPRESS)
                if (c is CompressHandler) c.setCompressionThreshold(compressionThreshold)
                else p.addBefore(Pipe.VIA, Pipe.COMPRESS, CompressHandler(compressionThreshold))
            }
        }
    }

    private fun setCompression(ch: Channel, threshold: Int) {
        val p = ch.pipeline()
        if (threshold < 0) {
            if (p.get(Pipe.DECOMPRESS) != null) p.remove(Pipe.DECOMPRESS)
            if (p.get(Pipe.COMPRESS) != null) p.remove(Pipe.COMPRESS)
            return
        }
        val d = p.get(Pipe.DECOMPRESS)
        if (d is DecompressHandler) {
            d.setCompressionThreshold(threshold)
            (p.get(Pipe.COMPRESS) as? CompressHandler)?.setCompressionThreshold(threshold)
        } else {
            p.addBefore(Pipe.VIA, Pipe.DECOMPRESS, DecompressHandler(threshold))
            p.addBefore(Pipe.VIA, Pipe.COMPRESS, CompressHandler(threshold))
        }
    }

    // ------------------------------------------------------------------ configuration

    private fun handleConfig(id: Int, buf: ByteBuf) {
        when (id) {
            ConfigIn.COOKIE_REQUEST -> cookieResponse(ConfigOut.COOKIE_RESPONSE, buf)
            ConfigIn.DISCONNECT -> kick(ChatText.fromTag(buf.readAnonymousTag()))
            ConfigIn.FINISH -> {
                state = State.PLAY // 먼저 바꿔야 Via 가 바로 넘겨주는 접속 패킷을 놓치지 않는다
                send(ConfigOut.FINISH)
            }
            ConfigIn.KEEP_ALIVE -> {
                val v = buf.readLong()
                send(ConfigOut.KEEP_ALIVE) { it.writeLong(v) }
            }
            ConfigIn.PING -> {
                val v = buf.readInt()
                send(ConfigOut.PONG) { it.writeInt(v) }
            }
            ConfigIn.RESOURCE_PACK_PUSH -> resourcePack(buf, ConfigOut.RESOURCE_PACK)
            ConfigIn.REGISTRY_DATA -> readRegistry(buf)
            ConfigIn.TRANSFER -> transfer(buf)
            ConfigIn.SELECT_KNOWN_PACKS -> {
                val count = buf.readVarInt()
                var hasCore = false
                repeat(count) {
                    val ns = buf.readMcString()
                    val packId = buf.readMcString()
                    val version = buf.readMcString()
                    if (ns == "minecraft" && packId == "core" && version == ViaSetup.NATIVE_NAME) hasCore = true
                }
                send(ConfigOut.SELECT_KNOWN_PACKS) {
                    if (hasCore) {
                        it.writeVarInt(1)
                        it.writeMcString("minecraft")
                        it.writeMcString("core")
                        it.writeMcString(ViaSetup.NATIVE_NAME)
                    } else {
                        it.writeVarInt(0)
                    }
                }
            }
        }
    }

    /**
     * 차원 종류(dimension_type) 목록에서 각 차원의 아래 끝 높이(min_y)와, 채팅 종류(chat_type)의 이름만 읽는다. 읽기만 하고 아무것도 보내지 않으므로
     * 실패해도 접속에는 영향이 없다 (그때는 예전처럼 청크 섹션 수로 짐작).
     * 바닐라 차원은 known pack 으로 내용이 생략돼 오므로 기본값을 쓴다.
     */
    private fun readRegistry(buf: ByteBuf) {
        try {
            val registry = buf.readMcString()
            if (registry == "minecraft:chat_type") {
                chatTypes = List(buf.readVarInt().coerceIn(0, 4096)) { buf.readMcString().also { if (buf.readBoolean()) buf.readAnonymousTag() } }
                return
            }
            if (registry != "minecraft:dimension_type") return
            val entries = ArrayList<Int?>()
            repeat(buf.readVarInt().coerceIn(0, 4096)) {
                val name = buf.readMcString()
                val tag = if (buf.readBoolean()) buf.readAnonymousTag() else null
                val minY = (tag as? com.viaversion.nbt.tag.CompoundTag)?.getNumberTag("min_y")?.asInt() ?: VANILLA_MIN_Y[name]
                entries.add(minY)
            }
            dimensionMinY.clear()
            dimensionMinY.addAll(entries)
        } catch (t: Exception) {
            log.w("차원·채팅 종류 정보를 읽지 못했습니다 (월드 높이는 짐작으로 처리)", t)
        }
    }

    // ------------------------------------------------------------------ 체력·허기

    @Volatile private var selfEntityId = Int.MIN_VALUE

    /** 지금 체력·허기 (화면이 읽음). 처음 체력 패킷을 받기 전에는 기본값 */
    @Volatile var vitals = Vitals(health = 20f)
        private set
    @Volatile private var vitalsKnown = false

    /** 체력 패킷을 한 번이라도 받았으면 지금 상태, 아니면 null */
    val currentVitals: Vitals? get() = if (vitalsKnown) vitals else null

    private fun publishVitals(v: Vitals) {
        vitals = v
        vitalsKnown = true
        events.onVitals(v)
    }

    /**
     * 속성 갱신 중 내 최대 체력(max_health, 1.21.4 속성 번호 18)과 손이 닿는 거리, NPC 의 크기(scale)만 읽는다.
     * 서버·플러그인이 최대 체력을 바꾼 경우(하트 5칸, 20칸 등)를 그대로 보여 주기 위해 기본값 + 수정치를 바닐라와 같은 순서로 계산한다.
     */
    private fun readAttributes(buf: ByteBuf) {
        try {
            val id = buf.readVarInt()
            val mine = id == selfEntityId
            if (!mine && !world.npcs.knows(id)) return
            repeat(buf.readVarInt().coerceIn(0, 256)) {
                val attr = buf.readVarInt()
                val base = buf.readDouble()
                var add = 0.0
                var mulBase = 0.0
                var mulTotal = 1.0
                repeat(buf.readVarInt().coerceIn(0, 1024)) {
                    buf.readMcString() // 수정치 이름
                    val amount = buf.readDouble()
                    when (buf.readByte().toInt()) {
                        0 -> add += amount
                        1 -> mulBase += amount
                        2 -> mulTotal *= 1.0 + amount
                    }
                }
                val withAdd = base + add
                val value = (withAdd + withAdd * mulBase) * mulTotal
                if (!mine) {
                    if (attr == ATTR_SCALE) world.npcs.scale(id, value)
                } else if (attr == ATTR_MAX_HEALTH) {
                    val max = value.toFloat()
                    if (max > 0f && max.isFinite()) publishVitals(vitals.copy(maxHealth = max))
                } else if (attr == ATTR_BLOCK_REACH) {
                    // 실제 게임처럼 0~64 로 묶고, 크리에이티브(5)·서버가 늘린 값이어도 서바이벌 리치(4.5)를 넘지 않는다
                    if (!value.isNaN()) reach = minOf(DoorTargeting.SURVIVAL_REACH, value.coerceIn(0.0, 64.0))
                } else if (attr == ATTR_ENTITY_REACH) {
                    if (!value.isNaN()) npcReach = minOf(NpcTargeting.REACH, value.coerceIn(0.0, 64.0))
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * 엔티티 정보 중 내 흡수 체력(노란 하트, 플레이어 15번 칸 float)과 NPC 로 보이는 것의 이름표·크기·자세를 읽는다. 1.21.4 형식.
     * 앞 칸을 건너뛰다 모르는 복잡한 형식(아이템·입자 등)을 만나면 그만 읽는다 (그 뒤의 것만 못 볼 뿐 접속엔 영향 없음).
     */
    private fun readEntityData(buf: ByteBuf) {
        try {
            val id = buf.readVarInt()
            val mine = id == selfEntityId
            if (!mine && !world.npcs.knows(id)) return
            while (buf.isReadable) {
                val index = buf.readUnsignedByte().toInt()
                if (index == 0xFF) return
                val value: Any? = when (buf.readVarInt()) {
                    0 -> buf.readByte().toInt()
                    8 -> buf.readBoolean()
                    1, 12, 14, 15, 20, 21, 22, 27, 28 -> buf.readVarInt() // varint 류
                    2 -> buf.readVarLong()
                    3 -> buf.readFloat()
                    4 -> buf.readMcString()
                    5 -> ChatText.fromTag(buf.readAnonymousTag()).plain
                    6 -> if (buf.readBoolean()) ChatText.fromTag(buf.readAnonymousTag()).plain else null
                    9 -> buf.skipBytes(12) // 회전 (float 3개)
                    29 -> buf.skipBytes(4).readFloat().also { buf.skipBytes(4) } // 벡터: 가운데(위로 옮김)만
                    10 -> buf.skipBytes(8) // 위치
                    11 -> if (buf.readBoolean()) buf.skipBytes(8) else null
                    13 -> if (buf.readBoolean()) buf.skipBytes(16) else null
                    16 -> buf.readAnonymousTag()
                    30 -> buf.skipBytes(16) // 쿼터니언
                    18 -> if (buf.readVarInt() != 0) return else null // 효과 입자 목록: 빈 목록(효과가 끝남)만 건너뛸 수 있음
                    19 -> repeat(3) { buf.readVarInt() } // 주민의 차림
                    else -> return
                }
                if (!mine) world.npcs.data(id, index, value)
                else if (index == META_ABSORPTION && value is Float) publishVitals(vitals.copy(absorption = value.coerceAtLeast(0f)))
            }
        } catch (_: Exception) {
        }
    }

    /** ViaBackwards 가 사람 모양으로 바꿔 보낸 마네킹(1.21.9 부터의 NPC 전용 엔티티)인지 */
    private fun isMannequin(id: Int): Boolean = try {
        viaUser?.getEntityTracker<EntityTracker>(Protocol1_21_9To1_21_7::class.java)?.entity(id)?.has(MannequinData::class.java) == true
    } catch (_: Exception) {
        false
    }

    private fun applyDimension(type: Int?) {
        world.setDimensionMinY(type?.let { dimensionMinY.getOrNull(it) })
    }

    // ------------------------------------------------------------------ play

    private fun handlePlay(id: Int, buf: ByteBuf) {
        when (id) {
            PlayIn.LOGIN -> {
                leave()
                try {
                    selfEntityId = buf.readInt() // 내 엔티티 번호 (최대 체력 속성·흡수 체력을 내 것만 골라 읽는 데 씀)
                    buf.readBoolean() // 하드코어
                    repeat(buf.readVarInt()) { buf.readMcString() } // 월드 목록
                    buf.readVarInt(); buf.readVarInt(); buf.readVarInt() // 최대 인원, 시야, 시뮬레이션 거리
                    buf.readBoolean(); buf.readBoolean(); buf.readBoolean()
                    applyDimension(buf.readVarInt()) // 차원 종류 → 월드 아래 끝 높이
                    worldName = buf.readMcString()
                    worldSeed = buf.readLong()
                } catch (_: Exception) {
                }
                // 서버(프록시가 옮긴 새 서버도)는 설정 단계에서 다이얼로그 태그를 보낸다 → 들어갔다고 알리기 전에 서버 메뉴가 있는지
                refreshServerMenu()
                if (!joined) {
                    joined = true
                    events.onJoined()
                }
                sneakTold = false // 프록시가 다른 서버로 옮긴 것일 수 있다 — 새 서버는 웅크림을 모르므로 다음 틱에 다시 알린다
                // 새 서버(또는 새 캐릭터)는 리치 속성을 기본값부터 다시 보낸다. 누르던 문은 버린다 (든 칸은 새 서버가 알려 줌)
                reach = DoorTargeting.SURVIVAL_REACH
                npcReach = NpcTargeting.REACH
                // 엔티티 번호는 서버마다 따로다 — 앞 서버의 사람·NPC 를 새 서버의 것으로 알면 안 된다
                world.players.clear()
                world.npcs.clear()
                doorJob = null
                endNpcJob(NpcUse.NOT_READY)
                doorJobActive.set(false)
                lookHold = 0
                pendingUnstash.clear()
                dropTape()
                fastTick = false
                needPlayerLoaded = true
                startPositionReminder()
            }
            PlayIn.KEEP_ALIVE -> {
                val v = buf.readLong()
                send(PlayOut.KEEP_ALIVE) { it.writeLong(v) }
            }
            PlayIn.PING -> {
                val v = buf.readInt()
                send(PlayOut.PONG) { it.writeInt(v) }
            }
            PlayIn.PLAYER_POSITION -> teleport(buf)
            PlayIn.SET_ENTITY_MOTION -> {
                // 서버가 정해 준 속도 (피격 넉백·밀치기·튕겨 내기). 내 것만 받는다. 단위는 1/8000 칸/틱
                try {
                    if (buf.readVarInt() == selfEntityId) {
                        body.knock(buf.readShort() / 8000.0, buf.readShort() / 8000.0, buf.readShort() / 8000.0)
                        wakeTicks()
                    }
                } catch (_: Exception) {
                }
            }
            PlayIn.EXPLODE -> {
                // 폭발: 위치 뒤에 플레이어 넉백이 들어 있을 수 있다 (있으면 지금 속도에 더한다). 뒤쪽의 파티클·소리는 읽지 않는다
                try {
                    buf.skipBytes(24)
                    if (buf.readBoolean()) {
                        body.push(buf.readDouble(), buf.readDouble(), buf.readDouble())
                        wakeTicks()
                    }
                } catch (_: Exception) {
                }
            }
            PlayIn.DISCONNECT -> kick(ChatText.fromTag(buf.readAnonymousTag()))
            PlayIn.SYSTEM_CHAT -> {
                val content = ChatText.fromTag(buf.readAnonymousTag())
                val overlay = buf.readBoolean()
                if (!overlay && content.plain.isNotBlank()) events.onChat(content, true)
            }
            PlayIn.PLAYER_CHAT -> playerChat(buf)
            PlayIn.DISGUISED_CHAT -> {
                val message = ChatText.fromTag(buf.readAnonymousTag())
                events.onChat(chatLine(readChatType(buf), buf, message), false)
            }
            PlayIn.RESOURCE_PACK_PUSH -> resourcePack(buf, PlayOut.RESOURCE_PACK)
            PlayIn.SET_HEALTH -> {
                // 서버가 숫자가 아닌 값(NaN·무한대)을 보내도 화면·저장 형식이 깨지지 않게 고친다
                val health = buf.readFloat().let { if (it.isFinite()) it else 0f }
                val food = buf.readVarInt()
                val saturation = buf.readFloat().let { if (it.isFinite()) it else 0f }
                publishVitals(vitals.copy(health = health, food = food, saturation = saturation))
                if (health <= 0f) {
                    // 죽으면 웅크리기가 꺼진다. 머리 위가 막힌 자리여도 꺼진다 (다음 틱에 서버에 알림)
                    sneakWanted = false
                    body.sneaking = false
                    scheduleRespawn()
                } else {
                    respawnPending = false
                }
            }
            PlayIn.UPDATE_ATTRIBUTES -> readAttributes(buf)
            PlayIn.SET_ENTITY_DATA -> readEntityData(buf)
            PlayIn.PLAYER_COMBAT_KILL -> {
                buf.readVarInt()
                val death = DeathMessages.parse(buf.readAnonymousTag())
                // 바닐라 서버는 같은 사망 메시지를 채팅으로도 보내므로, 서버가 메시지를 비워 보낸 경우에만 안내 줄을 남긴다
                // (자세한 내용은 화면 위 사망 알림 줄·상태 탭에 나옴)
                if (death.message.isNullOrBlank()) events.onInfo(tr("☠ 사망했습니다 · ${death.describe()}", "☠ You died · ${death.describe()}"))
                events.onDeath(death)
                scheduleRespawn()
            }
            PlayIn.RESPAWN -> {
                leave()
                var dimType: Int? = null
                try {
                    dimType = buf.readVarInt()
                    worldName = buf.readMcString()
                    worldSeed = buf.readLong()
                } catch (_: Exception) {
                }
                world.clear()
                applyDimension(dimType)
                // 리스폰하면 새 캐릭터라 흡수 체력(노란 하트)은 0 에서 시작한다 (서버는 기본값 0 을 따로 보내지 않음)
                if (vitalsKnown && vitals.absorption > 0f) publishVitals(vitals.copy(absorption = 0f))
                dropMenu()
                body.stop()
                cancelDoorJob()
                endNpcJob(NpcUse.NO_NPC)
                sneakTold = false // 리스폰하면 서버 쪽은 새 캐릭터다 — 웅크린 채라면 다시 알린다
                needPlayerLoaded = true
                respawnPending = false
            }
            PlayIn.CHUNK_BATCH_FINISHED -> send(PlayOut.CHUNK_BATCH_RECEIVED) { it.writeFloat(10f) }
            PlayIn.START_CONFIGURATION -> {
                leave()
                world.clear()
                positionTask?.cancel(false)
                fastTick = false // 틱을 끊었다 — 켜진 채로 두면 다시 들어왔을 때 깨우기가 먹지 않는다
                hasPosition = false
                moveState = null
                state = State.CONFIG
                endNpcJob(NpcUse.NOT_READY)
                dropTape()
                dropMenu()
                // 이 패킷을 다 처리한 뒤에 답한다: 1.20.1 이하 서버가 LOGIN 을 또 보내면(프록시의 서버 이동) ViaVersion 이 이 패킷을 만들어 건네는데,
                // 건네는 도중에 바로 답하면 ViaVersion 이 아직 답을 기다리지 않아서 그 뒤로 아무것도 오지 않는다
                channel?.eventLoop()?.execute { send(PlayOut.CONFIGURATION_ACKNOWLEDGED) }
            }
            PlayIn.COOKIE_REQUEST -> cookieResponse(PlayOut.COOKIE_RESPONSE, buf)
            PlayIn.TRANSFER -> transfer(buf)
            PlayIn.LEVEL_CHUNK -> {
                val cx = buf.readInt()
                val cz = buf.readInt()
                buf.readAnonymousTag() // heightmaps
                val size = buf.readVarInt()
                world.loadChunk(cx, cz, buf.readSlice(size))
            }
            PlayIn.FORGET_CHUNK -> {
                val cz = buf.readInt()
                val cx = buf.readInt()
                world.unload(cx, cz)
            }
            PlayIn.BLOCK_UPDATE -> {
                val v = buf.readLong()
                world.setBlock((v shr 38).toInt(), (v shl 52 shr 52).toInt(), (v shl 26 shr 38).toInt(), buf.readVarInt())
            }
            PlayIn.SECTION_BLOCKS_UPDATE -> {
                val v = buf.readLong()
                val sx = (v shr 42).toInt()
                val sy = (v shl 44 shr 44).toInt()
                val sz = (v shl 22 shr 42).toInt()
                val n = buf.readVarInt()
                repeat(n) {
                    val e = buf.readVarLong()
                    val local = (e and 0xFFF).toInt()
                    world.setBlock((sx shl 4) + ((local shr 8) and 15), (sy shl 4) + (local and 15), (sz shl 4) + ((local shr 4) and 15), (e ushr 12).toInt())
                }
            }
            PlayIn.ADD_ENTITY -> {
                val id = buf.readVarInt()
                val uuid = buf.readUuid()
                val type = buf.readVarInt()
                val ex = buf.readDouble()
                val ey = buf.readDouble()
                val ez = buf.readDouble()
                // 같은 번호가 다시 오면 새로 나타난 것이다 (변환기가 마네킹의 이름을 알게 되면 지웠다가 다시 만든다)
                world.players.remove(id)
                val npc = world.npcs.add(id, uuid, type, ex, ey, ez, isMannequin(id), players[uuid])
                if (type == PLAYER_ENTITY_TYPE && !npc) world.players[id] = World.Entity(id, uuid, ex, ey, ez)
            }
            PlayIn.MOVE_ENTITY_POS, PlayIn.MOVE_ENTITY_POS_ROT -> {
                val n = buf.readVarInt()
                val dx = buf.readShort() / 4096.0
                val dy = buf.readShort() / 4096.0
                val dz = buf.readShort() / 4096.0
                val e = world.players[n]
                if (e != null) {
                    e.x += dx
                    e.y += dy
                    e.z += dz
                } else {
                    world.npcs.move(n, dx, dy, dz)
                }
            }
            PlayIn.TELEPORT_ENTITY, PlayIn.ENTITY_POSITION_SYNC -> {
                val n = buf.readVarInt()
                val e = world.players[n]
                val old = if (e != null) doubleArrayOf(e.x, e.y, e.z) else world.npcs.at(n)
                if (old != null) {
                    val nx = buf.readDouble()
                    val ny = buf.readDouble()
                    val nz = buf.readDouble()
                    buf.skipBytes(24 + 8) // 속도, 방향
                    val rel = if (id == PlayIn.TELEPORT_ENTITY && buf.readableBytes() >= 5) buf.readInt() else 0
                    val ex = if (rel and 1 != 0) old[0] + nx else nx
                    val ey = if (rel and 2 != 0) old[1] + ny else ny
                    val ez = if (rel and 4 != 0) old[2] + nz else nz
                    if (e != null) {
                        e.x = ex
                        e.y = ey
                        e.z = ez
                    } else {
                        world.npcs.place(n, ex, ey, ez)
                    }
                }
            }
            PlayIn.REMOVE_ENTITIES -> {
                val n = buf.readVarInt()
                repeat(n) {
                    val gone = buf.readVarInt()
                    world.players.remove(gone)
                    world.npcs.remove(gone)
                }
            }
            PlayIn.SET_PASSENGERS -> {
                // NPC 에 얹힌 이름 글자 (서버는 얹힌 것의 자리를 따로 알려 주지 않는다)
                val vehicle = buf.readVarInt()
                val n = buf.readVarInt()
                if (n in 0..buf.readableBytes()) world.npcs.ride(vehicle, IntArray(n) { buf.readVarInt() }, vehicle == selfEntityId || world.players.containsKey(vehicle))
            }
            UPDATE_TAGS -> refreshServerMenu() // 서버가 데이터팩을 다시 읽음 (/reload)
            PlayIn.OPEN_SCREEN -> {
                val wid = buf.readVarInt()
                val type = buf.readVarInt()
                if (type == MENU_MERCHANT) {
                    // 주민의 거래 창: 거래 목록은 다른 패킷으로 오고 보여 드릴 화면이 없다 → 사람이 닫은 것처럼 바로 닫는다
                    dropMenu()
                    send(PlayOut.CONTAINER_CLOSE) { it.writeVarInt(wid) }
                    events.onInfo(tr("거래 창은 아직 보여 드리지 못해 닫았습니다", "Trading windows can't be shown yet, so it was closed"))
                    return
                }
                menuId = wid
                menuType = type
                menuTitle = ChatText.fromTag(buf.readAnonymousTag())
                menuDialog = ServerDialogs.isDialogWindow(viaUser, menuId)
                if (!menuDialog) {
                    ServerDialogs.drop(viaUser)
                    showWindow(null)
                }
                menuSlots = emptyArray()
                menuAutoClicked = false
                events.onInfo(tr("서버 메뉴 열림: ${menuTitle.plain.ifBlank { "(제목 없음)" }}", "Server menu opened: ${menuTitle.plain.ifBlank { "(untitled)" }}"))
            }
            PlayIn.CONTAINER_SET_CONTENT -> {
                val wid = buf.readVarInt()
                val stateId = buf.readVarInt()
                if (wid == menuId && wid != 0) {
                    menuStateId = stateId
                    // 서버가 보낸 칸 수를 그대로 배열 크기로 쓰지 않는다 (몇 바이트로 수 GB 배열을 만들게 할 수 있음).
                    // 가장 큰 메뉴(큰 상자 54칸) + 내 인벤토리 36칸 = 90칸
                    val n = buf.readVarInt()
                    if (n < 0 || n > MAX_MENU_SLOTS) throw IllegalArgumentException(tr("메뉴 칸 수가 잘못됨 ($n)", "Invalid menu slot count ($n)"))
                    menuSlots = Array(n) { i -> readMenuItem(buf, i) }
                    scheduleMenuFlush()
                    var mirrored = false
                    for (k in menuSlots.indices) if (mirrorMenuSlot(k)) mirrored = true
                    if (mirrored) scheduleInventoryFlush()
                } else if (wid == 0) {
                    invStateId = stateId
                    invContentCount++
                    val n = buf.readVarInt()
                    if (n < 0 || n > MAX_MENU_SLOTS) throw IllegalArgumentException(tr("인벤토리 칸 수가 잘못됨 ($n)", "Invalid inventory slot count ($n)"))
                    for (i in 0 until n) {
                        val item = readMenuItem(buf, i)
                        if (i < invSlots.size) invSlots[i] = item
                    }
                    scheduleInventoryFlush()
                }
            }
            PlayIn.CONTAINER_SET_SLOT -> {
                val wid = buf.readVarInt()
                val stateId = buf.readVarInt()
                val slot = buf.readShort().toInt()
                if (wid == menuId && wid != 0 && slot in menuSlots.indices) {
                    menuStateId = stateId
                    menuSlots[slot] = readMenuItem(buf, slot)
                    scheduleMenuFlush()
                    if (mirrorMenuSlot(slot)) scheduleInventoryFlush()
                } else if (wid == 0 && slot in invSlots.indices) {
                    invStateId = stateId
                    invSlots[slot] = readMenuItem(buf, slot)
                    scheduleInventoryFlush()
                }
            }
            PlayIn.SET_PLAYER_INVENTORY -> {
                // 인벤토리 번호(0~8 핫바, 9~35 가방, 36~39 발·다리·몸통·머리, 40 왼손) → 창 칸 번호
                val idx = buf.readVarInt()
                val slot = when (idx) {
                    in 0..8 -> 36 + idx
                    in 9..35 -> idx
                    in 36..39 -> 44 - idx
                    40 -> 45
                    else -> -1
                }
                if (slot >= 0) {
                    invSlots[slot] = readMenuItem(buf, slot)
                    scheduleInventoryFlush()
                }
            }
            PlayIn.SET_HELD_SLOT -> {
                heldSlot = buf.readVarInt().coerceIn(0, 8)
                scheduleInventoryFlush()
            }
            PlayIn.CONTAINER_CLOSE -> {
                val wid = buf.readVarInt()
                if (wid == menuId) clearMenu()
            }
            PlayIn.PLAYER_INFO_UPDATE -> playerInfoUpdate(buf)
            PlayIn.PLAYER_INFO_REMOVE -> {
                val n = buf.readVarInt()
                repeat(n) {
                    val id = buf.readUuid()
                    players.remove(id)
                    listedPlayers.remove(id)
                }
                schedulePlayersFlush()
            }
            PlayIn.TAB_LIST -> {
                tabHeader = ChatText.fromTag(buf.readAnonymousTag())
                tabFooter = ChatText.fromTag(buf.readAnonymousTag())
                schedulePlayersFlush()
            }
            PlayIn.COMMAND_SUGGESTIONS -> {
                val id = buf.readVarInt()
                val start = buf.readVarInt()
                val length = buf.readVarInt()
                val count = buf.readVarInt()
                val matches = ArrayList<String>(minOf(count, 200))
                repeat(count) {
                    val m = buf.readMcString()
                    buf.readOptionalAnonymousTag() // 툴팁
                    if (matches.size < 200) matches.add(m)
                }
                pendingSuggestions.remove(id)?.invoke(CommandSuggestions(start, length, matches))
            }
        }
    }

    /** 1.21.4 플레이어 정보 갱신. 동작 비트: 0 추가, 1 채팅세션, 2 게임모드, 3 목록표시, 4 핑, 5 표시이름, 6 정렬순서, 7 모자 */
    private fun playerInfoUpdate(buf: ByteBuf) {
        val actions = buf.readUnsignedByte().toInt()
        val n = buf.readVarInt()
        repeat(n) {
            val id = buf.readUuid()
            var p = players[id]
            // 접속자 목록이 끝없이 커지지 않게 (가짜 접속자를 계속 추가하는 서버). 넘는 사람은 읽기만 하고 버린다
            val full = p == null && players.size >= MAX_TAB_PLAYERS
            if (actions and 0x01 != 0) {
                val name = buf.readMcString(16)
                var skin: String? = null
                val props = buf.readVarInt()
                repeat(props) {
                    val pn = buf.readMcString()
                    val pv = buf.readMcString()
                    if (buf.readBoolean()) buf.readMcString()
                    if (pn == "textures") skin = skinUrlFromTextures(pv)
                }
                p = PlayerInfo(id, name, null, 0, 0, skin, 0)
            }
            if (actions and 0x02 != 0 && buf.readBoolean()) {
                buf.readUuid()
                buf.readLong()
                buf.readByteArrayVar()
                buf.readByteArrayVar()
            }
            if (actions and 0x04 != 0) {
                val gm = buf.readVarInt()
                p = p?.copy(gameMode = gm)
            }
            if (actions and 0x08 != 0) {
                if (buf.readBoolean()) {
                    if (!full) listedPlayers.add(id)
                } else {
                    listedPlayers.remove(id)
                }
            }
            if (actions and 0x10 != 0) {
                val ping = buf.readVarInt()
                p = p?.copy(latencyMs = ping)
            }
            if (actions and 0x20 != 0) {
                val tag = buf.readOptionalAnonymousTag()
                p = p?.copy(displayName = tag?.let { ChatText.fromTag(it) })
            }
            if (actions and 0x40 != 0) {
                val order = buf.readVarInt()
                p = p?.copy(order = order)
            }
            if (actions and 0x80 != 0) buf.readBoolean()
            if (p != null && !full) {
                players[id] = p
                if (actions and 0x21 != 0) world.npcs.named(p)
            }
        }
        schedulePlayersFlush()
    }

    private fun skinUrlFromTextures(base64: String): String? = try {
        val json = String(java.util.Base64.getDecoder().decode(base64), Charsets.UTF_8)
        val url = com.google.gson.JsonParser.parseString(json).asJsonObject
            .getAsJsonObject("textures")?.getAsJsonObject("SKIN")?.get("url")?.asString
        // 서버가 적어 보낸 주소다: 마인크래프트 공식 스킨 서버의 것만 넘긴다
        SafeUrls.skin(url)
    } catch (_: Throwable) {
        null
    }

    /** 목록이 한꺼번에 바뀌는 경우가 많아 0.3초 모았다가 알린다 */
    private fun schedulePlayersFlush() {
        if (playersFlushPending) return
        val ch = channel ?: return
        playersFlushPending = true
        ch.eventLoop().schedule({
            playersFlushPending = false
            val list = players.values
                .filter { listedPlayers.contains(it.uuid) }
                .sortedWith(compareByDescending<PlayerInfo> { it.order }.thenBy { if (it.gameMode == 3) 1 else 0 }.thenBy { it.name.lowercase() })
            events.onPlayers(PlayerList(list, tabHeader, tabFooter))
        }, 300, TimeUnit.MILLISECONDS)
    }

    // ------------------------------------------------------------ 메뉴 (상자 GUI)

    private fun readMenuItem(buf: ByteBuf, slot: Int): MenuItem? {
        val item = com.viaversion.viaversion.api.type.types.version.VersionedTypes.V1_21_4.item.read(buf) ?: return null
        if (item.isEmpty) return null
        val data = item.dataContainer()
        val custom = data.get(com.viaversion.viaversion.api.minecraft.data.StructuredDataKey.CUSTOM_NAME)
        val itemName = data.get(com.viaversion.viaversion.api.minecraft.data.StructuredDataKey.ITEM_NAME)
        val lore = data.get(com.viaversion.viaversion.api.minecraft.data.StructuredDataKey.LORE)?.map { ChatText.fromTag(it) } ?: emptyList()
        val id = itemIdentifier(item.identifier())
        // 리소스팩 전용 글꼴로만 된 이름은 앱에서 안 보이므로 기본 아이템 이름(한국어)으로 대신한다
        val name = custom?.let { ChatText.fromTag(it) }?.takeIf { it.plain.isNotBlank() }
            ?: itemName?.let { ChatText.fromTag(it) }?.takeIf { it.plain.isNotBlank() }
            ?: ChatText.of(kr.jamsuham.core.text.ItemNames.name(id))
        return MenuItem(slot, id, item.amount(), name, lore)
    }

    private fun itemIdentifier(id: Int): String = try {
        val protocol = com.viaversion.viaversion.api.Via.getManager().protocolManager
            .getProtocol(com.viaversion.viaversion.protocols.v1_21_2to1_21_4.Protocol1_21_2To1_21_4::class.java)
        protocol?.mappingData?.fullItemMappings?.mappedIdentifier(id) ?: "item#$id"
    } catch (_: Throwable) {
        "item#$id"
    }

    /** 일반 상자 메뉴(9x1~9x6)는 줄 수 x 9 칸, 그 밖에는 전체에서 내 인벤토리 36칸을 뺀 만큼 */
    private fun containerSize(total: Int): Int = when (menuType) {
        in 0..5 -> (menuType + 1) * 9
        else -> (total - 36).coerceAtLeast(0)
    }.coerceAtMost(total)

    /**
     * 열린 메뉴 창의 아래쪽 36칸은 내 가방(27)·핫바(9)다. 메뉴가 열려 있는 동안 서버는 내 인벤토리 변화도 그 창 번호로 보내고
     * 닫을 때 창 0 으로 다시 보내 주지 않으므로, 그 칸에 들어온 아이템을 내 인벤토리(창 0)에도 적는다 (true = 적음).
     * 빈칸은 옮기지 않는다: 시험·체험 서버나 일부 메뉴 플러그인은 그 자리를 비워서 보내는데, 그대로 믿으면 손에 든 블록을
     * 빈손으로 알고 철문을 눌러 그 블록을 놓게 된다. 메뉴로 빠져나간 아이템이 인벤 탭에 남아 보이는 것은 예전과 같다
     */
    private fun mirrorMenuSlot(k: Int): Boolean {
        val item = menuSlots.getOrNull(k) ?: return false
        val n = menuSlots.size
        val start = if (menuType == MENU_CRAFTER) 9 else containerSize(n)
        if (n < start + 36 || k !in start until start + 36) return false
        val w = k - start + 9
        invSlots[w] = item.copy(slot = w)
        return true
    }

    private fun currentMenu(): Menu? {
        if (menuId <= 0) return null
        return Menu(menuId, menuTitle, containerSize(menuSlots.size), menuSlots.filterNotNull(), menuDialog)
    }

    private fun clearMenu() {
        if (menuId > 0) lastMenuClosedMs = System.currentTimeMillis()
        menuId = -1
        menuSlots = emptyArray()
        menuTold = null
        showWindow(null)
        events.onMenu(null)
    }

    /** 서버가 닫으라고 하지 않았지만 화면이 바뀌어 메뉴·서버 창이 사라짐 */
    private fun dropMenu() {
        ServerDialogs.drop(viaUser)
        if (menuId > 0) clearMenu()
    }

    /** 이벤트 루프에서: 서버 창의 그림 정보가 바뀜 */
    private fun showWindow(w: ServerWindow?) {
        if (w == null && window == null) return
        val now = System.nanoTime() / 1_000_000
        if (w == null) windowGoneMs = now
        // 닫힌 뒤 곧바로 열린 것은 앞의 창에 이어진 것 (상점의 '뒤로' → 메인 메뉴)
        else if (window == null && !(windowMine && now - windowGoneMs <= REOPEN_MS)) windowMine = now - askedAtMs <= ASKED_MS
        window = w
        events.onWindow(w)
    }

    private fun scheduleInventoryFlush() {
        if (invFlushPending) return
        val ch = channel ?: return
        invFlushPending = true
        ch.eventLoop().schedule({
            invFlushPending = false
            events.onInventory(Inventory(invSlots.filterNotNull(), heldSlot))
        }, 300, TimeUnit.MILLISECONDS)
    }

    private fun scheduleMenuFlush() {
        if (menuFlushPending) return
        val ch = channel ?: return
        menuFlushPending = true
        ch.eventLoop().schedule({
            menuFlushPending = false
            val menu = currentMenu() ?: return@schedule
            if (menu != menuTold) {
                menuTold = menu
                events.onMenu(menu)
            }
            if (!menuAutoClicked) {
                for (rule in autoClickRules) {
                    val target = rule.matches(menu) ?: continue
                    menuAutoClicked = true
                    val wid = menu.windowId
                    // 사람이 누르는 것처럼 잠깐 기다렸다 클릭
                    ch.eventLoop().schedule({
                        if (menuId == wid) {
                            events.onInfo(tr("자동 클릭: ${target.slot}번 칸 '${target.name.plain}' (규칙: ${rule.title} > ${rule.item})", "Auto click: slot ${target.slot} '${target.name.plain}' (rule: ${rule.title} > ${rule.item})"))
                            clickMenuSlot(target.slot)
                        }
                    }, 800, TimeUnit.MILLISECONDS)
                    break
                }
            }
        }, 150, TimeUnit.MILLISECONDS)
    }

    /** 네티 스레드에서: 서버 메뉴가 있는지 다시 보고 바뀌었으면 알린다 */
    private fun refreshServerMenu() {
        val user = viaUser ?: return
        val now = try {
            ServerDialogs.list(user).isNotEmpty()
        } catch (t: Throwable) {
            log.w("서버 메뉴(다이얼로그)를 확인하지 못했습니다", t)
            false
        }
        if (now != serverMenu) {
            serverMenu = now
            events.onServerMenu(now)
        }
    }

    /**
     * 서버 메뉴 열기 — 게임의 빠른 동작 키·일시 정지 화면 버튼으로 여는 다이얼로그 (1.21.6+). 서버가 띄우는 다이얼로그처럼 메뉴 창으로 열린다.
     * 열 것이 없거나 접속 중이 아니면 false. 아무 스레드에서나 불러도 된다
     */
    fun openServerMenu(): Boolean {
        val ch = channel ?: return false
        val user = viaUser ?: return false
        if (state != State.PLAY || !serverMenu) return false
        ch.eventLoop().execute {
            if (state != State.PLAY) return@execute
            try {
                if (!ServerDialogs.open(user, tr("서버 메뉴", "Server menu"))) log.w("열 서버 메뉴가 없습니다")
            } catch (t: Throwable) {
                log.w("서버 메뉴(다이얼로그)를 열지 못했습니다", t)
            }
        }
        return true
    }

    /**
     * 서버 창의 그림에서 누르기: [ServerWindow] 의 id·rev 와 누르는 번호. 결과는 [done] 으로 꼭 한 번, 아무 스레드에서나 온다 —
     * "sent" | "changed"(그사이 창이 바뀌어 누르지 않음) | "closed". 아무 스레드에서나 불러도 된다
     */
    fun pressWindow(id: Int, rev: Int, k: Int, done: (String) -> Unit) {
        val ch = channel
        val user = viaUser
        if (ch == null || user == null || closed.get() || state != State.PLAY) return done("closed")
        ch.eventLoop().execute {
            done(
                try {
                    if (closed.get() || state != State.PLAY || window == null) "closed" else ServerDialogs.press(user, id, rev, k)
                } catch (t: Throwable) {
                    log.w("서버 창의 단추를 누르지 못했습니다 (${t.javaClass.simpleName})") // 오류의 글에는 창의 내용이 통째로 들어 있기도 하다
                    "closed"
                },
            )
        }
    }

    /** 메뉴 칸 왼쪽 클릭. 아무 스레드에서나 불러도 된다 */
    fun clickMenuSlot(slot: Int): Boolean {
        val ch = channel ?: return false
        ch.eventLoop().execute {
            if (menuId <= 0 || state != State.PLAY) return@execute
            send(PlayOut.CONTAINER_CLICK) {
                it.writeVarInt(menuId)
                it.writeVarInt(menuStateId)
                it.writeShort(slot)
                it.writeByte(0) // 왼쪽 버튼
                it.writeVarInt(0) // 집기(PICKUP)
                it.writeVarInt(0) // 바뀐 칸 없음 (서버가 다시 보내 줌)
                it.writeVarInt(0) // 커서에 든 아이템 없음
            }
        }
        return true
    }

    /**
     * 인벤토리 아이템 우클릭 사용. [slot] 은 인벤토리 창 칸 번호 (36~44 핫바, 9~35 가방, 45 왼손).
     * 핫바면 그 칸을 손에 들고, 가방이면 지금 든 핫바 칸과 바꾼 뒤 사용한다. 아무 스레드에서나 불러도 된다.
     */
    fun useItem(slot: Int): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY) return false
        ch.eventLoop().execute {
            var hand = 0
            when (slot) {
                in 36..44 -> {
                    val hotbar = slot - 36
                    if (hotbar != heldSlot) {
                        send(PlayOut.SET_CARRIED_ITEM) { it.writeShort(hotbar) }
                        heldSlot = hotbar
                    }
                }
                in 9..35 -> {
                    // 가방 칸과 지금 든 핫바 칸 바꾸기 (숫자 키 누르기와 같음)
                    send(PlayOut.CONTAINER_CLICK) {
                        it.writeVarInt(0)
                        it.writeVarInt(invStateId)
                        it.writeShort(slot)
                        it.writeByte(heldSlot)
                        it.writeVarInt(2) // SWAP
                        it.writeVarInt(0)
                        it.writeVarInt(0)
                    }
                }
                45 -> hand = 1
                else -> return@execute
            }
            ch.eventLoop().schedule({
                if (state != State.PLAY) return@schedule
                send(PlayOut.USE_ITEM) {
                    it.writeVarInt(hand)
                    it.writeVarInt(useSequence++)
                    it.writeFloat(currentYaw)
                    it.writeFloat(0f)
                }
            }, 150, TimeUnit.MILLISECONDS)
        }
        return true
    }

    // ------------------------------------------------------------------ 문 우클릭 (설계 docs/superpowers/specs/2026-12-04-door-interaction-design.md)

    /**
     * 블록을 누를 수 있는 거리: 서바이벌 리치 4.5 와 서버가 보낸 block_interaction_range(속성 6) 중 작은 것.
     * 크리에이티브여도 4.5 를 넘지 않는다. 로그인 패킷을 받을 때마다 4.5 로 돌아간다
     */
    @Volatile var reach = DoorTargeting.SURVIVAL_REACH
        private set

    /**
     * 누르는 중인 문 (이벤트 루프에서만). [switchTo] 먼저 바꿔 들 핫바 칸, [restoreTo] 누르기 시작할 때 든 핫바 칸(끝나면 되돌릴 칸),
     * [stash] 핫바가 가득이라 손의 아이템을 잠깐 옮길 가방 칸(창 0 의 9~35)
     */
    private class DoorJob(val x: Int, val y: Int, val z: Int, val switchTo: Int?, val restoreTo: Int, val stash: Int? = null) {
        var phase = when {
            switchTo != null -> DOOR_SWITCH
            stash != null -> DOOR_STASH
            else -> DOOR_LOOK
        }
        var switched = false
        /** 손의 아이템이 [stash] 칸으로 옮겨진 것을 서버가 알려 줌 — 끝날 때 되돌린다 */
        var stashed = false
        /** 가방으로 옮기는 클릭을 보낼 때의 [invContentCount] */
        var contentMark = 0
        /** 서버의 답을 기다리는 사이 텔레포트·리스폰으로 그만둠 — 옮겨졌으면 누르지 않고 되돌린다 */
        var cancelled = false
        /** 우클릭을 보냈는지 — 보냈으면 끝나도 고개를 그 틱의 이동 패킷까지 문 쪽에 둔다 */
        var used = false
        var wait = 0
    }

    @Volatile private var doorJob: DoorJob? = null
    /** 누르기를 받아서 끝날 때까지 true (화면이 연달아 눌러도 하나만) */
    private val doorJobActive = AtomicBoolean(false)
    /** 우클릭을 보낸 뒤 이때까지는 다음 누르기를 받지 않는다 (실제 게임의 우클릭 간격 4틱) */
    @Volatile private var doorBusyUntil = 0L
    /** 남은 틱 동안 걷기가 바라보는 방향을 덮지 않는다 (고개를 돌린 틱과 우클릭하는 틱 — 이벤트 루프에서만) */
    private var lookHold = 0
    /** 서버에 마지막으로 보낸 회전 (이벤트 루프에서만) */
    private var sentYaw = 0f
    private var sentPitch = 0f
    /** 가방에 잠깐 옮긴 아이템 [slot] 을 핫바 [hotbar] 로 되돌리기 */
    private class Unstash(val slot: Int, val hotbar: Int)
    /** 서버 메뉴가 열려 있어 아직 못 되돌린 것 — 메뉴가 닫히고 멈춰 있을 때 되돌린다 (이벤트 루프에서만) */
    private val pendingUnstash = ArrayDeque<Unstash>()

    /** 가방을 쓰는 누르기가 아이템을 옮기지 못해 우클릭하지 않고 끝난 때 (System.currentTimeMillis, 없었으면 0) — 화면이 알림에 쓴다 */
    @Volatile var doorStashFailedAt = 0L
        private set

    /**
     * 고개를 [want] 쪽으로 — 실제 게임처럼 가까운 쪽으로 돈다: 180 도와 -180 도는 같은 쪽이고, 170 도에서 -170 도는 20 도만 돈다.
     * 각도를 그대로 넣으면 한 틱에 한 바퀴 가까이 돈 것이 되어 사람 같지 않다 (이벤트 루프에서만)
     */
    private fun turnTo(want: Float) {
        val d = (want.toDouble() - yaw) % 360
        yaw = (yaw + if (d > 180) d - 360 else if (d < -180) d + 360 else d).toFloat()
    }

    private fun eyeHeight() = if (body.sneaking) DoorTargeting.SNEAK_EYE else DoorTargeting.EYE

    /** 지금 손이 닿는 문 (화면이 0.1초마다 읽음, 아무 스레드에서나). 접속·위치·자료가 준비되지 않았으면 null */
    fun doorTarget(): DoorAim? {
        if (state != State.PLAY || !hasPosition || !Collision.loaded || !Doors.loaded) return null
        return DoorTargeting.find(world, x, y + eyeHeight(), z, reach, yaw)
    }

    /**
     * 손이 닿는 가장 가까운 문을 실제 게임처럼 우클릭한다 (철문 포함, 열지 말지는 서버가 정함):
     * 필요하면 빈 핫바 칸으로 바꿔 들고(핫바가 가득이면 손의 아이템을 가방 빈칸으로 옮기고 서버가 알려 줄 때까지 기다림)
     * → 고개를 그 문으로 → 다음 틱에 우클릭(나무·구리 문이면 팔도) → 바꿔 들었거나 옮겼으면 2틱 뒤 되돌림.
     * 아무 스레드에서나 불러도 된다 (판단은 여기서, 보내기는 이벤트 루프의 틱에서). 보내지 않으면 그 이유를 돌려준다
     */
    fun useDoor(): DoorUseResult {
        val ch = channel
        if (ch == null || state != State.PLAY || !hasPosition || !Collision.loaded || !Doors.loaded) return DoorUseResult(DoorUse.NOT_READY, null)
        if (menuId > 0) return DoorUseResult(DoorUse.MENU_OPEN, null)
        if (doorJobActive.get() || System.currentTimeMillis() < doorBusyUntil) return DoorUseResult(DoorUse.BUSY, null)
        val target = doorTarget() ?: return DoorUseResult(DoorUse.NO_DOOR, null)
        val empty = (0..8).firstOrNull { invSlots[36 + it] == null }
        val bag = (9..35).firstOrNull { invSlots[it] == null }
        // 웅크리기를 막 켰거나(다음 틱에 서버에 알림) 머리 위가 막혀 못 푼 것도 웅크린 것으로 본다.
        // 1.16 이하 서버는 인벤토리 클릭을 받아들이면 바뀐 칸을 보내지 않는다(클라이언트가 예측한다고 봄) → 가방으로 옮겼는지 알 수 없다
        val plan = DoorRules.plan(target.door.byHand, body.sneaking || sneakWanted, invSlots[36 + heldSlot] == null, invSlots[45] == null, empty,
            bag, inputMoving(), serverVersion.newerThanOrEqualTo(ProtocolVersion.v1_17))
        plan.refuse?.let { return DoorUseResult(it, target) }
        if (!doorJobActive.compareAndSet(false, true)) return DoorUseResult(DoorUse.BUSY, target)
        ch.eventLoop().execute {
            if (state != State.PLAY) {
                doorJobActive.set(false)
                return@execute
            }
            doorJob = DoorJob(target.x, target.y, target.z, plan.switchTo, heldSlot, plan.stashTo)
            wakeTicks()
        }
        return DoorUseResult(DoorUse.SENT, target, backpack = plan.stashTo != null)
    }

    /** 이동 입력(조이스틱·방향·점프)이 있는지 — 아무 스레드에서나. 녹음이 열려 있으면 마지막에 재생한 틱을 본다 */
    private fun inputMoving() = (movementInput and 0x0F) != 0 ||
        (tapePressed ?: ((movementInput and 0x10) != 0 || stickX != 0f || stickZ != 0f))

    /**
     * 인벤토리 창에서 가방 칸 [slot] 과 핫바 [hotbar] 를 바꾸고(숫자 키) 인벤토리를 닫는다 — 사람이 인벤토리를 열어 옮기고 닫을 때와 같은 패킷.
     * 바뀐 칸을 적어 보내지 않으므로 1.17 이상 서버는 바뀐 칸을 다시 보내 준다 (이벤트 루프에서만)
     */
    private fun sendSwapAndClose(slot: Int, hotbar: Int) {
        send(PlayOut.CONTAINER_CLICK) {
            it.writeVarInt(0)
            it.writeVarInt(invStateId)
            it.writeShort(slot)
            it.writeByte(hotbar)
            it.writeVarInt(2) // SWAP
            it.writeVarInt(0) // 바뀐 칸 없음
            it.writeVarInt(0) // 커서에 든 아이템 없음
        }
        send(PlayOut.CONTAINER_CLOSE) { it.writeVarInt(0) }
    }

    /** 가방에 옮긴 아이템을 되돌린다. 서버 메뉴가 열려 있으면 창 0 클릭을 서버가 받지 않으므로 닫힌 뒤로 미룬다 (이벤트 루프에서만) */
    private fun unstash(u: Unstash) {
        if (menuId > 0) {
            pendingUnstash.addLast(u)
            return
        }
        // 그사이 그 칸이 비었으면(죽어서 떨어뜨림 등) 되돌릴 것이 없다
        if (invSlots[u.slot] != null) sendSwapAndClose(u.slot, u.hotbar)
    }

    /**
     * 낮은 단계 우클릭: 그 칸·면을 주 손으로 누르고([swing] 이면 팔도 휘두름) 바로 보낸다. 고르기·리치·가림·고개 돌리기 없이 보내므로
     * 화면에서 부르지 말 것 (`harness doorvia` 가 버전 변환을 볼 때만 씀). 아무 스레드에서나 불러도 된다
     */
    fun useBlockAt(x: Int, y: Int, z: Int, face: Int, cx: Float, cy: Float, cz: Float, swing: Boolean): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY) return false
        ch.eventLoop().execute { if (state == State.PLAY) sendUseOn(x, y, z, face, cx, cy, cz, swing) }
        return true
    }

    /** 우클릭(주 손) + 팔 휘두르기. 왼손 우클릭은 보내지 않는다 — 왼손 아이템이 쓰이지 않게 (이벤트 루프에서만) */
    private fun sendUseOn(x: Int, y: Int, z: Int, face: Int, cx: Float, cy: Float, cz: Float, swing: Boolean) {
        send(PlayOut.USE_ITEM_ON) {
            it.writeVarInt(0) // 주 손
            it.writeLong(((x.toLong() and 0x3FFFFFF) shl 38) or ((z.toLong() and 0x3FFFFFF) shl 12) or (y.toLong() and 0xFFF))
            it.writeVarInt(face)
            it.writeFloat(cx); it.writeFloat(cy); it.writeFloat(cz)
            it.writeBoolean(false) // 머리가 블록 안에서 누름
            it.writeBoolean(false) // 월드 경계를 누름
            it.writeVarInt(useSequence++)
        }
        if (swing) send(PlayOut.SWING) { it.writeVarInt(0) }
    }

    /** 누르던 문의 지금 눈에서의 겨냥 (그 칸이 문이 아니게 됐거나·리치 밖·가렸으면 null) */
    private fun doorAimNow(job: DoorJob): DoorAim? =
        DoorTargeting.aimAt(world, job.x, job.y, job.z, x, y + eyeHeight(), z, reach)

    /** 틱 앞쪽(이동 전): 바꿔 들기 / 우클릭 / 되돌리기 (이벤트 루프에서만) */
    private fun doorBeforeMove() {
        val job = doorJob
        if (job == null) {
            // 미뤄 둔 되돌리기: 메뉴가 닫혔고 걷지 않을 때 (인벤토리를 열고 옮기는 것과 같은 클릭이라)
            if (pendingUnstash.isNotEmpty() && menuId <= 0 && !inputMoving()) {
                while (pendingUnstash.isNotEmpty()) unstash(pendingUnstash.removeFirst())
            }
            return
        }
        when (job.phase) {
            DOOR_STASH -> {
                val bag = job.stash ?: return endDoorJob(restore = false)
                // 고르는 사이에 메뉴가 열렸거나·그 가방 칸이 찼거나·든 칸이 바뀌었으면 그만둔다
                if (menuId > 0 || invSlots[bag] != null || heldSlot != job.restoreTo) return endDoorJob(restore = false)
                // 그사이 손이 비었으면 옮길 것 없이 누른다
                if (invSlots[36 + job.restoreTo] == null) {
                    job.phase = DOOR_LOOK
                    return
                }
                sendSwapAndClose(bag, job.restoreTo)
                job.contentMark = invContentCount
                job.wait = STASH_WAIT_TICKS
                job.phase = DOOR_STASH_WAIT
            }
            DOOR_STASH_WAIT -> {
                val bag = job.stash ?: return endDoorJob(restore = false)
                if (invSlots[36 + job.restoreTo] == null && invSlots[bag] != null) {
                    // 서버가 옮긴 결과를 보냄 → 이 틱에 고개를 돌리고 다음 틱에 빈손으로 우클릭 (그사이 그만뒀으면 바로 되돌림)
                    job.stashed = true
                    if (job.cancelled) endDoorJob(restore = true) else job.phase = DOOR_LOOK
                } else if (invContentCount != job.contentMark || --job.wait <= 0) {
                    // 서버가 막고 인벤토리를 그대로 다시 보냈거나(Paper 의 클릭 막기) 답이 없다 → 손에 아이템이 든 채라 누르지 않는다
                    if (!job.cancelled) {
                        doorStashFailedAt = System.currentTimeMillis()
                        events.onInfo(tr("손에 든 아이템을 가방으로 옮기지 못해 문을 누르지 않았습니다 (서버가 막았거나 답이 없음) — 핫바 한 칸을 비우면 누를 수 있습니다",
                            "Couldn't move the held item into the backpack, so the door wasn't clicked (the server blocked it or didn't answer) — free a hotbar slot to use it"))
                    }
                    endDoorJob(restore = false)
                }
            }
            DOOR_SWITCH -> {
                val to = job.switchTo ?: return endDoorJob(restore = false)
                // 고르는 사이에 메뉴가 열렸거나 그 칸이 찼으면 그만둔다
                if (menuId > 0 || invSlots[36 + to] != null) return endDoorJob(restore = false)
                send(PlayOut.SET_CARRIED_ITEM) { it.writeShort(to) }
                heldSlot = to
                job.switched = true
                job.phase = DOOR_LOOK
            }
            DOOR_USE -> {
                // 고개를 돌린 사이에 메뉴가 열렸거나·문이 없어졌거나·멀어졌으면 우클릭하지 않는다
                val aim = if (menuId > 0) null else doorAimNow(job)
                if (aim == null) return endDoorJob(restore = true)
                // 그사이 웅크렸거나 손에 아이템이 들어와 문 대신 아이템이 쓰일 상황이면 그만둔다
                val plan = DoorRules.plan(aim.door.byHand, body.sneaking, invSlots[36 + heldSlot] == null, invSlots[45] == null, null)
                if (plan.refuse != null) return endDoorJob(restore = true)
                sendUseOn(aim.x, aim.y, aim.z, aim.face, (aim.hitX - aim.x).toFloat(), (aim.hitY - aim.y).toFloat(), (aim.hitZ - aim.z).toFloat(), aim.door.byHand)
                job.used = true
                doorBusyUntil = System.currentTimeMillis() + DOOR_COOLDOWN_MS
                if (job.switched || job.stashed) {
                    job.phase = DOOR_RESTORE
                    job.wait = 2
                } else {
                    endDoorJob(restore = false)
                }
            }
            DOOR_RESTORE -> if (--job.wait <= 0) endDoorJob(restore = true)
        }
    }

    /** 틱 뒤쪽(이동 뒤, 이동 패킷 앞): 고개를 문으로 — 이 틱의 이동 패킷에 실린다 (이벤트 루프에서만) */
    private fun doorLook() {
        val job = doorJob ?: return
        if (job.phase != DOOR_LOOK) return
        val aim = if (menuId > 0) null else doorAimNow(job)
        if (aim == null) return endDoorJob(restore = true)
        turnTo(aim.yaw)
        pitch = aim.pitch
        lookHold = 2
        job.phase = DOOR_USE
    }

    /** 텔레포트·리스폰: 누르기를 그만둔다. 가방으로 옮기는 클릭의 답을 기다리는 중이면 답을 받은 뒤에 되돌린다 (이벤트 루프에서만) */
    private fun cancelDoorJob() {
        val job = doorJob ?: return
        if (job.phase == DOOR_STASH_WAIT) job.cancelled = true else endDoorJob(restore = true)
    }

    /**
     * 누르기를 끝낸다. [restore] 면 바꿔 든 칸을 되돌린다 — 그사이 서버·화면이 든 칸을 바꿨으면 그대로 둔다.
     * 가방으로 옮긴 아이템은 처음 든 핫바 칸으로 되돌린다 (이벤트 루프에서만)
     */
    private fun endDoorJob(restore: Boolean) {
        val job = doorJob ?: return
        doorJob = null
        if (!job.used) lookHold = 0
        if (restore && job.switched && heldSlot == job.switchTo) {
            send(PlayOut.SET_CARRIED_ITEM) { it.writeShort(job.restoreTo) }
            heldSlot = job.restoreTo
        }
        if (restore && job.stashed) job.stash?.let { unstash(Unstash(it, job.restoreTo)) }
        doorJobActive.set(false)
    }

    // ------------------------------------------------------------------ NPC 우클릭 (설계 docs/superpowers/specs/2027-01-01-npc-interaction-design.md)

    /** NPC 를 누를 수 있는 거리: 3칸과 서버가 보낸 entity_interaction_range(속성 9) 중 작은 것. 로그인 패킷을 받을 때마다 3칸으로 돌아간다 */
    @Volatile private var npcReach = NpcTargeting.REACH

    /** 누르는 중인 NPC (이벤트 루프에서만). [looked] 고개를 돌려 두었고 다음 틱에 누를 차례, [tries] 고개를 돌린 횟수 */
    private class NpcJob(val id: Int, val done: (NpcUse) -> Unit) {
        var looked = false
        var tries = 0
    }

    /** 누르기를 받아서 끝날 때까지는 문과 같은 [doorJobActive] 가 켜져 있다 — 둘을 한꺼번에 누르지 않는다 */
    private var npcJob: NpcJob? = null

    /** 지금 누를 것이 NPC 면 그 겨냥, 문이 먼저거나 아무것도 없으면 null (화면이 0.1초마다 읽음, 아무 스레드에서나) */
    fun npcTarget(): NpcAim? {
        if (state != State.PLAY || !hasPosition || !Collision.loaded) return null
        val npc = NpcTargeting.find(world, x, y + eyeHeight(), z, npcReach, yaw, pitch) ?: return null
        val door = doorTarget() ?: return npc
        return npc.takeIf { aimBefore(npc, door, yaw) }
    }

    private fun npcAimNow(id: Int) = NpcTargeting.aim(world, id, x, y + eyeHeight(), z, npcReach, yaw, pitch)

    /**
     * [id] NPC 를 실제 게임처럼 주 손으로 우클릭한다: 고개를 그 NPC 로 → 다음 틱에, 그 고개로 곧게 보아 아직 닿으면 누른다.
     * 그사이 움직여 빗나가면 다시 겨눈다(세 번까지). 손에 든 것은 그대로 둔다. 아무 스레드에서나 불러도 되고,
     * 결과는 [done] 으로 꼭 한 번 온다 (아무 스레드에서나 — 누르면 무슨 일이 일어날지는 서버가 정하므로 SENT 는 "눌렀다"까지다)
     */
    fun useNpc(id: Int, done: (NpcUse) -> Unit) {
        val ch = channel
        if (ch == null || closed.get() || state != State.PLAY || !hasPosition || !Collision.loaded) return done(NpcUse.NOT_READY)
        if (doorJobActive.get() || System.currentTimeMillis() < doorBusyUntil || !doorJobActive.compareAndSet(false, true)) return done(NpcUse.BUSY)
        ch.eventLoop().execute {
            // 받은 뒤 여기 오기 전에 다시 로그인했으면 그사이 다른 누르기가 또 받아졌을 수 있다 — 앞의 것도 답을 주고 끝낸다
            endNpcJob(NpcUse.NOT_READY)
            doorJobActive.set(true)
            npcJob = NpcJob(id, done)
            if (closed.get() || state != State.PLAY) endNpcJob(NpcUse.NOT_READY) else wakeTicks()
        }
    }

    /**
     * 낮은 단계 NPC 우클릭: 그 엔티티의 발에서 [dx]·[dy]·[dz] 떨어진 점을 바로 누른다. 고르기·리치·가림·고개 돌리기 없이 보내므로
     * 화면에서 부르지 말 것 (`harness npcvia` 가 버전 변환을 볼 때만 씀). 아무 스레드에서나 불러도 된다
     */
    fun useEntityAt(entity: Int, dx: Float, dy: Float, dz: Float, swing: Boolean): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY) return false
        ch.eventLoop().execute { if (state == State.PLAY) sendInteract(entity, dx, dy, dz, swing) }
        return true
    }

    /** 엔티티 우클릭 한 벌(주 손): 어디를 눌렀는지 적은 것 + 그냥 누른 것. 왼손은 보내지 않는다 — 플러그인이 두 번 누른 것으로 보지 않게 (이벤트 루프에서만) */
    private fun sendInteract(entity: Int, dx: Float, dy: Float, dz: Float, swing: Boolean) {
        send(PlayOut.INTERACT) {
            it.writeVarInt(entity)
            it.writeVarInt(2) // 자리를 누름
            it.writeFloat(dx); it.writeFloat(dy); it.writeFloat(dz)
            it.writeVarInt(0) // 주 손
            it.writeBoolean(body.sneaking)
        }
        send(PlayOut.INTERACT) {
            it.writeVarInt(entity)
            it.writeVarInt(0) // 우클릭
            it.writeVarInt(0) // 주 손
            it.writeBoolean(body.sneaking)
        }
        if (swing) send(PlayOut.SWING) { it.writeVarInt(0) }
    }

    /** 틱 앞쪽(이동 전): 앞 틱에 보낸 고개로 아직 닿으면 누른다 — 실제 게임처럼 그 틱의 이동 패킷보다 먼저 (이벤트 루프에서만) */
    private fun npcBeforeMove() {
        val job = npcJob ?: return
        if (!job.looked) return
        if (menuId > 0) return endNpcJob(NpcUse.MENU_OPEN)
        val hit = NpcTargeting.along(world, job.id, x, y + eyeHeight(), z, npcReach, sentYaw, sentPitch)
        when {
            hit != null -> {
                sendInteract(hit.entity, hit.dx.toFloat(), hit.dy.toFloat(), hit.dz.toFloat(), hit.swing)
                doorBusyUntil = System.currentTimeMillis() + DOOR_COOLDOWN_MS
                endNpcJob(NpcUse.SENT)
            }
            job.tries >= NPC_TRIES -> endNpcJob(NpcUse.MOVED)
            else -> job.looked = false // 이 틱에 다시 겨눈다
        }
    }

    /** 틱 뒤쪽(이동 뒤, 이동 패킷 앞): 고개를 NPC 로 — 이 틱의 이동 패킷에 실린다 (이벤트 루프에서만) */
    private fun npcLook() {
        val job = npcJob ?: return
        if (job.looked) return
        if (menuId > 0) return endNpcJob(NpcUse.MENU_OPEN)
        val aim = npcAimNow(job.id) ?: return endNpcJob(NpcUse.NO_NPC)
        turnTo(aim.yaw)
        pitch = aim.pitch
        lookHold = 2
        job.looked = true
        job.tries++
    }

    /** NPC 누르기를 끝내고 알린다. 눌렀으면 그 틱의 이동 패킷까지 고개를 그대로 둔다 (이벤트 루프에서만) */
    private fun endNpcJob(result: NpcUse) {
        val job = npcJob ?: return
        npcJob = null
        if (result != NpcUse.SENT) lookHold = 0
        doorJobActive.set(false)
        job.done(result)
    }

    /**
     * 인벤토리 아이템 버리기 (Q = 1개, Ctrl+Q = 전부). [slot] 은 인벤토리 창 칸 번호 (5~45).
     * 서버 메뉴가 열려 있으면 서버가 인벤토리 창 클릭을 받지 않으므로 false. 아무 스레드에서나 불러도 된다.
     */
    fun dropItem(slot: Int, all: Boolean): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY || menuId > 0 || slot !in 5..45) return false
        ch.eventLoop().execute {
            if (state != State.PLAY || menuId > 0) return@execute
            send(PlayOut.CONTAINER_CLICK) {
                it.writeVarInt(0)
                it.writeVarInt(invStateId)
                it.writeShort(slot)
                it.writeByte(if (all) 1 else 0)
                it.writeVarInt(4) // THROW
                it.writeVarInt(0) // 바뀐 칸 없음 (서버가 다시 보내 줌)
                it.writeVarInt(0)
            }
        }
        return true
    }

    fun closeMenu() {
        val ch = channel ?: return
        ch.eventLoop().execute { leaveMenu() }
    }

    private fun leaveMenu() {
        val wid = menuId
        if (wid <= 0) return
        // 먼저 비운다: 닫기를 보내는 그 자리에서 새 창이 열릴 수 있다 (ESC 로 닫을 수 없는 서버 창을 ViaBackwards 가 다시 연다)
        clearMenu()
        send(PlayOut.CONTAINER_CLOSE) { it.writeVarInt(wid) }
    }

    /**
     * 안 보는 서버 창 닫기 — 열어 두면 서버가 같은 창을 계속 다시 보내 데이터를 쓴다. 사용자가 연 것만: 서버가 스스로 띄운 창은 닫는 것이 '거절'일 수 있다.
     * 닫으면 위 창이 열릴 수 있으므로 3초 뒤에 또 열려 있으면 다시, 여섯 번까지. [unseen] = 아직 안 보고 있는지 (이벤트 루프에서 닫기 전마다 묻는다). 아무 스레드에서나 불러도 된다
     */
    fun closeUnseenWindow(unseen: () -> Boolean) {
        channel?.eventLoop()?.execute { closeUnseen(6, unseen) }
    }

    private fun closeUnseen(left: Int, unseen: () -> Boolean) {
        val ch = channel ?: return
        if (left == 0 || state != State.PLAY || !windowMine || window?.canClose != true || !unseen()) return
        leaveMenu()
        ch.eventLoop().schedule({ closeUnseen(left - 1, unseen) }, REOPEN_MS, TimeUnit.MILLISECONDS)
    }

    private fun teleport(buf: ByteBuf) {
        val teleportId = buf.readVarInt()
        val nx = buf.readDouble()
        val ny = buf.readDouble()
        val nz = buf.readDouble()
        val dx = buf.readDouble()
        val dy = buf.readDouble()
        val dz = buf.readDouble()
        val nyaw = buf.readFloat()
        val npitch = buf.readFloat()
        val flags = buf.readInt()
        x = if (flags and 0x01 != 0) x + nx else nx
        y = if (flags and 0x02 != 0) y + ny else ny
        z = if (flags and 0x04 != 0) z + nz else nz
        yaw = if (flags and 0x08 != 0) yaw + nyaw else nyaw
        pitch = if (flags and 0x10 != 0) pitch + npitch else npitch
        hasPosition = true
        // 텔레포트에 실린 속도: 상대 플래그(0x20·0x40·0x80)가 있으면 지금 속도에 더하고, 없으면 그 값으로 바꾼다 (보통 0 = 멈춤)
        val nvx = if (flags and 0x20 != 0) body.vx + dx else dx
        val nvy = if (flags and 0x40 != 0) body.vy + dy else dy
        val nvz = if (flags and 0x80 != 0) body.vz + dz else dz
        body.stop()
        body.knock(nvx, nvy, nvz)
        send(PlayOut.ACCEPT_TELEPORTATION) { it.writeVarInt(teleportId) }
        send(PlayOut.MOVE_PLAYER_POS_ROT) {
            it.writeDouble(x); it.writeDouble(y); it.writeDouble(z)
            it.writeFloat(yaw); it.writeFloat(pitch)
            it.writeByte(0)
        }
        sentYaw = yaw
        sentPitch = pitch
        // 누르던 문·NPC 는 그만둔다 (자리가 바뀌어 겨눈 방향이 맞지 않음). 바꿔 든 칸·가방으로 옮긴 아이템은 되돌린다
        cancelDoorJob()
        endNpcJob(NpcUse.NO_NPC)
        stepsBack = 0 // 걷던 중이었으면 이제 여기가 제자리다
        if (needPlayerLoaded) {
            needPlayerLoaded = false
            send(PlayOut.PLAYER_LOADED)
        }
        // 위치가 바뀌었으니 느린 틱이었으면 바로 깨운다
        wakeTicks()
        // ViaVersion 은 예전 버전 서버의 RESPAWN 바로 뒤에 "있던 자리 그대로"(셋 다 상대값)를 하나 끼워 넣는다 — 새 위치는 그다음에 온다
        if (!inTransit || flags and 0x07 == 0x07) return
        inTransit = false
        val from = leftFrom
        val died = leftDead
        leftFrom = null
        leftDead = false
        if (from != null) place?.let { events.onMoved(from, it, died) }
    }

    /** 지금 월드의 시드 지문 (0 = 모름) */
    private var worldSeed = 0L

    /** 죽고 아직 되살아나지 않음. 체력으로 보지 않는다 — ViaVersion 이 1.16 이하 서버의 RESPAWN 바로 앞에 체력 20 을 끼워 넣는다 */
    private var dead = false

    /** 옮겨지는 중이면 떠난 곳과, 죽어서 되살아나는 것인지 (이벤트 루프에서만) */
    private var leftFrom: Place? = null
    private var leftDead = false

    /** 월드나 서버가 바뀌었는데 새 위치는 아직 못 받음 */
    @Volatile private var inTransit = false

    /** 지금 있는 곳. 위치를 모르거나 옮겨지는 중이면 null */
    val place: Place? get() = if (hasPosition && !inTransit) Place(worldName, worldSeed, x, y, z) else null

    /** 월드나 서버가 바뀌기 시작했다. 월드 이름·위치를 버리기 전에 부른다 (이어서 또 바뀌면 처음 떠난 곳을 둔다) */
    private fun leave() {
        if (leftFrom == null) leftFrom = place
        leftDead = leftDead || dead
        dead = false
        inTransit = true
    }

    /** 바닐라 클라이언트처럼 1초마다 현재 위치를 다시 보낸다 */
    /**
     * 20틱(초당 20번) 반복. 이동 버튼을 누르고 있거나 공중에 떠 있으면 간단한 물리로 움직이고,
     * 가만히 있으면 바닐라처럼 1초마다 현재 위치를 다시 보낸다.
     */
    private fun startPositionReminder() {
        val ch = channel ?: return
        lastIdleSendMs = 0L
        ch.eventLoop().execute { scheduleTick(System.nanoTime() + TICK_NS) }
    }

    /**
     * 다음 틱을 [at] (nanoTime) 에 예약 (네티 이벤트 루프에서만 부른다).
     * 움직이거나 떨어지는 중이면 바닐라처럼 50ms(초당 20번), 땅에 가만히 서 있으면 1초에 한 번만 깨어난다.
     * 화면을 끈 잠수 중에 폰이 초당 20번씩 깨어나지 않게 해서 배터리를 아낀다 (서버에 보내는 내용은 같음: 1초마다 위치).
     *
     * 빠른 틱은 "앞 예정 + 50ms" 로 센다. 처리가 끝난 때부터 세면 틱마다 조금씩 밀려서 초당 20번이 안 되고, 먼저 걷고 있는 웹 화면이
     * 점점 앞서 나간다. 그 시각이 이미 지났으면 지금부터 다시 센다 — 밀린 틱을 몰아서 하면 서버에는 빠르게 움직이는 핵처럼 보인다.
     */
    private fun scheduleTick(at: Long) {
        val ch = channel ?: return
        positionTask?.cancel(false)
        if (!ch.isActive || closed.get()) return
        positionTask = ch.eventLoop().schedule({
            var active = false
            if (state == State.PLAY && hasPosition && ch.isActive) {
                tickedAt = System.nanoTime()
                // 이 틱에 보내는 것(이동·회전·웅크림·문)은 모아 두었다가 틱 끝 알림과 한 번에 내보낸다 — 패킷마다 따로 나가면 TCP 머리글만큼 데이터를 더 쓴다
                batching = true
                try {
                    active = tickMovement()
                } catch (t: Throwable) {
                    log.w("이동 처리 오류", t)
                } finally {
                    batching = false
                }
                // 1.21.2 부터 클라이언트는 틱이 끝날 때마다 알린다. 26.4 서버는 이 알림 사이에 위치가 두 번 오면 끊는다
                // (multiplayer.disconnect.invalid_player_movement). 그 전 서버에는 ViaVersion 이 보내지 않거나(1.9~1.21.1),
                // 움직임이 없던 틱이면 제자리 패킷으로 바꾼다(1.8 — 바닐라 클라이언트와 같음)
                send(PlayOut.CLIENT_TICK_END)
                moveState = MoveState(tape.run, tape.tick, tape.next, x, y, z, body.vx, body.vy, body.vz, body.onGround, body.sneaking, yaw)
                world.npcs.dump?.write(tapeClock(), x, y, z, world.players.values)
            }
            if (state == State.PLAY) {
                fastTick = active
                val now = System.nanoTime()
                scheduleTick(if (!active) now + IDLE_TICK_MS * 1_000_000 else if (at + TICK_NS - now > 0) at + TICK_NS else now + TICK_NS)
            }
            runAfterTape()
        }, at - System.nanoTime(), TimeUnit.NANOSECONDS)
    }

    /** 지금 50ms 틱이 돌고 있는지 (이벤트 루프에서만 읽고 쓴다) */
    private var fastTick = false

    /** 마지막으로 틱을 한 때 (nanoTime, 이벤트 루프에서만) */
    private var tickedAt = System.nanoTime() - TICK_NS

    /**
     * 이동 버튼·텔레포트·서버가 준 속도처럼 바로 움직여야 할 때 느린 틱에서 깨운다 (아무 스레드에서나).
     * 이미 50ms 틱이 도는 중이면 다음 틱이 알아서 하고, 쉬는 중이어도 앞 틱에서 50ms 는 지난 뒤에 한다 —
     * 틱을 당기면 초당 20틱을 넘어서, 서버에는 빠르게 움직이는 핵처럼 보인다.
     */
    private fun wakeTicks() {
        val ch = channel ?: return
        ch.eventLoop().execute {
            if (state != State.PLAY || fastTick) return@execute
            val now = System.nanoTime()
            scheduleTick(if (tickedAt + TICK_NS - now > 0) tickedAt + TICK_NS else now)
        }
    }

    // ------------------------------------------------------------------ 입력 녹음 (웹 화면이 먼저 걷고 보낸 틱별 입력)

    /** 이벤트 루프에서만 */
    private val tape = InputTape()

    /** 녹음이 열려 있으면 마지막에 재생한 틱에 방향·점프가 눌려 있었는지, 닫혀 있으면 null (다른 스레드가 보는 사본) */
    @Volatile private var tapePressed: Boolean? = null

    /** 마지막 틱이 끝난 순간의 몸과 녹음. 플레이 상태가 아니거나 위치를 모르면 null */
    @Volatile var moveState: MoveState? = null
        private set
        get() = field.takeUnless { closed.get() }

    /** 어느 녹음의 어느 틱까지 재생한 뒤에 할 일 (이벤트 루프에서만) */
    private class AfterTape(val run: String, val tick: Int, val action: () -> Unit)
    private val afterTape = ArrayList<AfterTape>()

    /** 멈추지 않는 시계 (컴퓨터 시각을 맞춰도 녹음이 끊기지 않게) */
    private fun tapeClock() = System.nanoTime() / 1_000_000

    /**
     * 입력 녹음의 조각을 받는다 ([InputTape.offer] 규칙). 아무 스레드에서나, 플레이 상태가 아니면 false.
     * 녹음이 열리면 그때까지의 조이스틱·점프 입력은 지우고, 닫힐 때까지 녹음만 본다.
     */
    fun offerTape(run: String, from: Int, frames: List<TapeFrame>, end: Boolean): Boolean {
        val ch = channel ?: return false
        if (state != State.PLAY || !ch.isActive || closed.get()) return false
        ch.eventLoop().execute {
            if (state != State.PLAY) return@execute
            val before = tape.run
            tape.offer(run, from, frames, end, tapeClock())
            if (tape.run != null && tape.run != before) {
                stickX = 0f
                stickZ = 0f
                movementInput = movementInput and 0x0F
            }
            syncTape()
            wakeTicks()
            runAfterTape()
        }
        return true
    }

    /**
     * [run] 녹음의 [tick] 번째 틱까지 재생한 뒤에 [action] 을 이벤트 루프에서 한 번 부른다 — 화면이 노트북보다 앞서 걸으므로,
     * 누른 순간의 자리에 노트북이 닿은 뒤에 해야 하는 일(문 누르기)에 쓴다. 이미 지났으면 바로, 오지 않아도 2초 뒤에는 부른다.
     */
    fun afterTape(run: String, tick: Int, action: () -> Unit) {
        val ch = channel ?: return action()
        ch.eventLoop().execute {
            if (state != State.PLAY || tape.played(run, tick)) return@execute action()
            val todo = AfterTape(run, tick, action)
            afterTape.add(todo)
            ch.eventLoop().schedule({ if (afterTape.remove(todo)) action() }, AFTER_TAPE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun runAfterTape() {
        if (afterTape.isEmpty()) return
        val ready = afterTape.filter { tape.played(it.run, it.tick) }
        afterTape.removeAll(ready.toSet())
        ready.forEach { it.action() }
    }

    /** 틱 밖에서 녹음이 달라졌다: 다른 스레드가 보는 값을 맞춘다 (이벤트 루프에서만) */
    private fun syncTape() {
        tapePressed = if (tape.run != null) tape.pressed else null
        moveState = moveState?.copy(run = tape.run, tick = tape.tick, next = tape.next)
    }

    /** 서버가 바뀌었다: 열려 있던 녹음을 버린다 (이벤트 루프에서만) */
    private fun dropTape() {
        tape.drop()
        syncTape()
        runAfterTape()
    }

    private var lastIdleSendMs = 0L

    // ------------------------------------------------------------------ 들어간 직후의 한두 걸음

    /** 더 갈 틱과 되돌아올 틱, 다 걸은 뒤에 할 일 (걷는 중이 아니면 null). 이벤트 루프에서만 */
    private var stepsOut = 0
    private var stepsBack = 0
    private var stepsDone: (() -> Unit)? = null

    /**
     * 북쪽으로 약 1.3칸 갔다가 딱 제자리로 돌아오고 [done] 을 부른다 (이벤트 루프에서). 아무 스레드에서나.
     * 시계가 아니라 틱으로 센다 — 시계로 누르고 떼면 틱 하나가 밀릴 때마다 0.2칸씩 어긋난다.
     * 사용자가 걷고 있거나 이미 하는 중이면 하지 않고, 도중에 사용자가 걷기 시작하면 그쪽에 맡긴다 (그때는 [done] 도 부르지 않는다).
     */
    fun stepAndBack(done: () -> Unit) {
        val ch = channel ?: return
        ch.eventLoop().execute {
            if (state != State.PLAY || stepsDone != null || tape.run != null || inputMoving()) return@execute
            stepsOut = STEP_TICKS
            stepsBack = 0
            stepsDone = done
            wakeTicks()
        }
    }

    /** 이번 틱에 누를 방향 비트 (걷는 중이 아니면 0, 이벤트 루프에서만) */
    private fun nextStep(): Int {
        val done = stepsDone ?: return 0
        when {
            tape.run != null || inputMoving() -> stepsDone = null
            !canWalk -> {} // 발밑 청크를 기다린다
            stepsOut > 0 -> { stepsOut--; stepsBack++; return 1 }
            stepsBack > 0 -> { stepsBack--; return 2 }
            else -> { stepsDone = null; done() }
        }
        return 0
    }

    /** 지금 걸을 수 있는지 (위치를 받았고, 발밑 청크와 블록 충돌 정보가 준비됨) */
    val canWalk: Boolean
        get() = hasPosition && Collision.loaded && world.isLoaded(kotlin.math.floor(x).toInt(), kotlin.math.floor(z).toInt())

    /** 이동 입력 (비트: 1 북, 2 남, 4 서, 8 동, 16 점프). 화면에서 아무 스레드나 불러도 된다. */
    @Volatile var movementInput = 0
        set(value) {
            val wake = value != 0 && field == 0
            field = value
            if (wake) wakeTicks()
        }

    /**
     * 웅크리기를 켤지 (화면에서 아무 스레드나 불러도 된다). 다음 틱에 실제 상태에 맞추고 서버에 알린다.
     * 풀려는데 머리 위가 막혀 있으면(선 키 1.8칸이 안 들어감) 다시 true 로 돌아온다.
     */
    @Volatile var sneakWanted = false
        set(value) {
            val wake = field != value
            field = value
            if (wake) wakeTicks()
        }

    @Volatile private var stickX = 0f
    @Volatile private var stickZ = 0f

    /**
     * 조이스틱 방향: [east] 동(+X)쪽, [south] 남(+Z)쪽 성분 (-1~1). 0, 0 이면 멈춤.
     * 기울기와 상관없이 바닐라 걷기 속도로 그 방향으로 걷는다. 아무 스레드나 불러도 된다.
     */
    fun setStick(east: Float, south: Float) {
        val wake = (east != 0f || south != 0f) && stickX == 0f && stickZ == 0f
        stickX = east
        stickZ = south
        if (wake) wakeTicks()
    }

    // ------------------------------------------------------------------ 데이터 사용량

    private val rxBytes = java.util.concurrent.atomic.AtomicLong()
    private val txBytes = java.util.concurrent.atomic.AtomicLong()

    /** 이 연결에서 받은 / 보낸 바이트 (마인크래프트 데이터 기준, TCP 머리글 제외) */
    val bytesReceived: Long get() = rxBytes.get()
    val bytesSent: Long get() = txBytes.get()

    private inner class TrafficCounter : io.netty.channel.ChannelDuplexHandler() {
        override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
            if (msg is ByteBuf) rxBytes.addAndGet(msg.readableBytes().toLong())
            ctx.fireChannelRead(msg)
        }

        override fun write(ctx: ChannelHandlerContext, msg: Any, promise: io.netty.channel.ChannelPromise) {
            if (msg is ByteBuf) txBytes.addAndGet(msg.readableBytes().toLong())
            ctx.write(msg, promise)
        }
    }

    /** 사용자가 마지막으로 걷거나 점프한 때 ([tapeClock]). 접속 직후의 한두 걸음([stepAndBack])은 빼고 */
    @Volatile var walkedAt: Long? = null
        private set

    val currentX: Double get() = x
    val currentY: Double get() = y
    val currentZ: Double get() = z
    val currentYaw: Float get() = yaw

    /** 한 틱 처리. 물리(이동·낙하)를 계산했거나 녹음이 열려 있으면 true (= 계속 빠른 틱이 필요) */
    private fun tickMovement(): Boolean {
        // 가방을 쓰는 누르기 동안은 인벤토리를 연 사람처럼 움직이지 않는다 (남은 속도는 그대로 줄어든다)
        val frozen = doorJob?.stash != null
        val input = if (frozen) 0 else nextStep() or movementInput
        // 녹음은 틱마다 하나만 꺼낸다. 방향 비트와 가방을 쓰는 누르기가 녹음보다 앞선다 — 그동안의 녹음 틱은 버린다
        val polled = tape.poll(tapeClock())
        tapePressed = if (tape.run != null) tape.pressed else null
        val taped = !frozen && input and 0x0F == 0
        if (taped && polled === InputTape.Poll.Wait) return tickWaiting()
        val frame = if (taped) (polled as? InputTape.Poll.Play)?.frame else null
        var dx = 0.0
        var dz = 0.0
        if (input and 1 != 0) dz -= 1.0
        if (input and 2 != 0) dz += 1.0
        if (input and 4 != 0) dx -= 1.0
        if (input and 8 != 0) dx += 1.0
        // 방향 비트가 없으면 녹음, 녹음도 없으면 조이스틱 방향 (아무 방향이나)
        if (frame != null) {
            dx = frame.dx
            dz = frame.dz
            sneakWanted = frame.sneak
        } else if (dx == 0.0 && dz == 0.0 && !frozen) {
            dx = stickX.toDouble()
            dz = stickZ.toDouble()
        }
        val wantsJump = frame?.jump ?: (input and 16 != 0)
        val moving = dx != 0.0 || dz != 0.0
        if ((moving || wantsJump) && input and 0x0F == 0) walkedAt = tapeClock()
        applySneak(moving, wantsJump)
        // 문·NPC 누르기: 우클릭은 실제 게임처럼 그 틱의 이동 패킷보다 먼저 나간다
        doorBeforeMove()
        npcBeforeMove()
        if (!body.advance(dx, dz, wantsJump, canWalk)) {
            doorLook()
            npcLook()
            val now = System.currentTimeMillis()
            val turned = yaw != sentYaw || pitch != sentPitch
            val remind = now - lastIdleSendMs >= IDLE_TICK_MS - 10
            // 가만히 있을 때: 고개를 돌렸으면 회전만(바닐라처럼), 1초 알림과 겹치면 위치·회전을 한 패킷으로
            if (remind) lastIdleSendMs = now
            if (turned && remind) {
                sendPosRot()
            } else if (turned) {
                sendRot()
            } else if (remind) {
                send(PlayOut.MOVE_PLAYER_POS) {
                    it.writeDouble(x); it.writeDouble(y); it.writeDouble(z)
                    it.writeByte(if (body.onGround) 0x01 else 0x00)
                }
            }
            if (lookHold > 0) lookHold--
            // 가방을 쓰는 누르기가 이 틱에 끝났으면 한 틱 더 빠르게 — 그동안 눌러 둔 조이스틱으로 바로 걷기 시작하게
            return doorJob != null || npcJob != null || frozen || tape.run != null
        }
        lastIdleSendMs = System.currentTimeMillis()
        // 바라보는 방향: 0 = 남(+Z), 90 = 서(-X), 180 = 북(-Z), 270 = 동(+X). 문·NPC 를 누르는 동안은 그쪽을 그대로 본다
        if (moving && lookHold == 0) turnTo(Math.toDegrees(kotlin.math.atan2(-dx, dz)).toFloat())
        doorLook()
        npcLook()
        sendPosRot()
        if (lookHold > 0) lookHold--
        return true
    }

    /**
     * 녹음의 다음 틱을 기다리는 틱: 몸은 그 자리에 두고(속도도 버리지 않는다) 문·NPC 누르기만 이어 간다.
     * 여기서 미끄러지거나 떨어지면 화면이 계산한 길과 달라진다.
     */
    private fun tickWaiting(): Boolean {
        doorBeforeMove()
        npcBeforeMove()
        doorLook()
        npcLook()
        if (yaw != sentYaw || pitch != sentPitch) sendRot()
        if (lookHold > 0) lookHold--
        return true
    }

    private fun sendRot() {
        send(PlayOut.MOVE_PLAYER_ROT) {
            it.writeFloat(yaw); it.writeFloat(pitch)
            it.writeByte(if (body.onGround) 0x01 else 0x00)
        }
        sentYaw = yaw
        sentPitch = pitch
    }

    private fun sendPosRot() {
        send(PlayOut.MOVE_PLAYER_POS_ROT) {
            it.writeDouble(x); it.writeDouble(y); it.writeDouble(z)
            it.writeFloat(yaw); it.writeFloat(pitch)
            it.writeByte(if (body.onGround) 0x01 else 0x00)
        }
        sentYaw = yaw
        sentPitch = pitch
    }

    /** 서버에 마지막으로 알린 웅크림 (이벤트 루프에서만) */
    private var sneakTold = false

    /**
     * 웅크리기 요청([sneakWanted])을 실제 상태에 맞추고 서버에 알린다 (걸을 수 없는 상태에서도 된다).
     * 풀려는데 머리 위가 막혀 있으면 켜진 채로 두고 요청을 되돌린다 — 화면의 버튼이 실제 상태를 보여 주도록.
     */
    private fun applySneak(moving: Boolean, jumping: Boolean) {
        val asked = sneakWanted
        if (body.wantSneak(asked, canWalk) != asked) sneakWanted = !asked
        // 서버에는 마지막으로 알린 것과 달라졌을 때만 보낸다 (서버가 바뀌거나 리스폰하면 sneakTold 가 꺼져서 다시 알리게 된다)
        val want = body.sneaking
        if (want == sneakTold) return
        sneakTold = want
        // 1.21.4 클라이언트는 둘 다 보낸다: 지금 누르고 있는 입력(shift 0x20, 앞으로 0x01, 점프 0x10) + 웅크리기 시작(0)/끝(1).
        // 서버 버전에 따라 어느 쪽을 쓰는지가 달라서(1.21.6 부터는 입력 쪽) ViaVersion 이 맞는 것으로 바꿔 보낸다
        send(PlayOut.PLAYER_INPUT) { it.writeByte((if (want) 0x20 else 0) or (if (moving) 0x01 else 0) or (if (jumping) 0x10 else 0)) }
        send(PlayOut.PLAYER_COMMAND) {
            it.writeVarInt(selfEntityId)
            it.writeVarInt(if (want) 0 else 1)
            it.writeVarInt(0)
        }
    }

    private fun scheduleRespawn() {
        dead = true
        if (respawnPending) return
        respawnPending = true
        val ch = channel ?: return
        events.onInfo(tr("사망해서 1초 뒤 리스폰합니다", "Died; respawning in 1 second"))
        ch.eventLoop().schedule({
            if (state == State.PLAY) send(PlayOut.CLIENT_COMMAND) { it.writeVarInt(0) }
        }, 1, TimeUnit.SECONDS)
        ch.eventLoop().schedule({ respawnPending = false }, 5, TimeUnit.SECONDS)
    }

    private fun playerChat(buf: ByteBuf) {
        buf.readUuid() // sender
        buf.readVarInt() // index
        val signed = buf.readBoolean()
        if (signed) buf.skipBytes(256)
        val plain = buf.readMcString(256)
        buf.readLong() // timestamp
        buf.readLong() // salt
        val prevCount = buf.readVarInt()
        repeat(prevCount) {
            val pid = buf.readVarInt()
            if (pid == 0) buf.skipBytes(256)
        }
        val unsigned = buf.readOptionalAnonymousTag()
        val filterType = buf.readVarInt()
        if (filterType == 2) {
            val longs = buf.readVarInt()
            buf.skipBytes(longs * 8)
        }
        val type = readChatType(buf)
        val body = if (unsigned != null) ChatText.fromTag(unsigned) else ChatText.of(plain)
        events.onChat(chatLine(type, buf, body), false)

        if (signed) {
            pendingChatAcks++
            if (pendingChatAcks > 64) {
                val n = pendingChatAcks
                pendingChatAcks = 0
                send(PlayOut.CHAT_ACK) { it.writeVarInt(n) }
            }
        }
    }

    /** 채팅 종류의 이름들 (레지스트리 minecraft:chat_type 의 차례) — 바닐라의 귓말은 여느 채팅과 종류만 다르다 */
    private var chatTypes: List<String> = emptyList()

    /** 채팅 종류의 이름, 바로 적어 보낸 종류면 그 글의 번역 키 */
    private fun readChatType(buf: ByteBuf): String? {
        val holder = buf.readVarInt()
        if (holder > 0) return chatTypes.getOrNull(holder - 1)
        var key: String? = null
        repeat(2) { i -> // chat, narration
            val k = buf.readMcString()
            if (i == 0) key = k
            val params = buf.readVarInt()
            repeat(params) { buf.readVarInt() }
            buf.readOptionalAnonymousTag()
        }
        return key
    }

    /** 종류 뒤에 이어지는 보낸 사람(과 받는 사람)을 읽어 한 줄로. 귓말은 게임과 같은 글로 ("Steve에게서 받은 귓속말: …") */
    private fun chatLine(type: String?, buf: ByteBuf, body: ChatText): ChatText {
        val name = ChatText.fromTag(buf.readAnonymousTag())
        val target = if (buf.isReadable) buf.readOptionalAnonymousTag()?.let { ChatText.fromTag(it) } else null
        return when (type) {
            "minecraft:msg_command_incoming", "commands.message.display.incoming" -> ChatText.translated("commands.message.display.incoming", name, body)
            "minecraft:msg_command_outgoing", "commands.message.display.outgoing" -> ChatText.translated("commands.message.display.outgoing", target ?: name, body)
            else -> ChatText.concat(ChatText.of("<"), name, ChatText.of("> "), body)
        }
    }

    // 주소를 바꿔 가며 끝없이 팩을 보내는 서버 대비 (접속마다 새로 센다)
    private val packLimiter = kr.jamsuham.core.pack.PackLimiter()
    private var packLimitWarned = false

    private fun resourcePack(buf: ByteBuf, responseId: Int) {
        val uuid = buf.readUuid()
        val url = buf.readMcString()
        val hash = buf.readMcString(40)
        val forced = buf.readBoolean()
        // 정한 수를 넘은 팩은 그림 글자를 받으러 가지 않는다 (서버에 보내는 응답은 아래에서 그대로)
        if (packLimiter.allow(url)) {
            events.onResourcePack(url, hash)
        } else if (!packLimitWarned) {
            packLimitWarned = true
            log.w("리소스팩 요청이 너무 많아 나머지 팩의 그림 글자는 받지 않습니다")
        }
        // 채팅에는 띄우지 않는다 (매번 나와서 거슬림). 상태 탭에 팩 주소가 보인다
        log.i("리소스팩 요청${if (forced) "(필수)" else ""} → 실제로 받지 않고 적용한 것으로 응답: $url")
        // 3 = 수락, 4 = 다운로드 완료, 0 = 적용 성공. 실제 클라이언트처럼 약간 시간차를 둔다.
        val ch = channel ?: return
        val expectedState = state
        fun reply(status: Int) {
            if (state == expectedState && ch.isActive) {
                send(responseId) {
                    it.writeUuid(uuid)
                    it.writeVarInt(status)
                }
            }
        }
        reply(3)
        ch.eventLoop().schedule({ reply(4) }, 700, TimeUnit.MILLISECONDS)
        ch.eventLoop().schedule({ reply(0) }, 1200, TimeUnit.MILLISECONDS)
    }

    private fun cookieResponse(id: Int, buf: ByteBuf) {
        val key = buf.readMcString()
        send(id) {
            it.writeMcString(key)
            it.writeBoolean(false)
        }
    }

    private fun transfer(buf: ByteBuf) {
        val host = buf.readMcString()
        val port = buf.readVarInt()
        closeReason = CloseReason.Transfer(host, port)
        channel?.close()
    }

    private fun kick(text: ChatText) {
        closeReason = CloseReason.Kicked(text, !joined)
        channel?.close()
    }

    private fun sendClientInformation(id: Int) {
        send(id) {
            it.writeMcString("ko_kr")
            it.writeByte(2) // 시야 거리 2청크 (데이터/배터리 절약)
            it.writeVarInt(0) // 채팅 모두 표시
            it.writeBoolean(true) // 채팅 색상
            it.writeByte(0x7F) // 스킨 부위
            it.writeVarInt(1) // 오른손
            it.writeBoolean(false) // 텍스트 필터링
            it.writeBoolean(true) // 서버 목록에 표시
            it.writeVarInt(2) // 파티클 최소
        }
    }

    // ------------------------------------------------------------------ session server

    private class SessionJoinException(
        message: String,
        val tokenProblem: Boolean,
        val serviceDown: Boolean = false,
        val rateLimited: Boolean = false,
    ) : Exception(message)

    private fun joinSession(c: JoinCredentials, hash: String) {
        val token = c.accessToken ?: throw SessionJoinException(tr("정품 계정이 아닙니다", "Not a premium (online-mode) account"), true)
        @Suppress("DEPRECATION")
        val conn = URL("$sessionServer/session/minecraft/join").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = "{\"accessToken\":\"${jsonEscape(token)}\",\"selectedProfile\":\"${c.uuid.toString().replace("-", "")}\",\"serverId\":\"${jsonEscape(hash)}\"}"
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code == 204 || code == 200) return
            val err = (conn.errorStream ?: conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code == 401 || code == 403) {
                throw SessionJoinException(tr("마이크로소프트 인증이 만료됐거나 거부됐습니다 ($code) - 다시 로그인해 주세요", "Microsoft authentication expired or was rejected ($code) - please sign in again"), true)
            }
            if (code == 429) {
                throw SessionJoinException(tr("모장 인증 서버가 잠깐 요청을 막았습니다 (429, 짧은 시간에 접속을 너무 자주 시도함)", "The Mojang auth server is temporarily blocking requests (429, too many join attempts in a short time)"), false, rateLimited = true)
            }
            // 오류 내용이 웹페이지(HTML)이면 길기만 하고 쓸모없으므로 상태 코드만 보여 준다
            val detail = if (err.trimStart().startsWith("<")) "" else " " + err.take(120)
            throw SessionJoinException(tr("모장 인증 서버 오류 ($code)$detail", "Mojang auth server error ($code)$detail"), false, serviceDown = code >= 500)
        } catch (e: IOException) {
            throw SessionJoinException(tr("모장 인증 서버에 연결하지 못했습니다: ${describe(e)}", "Couldn't connect to the Mojang auth server: ${describe(e)}"), false, serviceDown = true)
        } finally {
            conn.disconnect()
        }
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    companion object {
        const val READ_TIMEOUT_SEC = 30
        const val PLAYER_ENTITY_TYPE = 147 // 1.21.4 엔티티 종류 번호
        /** 바닐라 틱 50ms (움직이거나 떨어지는 중) */
        private const val TICK_NS = 50_000_000L
        /** 사용자가 한 일 뒤 이 안에 열린 서버 창은 그 일로 열린 것, 닫힌 뒤 이 안에 열린 창은 앞의 창에 이어진 것 — [closeUnseenWindow] */
        private const val ASKED_MS = 5000L
        private const val REOPEN_MS = 3000L
        /** 녹음의 차례를 기다리는 일([afterTape])을 이만큼만 기다린다 */
        private const val AFTER_TAPE_MS = 2000L
        // 문 누르기 단계
        private const val DOOR_SWITCH = 0
        private const val DOOR_LOOK = 1
        private const val DOOR_USE = 2
        private const val DOOR_RESTORE = 3
        private const val DOOR_STASH = 4
        private const val DOOR_STASH_WAIT = 5
        /** 가방으로 옮기는 클릭에 서버가 답하기를 기다리는 틱 수 (1초) */
        private const val STASH_WAIT_TICKS = 20
        /** 우클릭 뒤 다음 누르기를 받지 않는 시간 (실제 게임의 우클릭 간격 4틱) */
        private const val DOOR_COOLDOWN_MS = 200L
        /** 움직이는 NPC 를 겨눠 보는 횟수 */
        private const val NPC_TRIES = 3
        /** 들어간 직후의 한두 걸음: 한쪽으로 걷는 틱 (0.4초에 약 1.3칸) */
        private const val STEP_TICKS = 8
        /** 땅에 가만히 서 있을 때 깨어나는 간격 = 위치를 다시 보내는 간격 */
        const val IDLE_TICK_MS = 1000L

        /** 모든 연결이 같이 쓰는 Netty 스레드 */
        @Suppress("DEPRECATION")
        val group: EventLoopGroup by lazy { NioEventLoopGroup(2, DefaultThreadFactory("jamsuham-net", true)) }

        /** 세션 서버 요청처럼 오래 걸리는 작업용 */
        private val blocking = Executors.newCachedThreadPool(DefaultThreadFactory("jamsuham-io", true))

        /** 모장 세션 서버. PC 시험만 `-Djamsuham.sessionServer=http://127.0.0.1:포트` 로 가짜 인증 서버를 쓴다 */
        private val sessionServer: String
            get() = (System.getProperty("jamsuham.sessionServer") ?: "https://sessionserver.mojang.com").trimEnd('/')

        fun serverHash(serverId: String, secret: ByteArray, publicKey: ByteArray): String {
            val sha = MessageDigest.getInstance("SHA-1")
            sha.update(serverId.toByteArray(Charsets.ISO_8859_1))
            sha.update(secret)
            sha.update(publicKey)
            return BigInteger(sha.digest()).toString(16)
        }

        fun describe(t: Throwable?): String {
            if (t == null) return tr("알 수 없음", "unknown")
            val msg = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
            return msg.take(200)
        }
    }
}

/**
 * 버전 변환 중 오류가 난 패킷 하나 때문에 접속이 끊기지 않게, 그 패킷만 버리고 계속한다.
 * (ViaProxy 의 "변환 오류 무시" 옵션과 같은 방식)
 */
internal class SafeViaCodec(
    private val via: com.viaversion.viaversion.api.connection.UserConnection,
    private val log: CoreLog,
    /** 서버가 보낸 다이얼로그를 메뉴 창으로 바꾸지 못했을 때 채팅에 남길 안내 (이벤트 루프 스레드) */
    private val dialogFailed: (String) -> Unit = {},
) : ViaCodecHandler(via) {
    private companion object {
        val LOG_ALL = System.getProperty("jamsuham.viaLogAll") == "true"
        /** 시험용: 변환하지 못한 패킷의 전체 오류와 받은 바이트를 이 폴더에 남긴다 (`-Djamsuham.viaDump=<폴더>`, 한 연결에 20개까지) */
        val DUMP_DIR: java.io.File? = System.getProperty("jamsuham.viaDump")?.takeIf { it.isNotBlank() }?.let { java.io.File(it) }
    }
    private var dumps = 0
    private var lastLog = 0L
    private var suppressed = 0
    private var lastDialogNote = 0L

    override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
        val copy = if (DUMP_DIR != null && dumps < 20 && msg is ByteBuf) msg.copy() else null
        try {
            super.channelRead(ctx, msg)
        } catch (t: Throwable) {
            if (t is com.viaversion.viaversion.exception.CancelCodecException) throw t
            if (copy != null) dump(t, copy)
            val now = System.currentTimeMillis()
            if (now - lastLog > 10_000 || LOG_ALL) {
                log.w("버전 변환 중 패킷 하나를 처리하지 못해 건너뜁니다" + (if (suppressed > 0) " (그 사이 ${suppressed}개 더)" else ""), t)
                lastLog = now
                suppressed = 0
            } else {
                suppressed++
            }
            // 다이얼로그였으면 아무 일도 없던 것처럼 넘어가지 않고 채팅에 이유를 남긴다 (10초에 한 번)
            if (ServerDialogs.isFailure(t) && now - lastDialogNote > 10_000) {
                lastDialogNote = now
                dialogFailed(ServerDialogs.failureNote(t))
            }
        } finally {
            copy?.release()
        }
    }

    private fun dump(t: Throwable, bytes: ByteBuf) {
        try {
            val dir = DUMP_DIR ?: return
            dir.mkdirs()
            val raw = ByteArray(bytes.readableBytes()).also { bytes.getBytes(bytes.readerIndex(), it) }
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            val state = via.protocolInfo.serverState
            val f = java.io.File(dir, "via-${System.currentTimeMillis()}-${dumps++}.txt")
            f.writeText("state=$state\nbytes=${java.util.Base64.getEncoder().encodeToString(raw)}\n\n$sw")
            log.w("변환하지 못한 패킷을 남김: ${f.path}")
        } catch (e: Exception) {
            log.w("패킷을 남기지 못함", e)
        }
    }
}

/**
 * 서버가 준 명령어 후보. 입력한 글자의 [start] 부터 [length] 글자를 후보 하나로 바꾸면 된다.
 */
data class CommandSuggestions(val start: Int, val length: Int, val matches: List<String>) {
    fun apply(input: String, match: String): String {
        val s = start.coerceIn(0, input.length)
        val e = (start + length).coerceIn(s, input.length)
        return input.substring(0, s) + match + input.substring(e)
    }
}

/** 1.21.4 의 태그 패킷 번호 (서버 메뉴 다이얼로그 태그가 바뀌었는지 볼 때) */
private val UPDATE_TAGS = com.viaversion.viaversion.protocols.v1_21to1_21_2.packet.ClientboundPackets1_21_2.UPDATE_TAGS.id

/** 1.21.4 패킷 번호 (ViaVersion 의 ClientboundPackets1_21_2 / ServerboundPackets1_21_4 기준) */
internal object LoginIn {
    const val DISCONNECT = 0x00
    const val HELLO = 0x01
    const val FINISHED = 0x02
    const val COMPRESSION = 0x03
    const val CUSTOM_QUERY = 0x04
    const val COOKIE_REQUEST = 0x05
}

internal object LoginOut {
    const val HELLO = 0x00
    const val KEY = 0x01
    const val CUSTOM_QUERY_ANSWER = 0x02
    const val ACK = 0x03
    const val COOKIE_RESPONSE = 0x04
}

internal object ConfigIn {
    const val COOKIE_REQUEST = 0x00
    const val CUSTOM_PAYLOAD = 0x01
    const val DISCONNECT = 0x02
    const val FINISH = 0x03
    const val KEEP_ALIVE = 0x04
    const val PING = 0x05
    const val REGISTRY_DATA = 0x07
    const val RESOURCE_PACK_PUSH = 0x09
    const val TRANSFER = 0x0B
    const val SELECT_KNOWN_PACKS = 0x0E
}

/** 1.21.4 속성 번호: max_health (minecraft-data 1.21.4 attributes 기준) */
internal const val ATTR_MAX_HEALTH = 18
/** 1.21.4 속성 번호: block_interaction_range (블록을 누를 수 있는 거리, 기본 4.5) */
internal const val ATTR_BLOCK_REACH = 6
/** 1.21.4 속성 번호: entity_interaction_range (엔티티를 누를 수 있는 거리, 기본 3) */
internal const val ATTR_ENTITY_REACH = 9
/** 1.21.4 속성 번호: scale (엔티티의 크기 배율) */
internal const val ATTR_SCALE = 24
/** 메뉴 창의 최대 칸 수 (큰 상자 54 + 내 인벤토리 36, 여유 포함) */
internal const val MAX_MENU_SLOTS = 256
/** 크래프터 메뉴(crafter_3x3) 종류 번호: 결과 칸이 내 인벤토리 뒤에 있어서 내 인벤토리가 9번 칸부터 시작한다 */
internal const val MENU_CRAFTER = 7
/** 주민·떠돌이 상인의 거래 창(merchant) 종류 번호 */
internal const val MENU_MERCHANT = 19
/** 접속자 목록에 담는 최대 인원 */
internal const val MAX_TAB_PLAYERS = 2000

/** 1.21.4 플레이어 엔티티 정보에서 흡수 체력(float) 칸 번호 */
internal const val META_ABSORPTION = 15

/** known pack 으로 내용이 생략돼 오는 바닐라 차원의 아래 끝 높이 */
internal val VANILLA_MIN_Y = mapOf(
    "minecraft:overworld" to -64,
    "minecraft:overworld_caves" to -64,
    "minecraft:the_nether" to 0,
    "minecraft:the_end" to 0,
)

internal object ConfigOut {
    const val CLIENT_INFORMATION = 0x00
    const val COOKIE_RESPONSE = 0x01
    const val CUSTOM_PAYLOAD = 0x02
    const val FINISH = 0x03
    const val KEEP_ALIVE = 0x04
    const val PONG = 0x05
    const val RESOURCE_PACK = 0x06
    const val SELECT_KNOWN_PACKS = 0x07
}

internal object PlayIn {
    const val ADD_ENTITY = 0x01
    const val CONTAINER_CLOSE = 0x12
    const val CONTAINER_SET_CONTENT = 0x13
    const val CONTAINER_SET_SLOT = 0x15
    const val OPEN_SCREEN = 0x35
    const val BLOCK_UPDATE = 0x09
    const val ENTITY_POSITION_SYNC = 0x20
    const val FORGET_CHUNK = 0x22
    const val LEVEL_CHUNK = 0x28
    const val MOVE_ENTITY_POS = 0x2F
    const val MOVE_ENTITY_POS_ROT = 0x30
    const val REMOVE_ENTITIES = 0x47
    const val SET_PASSENGERS = 0x65
    const val SECTION_BLOCKS_UPDATE = 0x4E
    const val TELEPORT_ENTITY = 0x77
    const val CHUNK_BATCH_FINISHED = 0x0C
    const val PLAYER_INFO_REMOVE = 0x3F
    const val PLAYER_INFO_UPDATE = 0x40
    const val TAB_LIST = 0x74
    const val COMMAND_SUGGESTIONS = 0x10
    const val COOKIE_REQUEST = 0x16
    const val DISCONNECT = 0x1D
    const val DISGUISED_CHAT = 0x1E
    const val KEEP_ALIVE = 0x27
    const val LOGIN = 0x2C
    const val PING = 0x37
    const val PLAYER_CHAT = 0x3B
    const val PLAYER_COMBAT_KILL = 0x3E
    const val PLAYER_POSITION = 0x42
    const val RESOURCE_PACK_PUSH = 0x4B
    const val RESPAWN = 0x4C
    const val SET_HEALTH = 0x62
    const val SET_ENTITY_MOTION = 0x5F
    const val EXPLODE = 0x21
    const val SET_ENTITY_DATA = 0x5D
    const val UPDATE_ATTRIBUTES = 0x7C
    const val SET_HELD_SLOT = 0x63
    const val SET_PLAYER_INVENTORY = 0x66
    const val START_CONFIGURATION = 0x70
    const val SYSTEM_CHAT = 0x73
    const val TRANSFER = 0x7A
}

internal object PlayOut {
    const val ACCEPT_TELEPORTATION = 0x00
    const val CHAT_ACK = 0x04
    const val CHAT_COMMAND = 0x05
    const val CHAT = 0x07
    const val CHUNK_BATCH_RECEIVED = 0x09
    const val CLIENT_COMMAND = 0x0A
    const val CLIENT_TICK_END = 0x0B
    const val COMMAND_SUGGESTION = 0x0D
    const val CONFIGURATION_ACKNOWLEDGED = 0x0E
    const val CONTAINER_CLICK = 0x10
    const val SET_CARRIED_ITEM = 0x33
    const val USE_ITEM = 0x3D
    const val CONTAINER_CLOSE = 0x11
    const val COOKIE_RESPONSE = 0x13
    const val KEEP_ALIVE = 0x1A
    const val MOVE_PLAYER_POS = 0x1C
    const val MOVE_PLAYER_POS_ROT = 0x1D
    const val MOVE_PLAYER_ROT = 0x1E
    const val SWING = 0x3A
    const val USE_ITEM_ON = 0x3C
    const val INTERACT = 0x18
    const val PLAYER_COMMAND = 0x28
    const val PLAYER_INPUT = 0x29
    const val PLAYER_LOADED = 0x2A
    const val PONG = 0x2B
    const val RESOURCE_PACK = 0x2F
}
