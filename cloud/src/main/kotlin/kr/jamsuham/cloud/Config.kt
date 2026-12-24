package kr.jamsuham.cloud

import kr.jamsuham.core.net.AddressResolver
import java.io.File
import java.util.Properties

/**
 * 서버 설정 (cloud.properties). 처음 실행하면 설명이 달린 기본 파일을 만든다.
 * 시험 전용 스위치(닉네임만으로 로그인)는 설정 파일이 아니라 JVM 옵션 -Djamsu.devLogin=true 로만 켤 수 있다.
 */
class Config(val file: File) {
    private val p = Properties()

    init {
        if (!file.exists()) {
            file.absoluteFile.parentFile?.mkdirs()
            file.writeText(DEFAULT)
        }
        // 윈도우 메모장이 파일 맨 앞에 붙이는 표시(BOM)는 떼고 읽는다
        p.load(java.io.StringReader(file.readText(Charsets.UTF_8).removePrefix("\uFEFF")))
    }

    private fun str(key: String, def: String) = (p.getProperty(key) ?: def).trim()
    private fun int(key: String, def: Int) = str(key, def.toString()).toIntOrNull() ?: def
    private fun bool(key: String, def: Boolean) = str(key, def.toString()).equals("true", ignoreCase = true)

    val port = int("port", 8787)
    val bind = str("bind", "127.0.0.1")
    val dataDir: File = File(str("dataDir", "data")).let { if (it.isAbsolute) it else File(file.absoluteFile.parentFile, it.path) }
    /** 웹 서비스 전용 Azure 앱 client ID (잠수크래프트 앱의 것과 다른 앱, docs/MS_LOGIN.md "웹 서비스용 Azure 앱"). 비어 있으면 마이크로소프트 로그인을 쓸 수 없다 */
    val msClientId = str("msClientId", "")
    /**
     * 웹 서비스 주소 (예: https://jamsu.example.com). 있으면 마이크로소프트 로그인이 돌아오는 방식이 되고 돌아올 주소는 이 값 + /api/login/callback,
     * 비어 있으면 기기 코드 로그인(집 안 시험). https:// 이거나 이 컴퓨터(http://127.0.0.1·http://localhost)인 호스트의 맨 위만 받는다
     * (웹 화면·쿠키·콜백이 / 에서 시작하므로 경로가 붙은 주소는 안 된다 — 설계 6.2). 못 쓰는 값은 경고하고 비운다. 끝의 / 는 뗀다
     */
    val publicUrl: String = str("publicUrl", "").trimEnd('/').let { v ->
        if (v.isEmpty() || isTopUrl(v)) v
        else {
            Log.w("publicUrl=$v 은 쓸 수 없어 비워 둡니다 (https:// 로 시작하는 호스트의 맨 위 주소만. 예: https://jamsu.example.com)")
            ""
        }
    }
    /** 앞에 리버스 프록시(Caddy·Cloudflare 터널)를 두었는지. 켜면 이 컴퓨터 안에서 온 요청의 X-Forwarded-Proto 와 아래 헤더를 믿는다 */
    val trustProxy = bool("trustProxy", true)
    /**
     * 프록시가 실제 접속자 IP 를 적어 주는 헤더. 요청 횟수 제한에 쓴다.
     * 프록시가 직접 적는 헤더 하나만 믿어야 한다 (접속자가 마음대로 적어 보낼 수 있는 헤더를 믿으면 제한을 피하거나 남의 제한을 대신 채울 수 있다).
     *   X-Forwarded-For  = Caddy·nginx (맨 뒤에 프록시가 붙인 값을 쓴다)
     *   CF-Connecting-IP = Cloudflare 터널
     *   none             = 헤더를 믿지 않음 (프록시 없이 직접 받을 때)
     */
    val clientIpHeader = str("clientIpHeader", "X-Forwarded-For")
    /** allowlist = premium.txt 에 적힌 계정만 / open = 로그인한 누구나 */
    val premiumMode = str("premiumMode", "allowlist").lowercase()
    /** 한 회원이 동시에 잠수할 수 있는 서버 수 (예전 이름 maxSessionsPerAccount 도 읽는다) */
    val maxSessionsPerMember = int("maxSessionsPerMember", int("maxSessionsPerAccount", 2)).coerceIn(1, 50)
    /** 한 회원이 저장할 수 있는 서버 수 (예전 이름 maxServersPerAccount 도 읽는다) */
    val maxServersPerMember = int("maxServersPerMember", int("maxServersPerAccount", 20)).coerceIn(1, 200)
    /** 회원 한 명에 연결할 수 있는 마인크래프트 계정 수 */
    val maxAccountsPerMember = int("maxAccountsPerMember", 5).coerceIn(1, 20)
    /** 이용 기간이 끝난 뒤 이만큼 지나도 새 이용권이 없으면 로그인 정보·서버 목록을 지운다 (회원·기록·키는 남긴다) */
    val lapseDeleteDays = int("lapseDeleteDays", 7).coerceIn(1, 365)
    /** 운영자: 마인크래프트 UUID 를 쉼표로 (admins=). 소문자·하이픈 없는 한 모양으로 둔다 → [isAdmin] */
    val admins: Set<String> = str("admins", "").split(',').mapNotNull { canonUuid(it).takeIf { u -> u.isNotEmpty() } }.toSet()

    /** 회원의 마인크래프트 계정 uuid 들 가운데 하나라도 운영자면 */
    fun isAdmin(uuids: Collection<String>): Boolean = uuids.any { canonUuid(it) in admins }

    val maxActiveSessions = int("maxActiveSessions", 200).coerceIn(1, 5000)
    /**
     * 한 회원이 같은 마인크래프트 서버에 클라우드에서 동시에 넣을 수 있는 계정 수 (0 = 제한 없음).
     * 회원마다 센다 (3.6.4 — 예전에는 회원 구분 없이 클라우드 전체로 세어 다른 회원도 막혔다). 전체 상한은 [targetLimits]
     */
    val maxAccountsPerTarget = int("maxAccountsPerTarget", 3).coerceIn(0, 5000)
    /**
     * 서버별 클라우드 전체 상한: "주소=수" 를 쉼표로. 모든 회원·모든 접속용 서버를 합쳐 그 서버에 들어갈 수 있는 계정 수 (적지 않은 서버는 전체 상한 없음).
     * 클라우드의 모든 계정은 이 컴퓨터의 IP 하나로 나가므로, "같은 IP 접속 수 제한"이 엄한 서버(또는 운영진이 이 IP 를 허용해 준 서버)를 적는다.
     * 주소는 사용자가 적는 그대로 — 같은 서버를 다른 이름으로 적은 접속도 이 주소가 가리키는 IP:포트로 함께 센다
     */
    val targetLimits: Map<String, Int> = str("targetLimits", "").split(',').mapNotNull { part ->
        val i = part.lastIndexOf('=')
        if (i <= 0) null else part.substring(i + 1).trim().toIntOrNull()?.let { kr.jamsuham.core.cloud.Wire.addressKey(part.substring(0, i)) to it }
    }.toMap()

    /** 내부망·이 컴퓨터 주소(127.0.0.1, 192.168.x.x 등)로 접속 허용. 시험할 때만 켠다 */
    val allowPrivateTargets = bool("allowPrivateTargets", false)

    /**
     * 클라우드에서 들어갈 수 있는 마인크래프트 서버 (쉼표로. 적은 이름과 그 아래 이름 — dose.kr 이면 play.dose.kr 도, 포트는 보지 않음). null = 모두(*).
     * 클라우드의 모든 계정은 이 컴퓨터의 IP 하나로 나가서, 같은 IP 접속을 막을 수 있는 서버에는 허락 없이 들어가지 않는다 (3.11.1 사용자 결정 — 허락받은 도스온라인만).
     * 적지 않으면 도스온라인만. 시험용 [allowPrivateTargets] 를 켠 곳은 모두
     */
    val allowedTargets: List<String>? = str("allowedTargets", "").ifEmpty { if (allowPrivateTargets) "*" else "dose.kr" }
        .split(',').map(::hostOf).filter { it.isNotEmpty() }.takeIf { "*" !in it }

    /** 클라우드에서 이 주소의 서버에 들어가도 되는지 ([allowedTargets]) */
    fun allows(address: String): Boolean {
        val host = hostOf(address)
        return allowedTargets?.any { host == it || host.endsWith(".$it") } ?: true
    }

    private fun hostOf(address: String) = AddressResolver.split(address).first.lowercase().trimEnd('.')

    /** 이 프로그램(본 서버) 안에서도 잠수를 돌릴지. 접속용 서버만 쓰려면 false */
    val localWorker = bool("localWorker", true)
    /** 본 서버 안에서 돌릴 최대 잠수 수 */
    val localCapacity = int("localCapacity", maxActiveSessions).coerceIn(0, 5000)
    /** 접속용 서버(다른 컴퓨터)가 붙는 포트. 0 = 받지 않음 */
    val workerPort = int("workerPort", 0).coerceIn(0, 65535)
    val workerBind = str("workerBind", "0.0.0.0")

    /** 시험 전용: 닉네임만으로 로그인 (비정품 시험 서버용). 설정 파일로는 못 켠다 */
    val devLogin: Boolean = System.getProperty("jamsu.devLogin") == "true"

    companion object {
        /** uuid 를 비교하는 한 모양: 소문자, 하이픈 없음 (설정에 하이픈이 있든 없든 맞게) */
        fun canonUuid(s: String): String = s.trim().lowercase().replace("-", "")

        /** https://호스트[:포트] 또는 http://127.0.0.1·localhost[:포트] — 경로·물음표·# 뒤·사용자 정보가 없는 것 */
        private fun isTopUrl(v: String): Boolean = try {
            val u = java.net.URI(v)
            val local = u.scheme == "http" && (u.host == "127.0.0.1" || u.host == "localhost")
            (u.scheme == "https" || local) && !u.host.isNullOrEmpty() && u.rawUserInfo == null &&
                u.rawPath.isNullOrEmpty() && u.rawQuery == null && u.rawFragment == null
        } catch (_: java.net.URISyntaxException) {
            false
        }

        private val DEFAULT = """
            |# 잠수크래프트 클라우드 서버 설정
            |# 바꾼 뒤에는 서버를 다시 켜야 적용됩니다. (# 으로 시작하는 줄은 설명입니다)
            |
            |# 웹 주소의 포트. 브라우저에서 http://이컴퓨터주소:8787 로 들어갑니다.
            |port=8787
            |
            |# 접속을 받을 주소.
            |#   127.0.0.1 = 이 컴퓨터 안에서만 (권장: 앞에 Caddy 나 Cloudflare 터널을 두고 HTTPS 로 공개)
            |#   0.0.0.0   = 같은 공유기의 다른 기기에서도 (집 안 시험용. HTTPS 없이 인터넷에 그대로 열지 마세요)
            |bind=127.0.0.1
            |
            |# 마이크로소프트 로그인에 쓰는 client ID (이 웹 서비스 전용 Azure 앱 — 잠수크래프트 앱의 것과 다른 값. docs/MS_LOGIN.md "웹 서비스용 Azure 앱")
            |msClientId=
            |
            |# 웹 서비스 주소 (예: https://jamsu.example.com). 적으면 마이크로소프트 로그인이 "돌아오는 방식"이 됩니다.
            |# Azure 앱에 이 주소 + /api/login/callback 을 돌아올 주소로 등록해야 합니다 (docs/MS_LOGIN.md "웹 서비스용 Azure 앱").
            |# 경로 없이 호스트의 맨 위 주소만 (https://도메인/jamsu 는 안 됨). 비워 두면 기기 코드 로그인(집 안 시험용)
            |publicUrl=
            |
            |# 앞에 리버스 프록시(Caddy, Cloudflare 터널 등)가 있으면 true
            |trustProxy=true
            |
            |# 프록시가 실제 접속자 IP 를 적어 주는 헤더 (요청 횟수 제한에 씀). 쓰는 프록시에 맞는 것 하나만:
            |#   X-Forwarded-For  = Caddy, nginx
            |#   CF-Connecting-IP = Cloudflare 터널
            |#   none             = 프록시 없이 직접 받을 때
            |clientIpHeader=X-Forwarded-For
            |
            |# 누가 쓸 수 있는지: allowlist = premium.txt 에 적은 계정만 / open = 로그인한 누구나
            |premiumMode=allowlist
            |
            |# 한 회원이 동시에 잠수할 수 있는 서버 수
            |maxSessionsPerMember=2
            |
            |# 한 회원이 저장할 수 있는 서버 수
            |maxServersPerMember=20
            |
            |# 한 회원에 연결할 수 있는 마인크래프트 계정 수 (1~20)
            |maxAccountsPerMember=5
            |
            |# 이용 기간이 끝난 뒤 이 날 수가 지나도 새 이용권이 없으면 로그인 정보·서버 목록을 지웁니다 (회원·이용 기록·키는 남음)
            |lapseDeleteDays=7
            |
            |# 이 컴퓨터 전체에서 동시에 돌릴 잠수 수 (컴퓨터 사양에 맞춰 조절. 시험에서는 기본 약 230MB + 잠수 하나당 수 MB,
            |# 실제 서버는 지형 데이터 때문에 더 쓸 수 있음)
            |maxActiveSessions=200
            |
            |# 한 회원이 같은 마인크래프트 서버에 클라우드에서 동시에 넣을 수 있는 계정 수 (0 = 제한 없음)
            |# 회원마다 따로 셉니다 — 다른 회원의 잠수는 세지 않습니다.
            |maxAccountsPerTarget=3
            |
            |# 서버별 클라우드 전체 상한: 모든 회원을 합쳐 그 서버에 들어갈 수 있는 계정 수 (주소=수, 쉼표로 구분. 적지 않은 서버는 전체 상한 없음)
            |# 클라우드의 모든 계정은 이 컴퓨터의 IP 하나로 나갑니다. 서버마다 "같은 IP 에서 몇 명까지" 규칙이 있으므로 엄한 서버는 그보다 적게 적으세요.
            |# 넘기면 그 서버에서 이 IP 가 통째로 차단되거나 계정이 부계정으로 처리될 수 있습니다. 운영진에게 이 IP 를 허용받은 서버도 여기에 그 수를 적습니다.
            |# 예) targetLimits=play.example.kr=30,mc.example.com=10
            |targetLimits=
            |
            |# 클라우드에서 들어갈 수 있는 마인크래프트 서버 (쉼표로 구분, * = 모든 서버). dose.kr 이라고 적으면 play.dose.kr 같은 그 아래 주소도 됩니다.
            |# 모든 계정이 이 컴퓨터의 IP 하나로 나가므로, 같은 IP 의 여러 계정을 허락받은 서버만 적으세요. 다른 서버는 목록에는 넣을 수 있지만 시작되지 않습니다
            |# 예) allowedTargets=dose.kr,play.example.kr
            |allowedTargets=dose.kr
            |
            |# 데이터(계정·서버 목록·암호화 키)를 둘 폴더
            |dataDir=data
            |
            |# 내부망 주소(127.0.0.1, 192.168.x.x 등)의 마인크래프트 서버에 접속 허용 (시험할 때만 true)
            |allowPrivateTargets=false
            |
            |# ---- 접속용 서버(컴퓨터를 여러 대로 늘릴 때. 자세한 것은 docs/CLOUD.md "접속용 서버 붙이기") ----
            |# 이 프로그램 안에서도 잠수를 돌릴지 (접속용 서버에서만 돌리려면 false)
            |localWorker=true
            |
            |# 이 프로그램 안에서 돌릴 최대 잠수 수 (비워 두면 maxActiveSessions 와 같음)
            |#localCapacity=200
            |
            |# 접속용 서버가 붙는 포트 (0 = 받지 않음). 켜면 data/worker.key 가 만들어지고, 그 값을 접속용 서버 설정에 적습니다
            |workerPort=0
            |
            |# 그 포트를 여는 주소
            |workerBind=0.0.0.0
            |
        """.trimMargin()
    }
}
