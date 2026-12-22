package kr.jamsuham.core

import net.raphimc.minecraftauth.java.JavaAuthManager
import net.raphimc.minecraftauth.xbl.request.XblXstsAuthorizeRequest
import java.io.IOException

/**
 * 마인크래프트(자바) 로그인의 XSTS 를 Xbox 기기 토큰 없이 받는다 (2026-12-22).
 *
 * MinecraftAuth 5.0.2 는 자체 client ID 로그인에서도 XSTS 를 받을 때마다 기기 토큰(device.auth.xboxlive.com)부터 받는다.
 * 그런데 그 서버에만 닿지 않는 인터넷이 있다 (2026-12-22 LG U+ 집 인터넷: 다른 Xbox·마이크로소프트·모장 서버는 되는데
 * 그 주소만 연결 시간 초과·끊김, 바깥에서는 됨) → 새 로그인도, 마인크래프트 토큰이 만료된 뒤의 갱신도 모두 실패했다.
 * 이 단계에 기기 토큰은 꼭 필요하지 않다(사용자 토큰만으로 받는 것이 예전부터 쓰던 방식) → 사용자 토큰만으로 받아
 * 라이브러리의 XSTS 칸에 넣어 두면, 이어지는 마인크래프트 토큰 갱신이 그것을 쓰고 기기 토큰을 찾지 않는다.
 */
object JavaXsts {
    private const val RELYING_PARTY = "rp://api.minecraftservices.com/"

    /**
     * [manager] 의 자바 XSTS 가 없거나 만료됐으면 사용자 토큰만으로 새로 받아 넣는다 (마인크래프트 토큰을 새로 받기 직전에 부른다).
     * 공식 런처 client ID(SISU 방식 — 기기 토큰이 서명에 들어감)는 건드리지 않는다
     */
    @Throws(IOException::class)
    fun prime(manager: JavaAuthManager) {
        if (manager.msaApplicationConfig.isTitleClientId) return
        val holder = manager.javaXstsToken
        if (!holder.isExpired) return
        val user = manager.xblUserToken.upToDate
        holder.set(manager.httpClient.executeAndHandle(XblXstsAuthorizeRequest(null, user, null, RELYING_PARTY)))
    }
}
