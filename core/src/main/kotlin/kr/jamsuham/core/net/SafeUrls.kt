package kr.jamsuham.core.net

/**
 * 서버가 알려 준 주소 가운데 앱이 스스로 요청을 보내도 되는 것만 골라낸다.
 * 접속자 목록의 스킨 주소는 서버가 아무 글이나 적을 수 있다 — 그대로 받으면 집 안 공유기 같은 내부 주소로
 * 요청이 가거나(평문 http), 접속자 수만큼 엉뚱한 곳을 두드리게 된다.
 */
object SafeUrls {
    // 주소를 풀어 해석하지 않고 글자 그대로 맞춘다: 포트·계정(@)·물음표·샵·상위 폴더(..)·빈칸이 끼어들 틈이 없다
    private val SKIN = Regex("^[Hh][Tt][Tt][Pp][Ss]?://[Tt][Ee][Xx][Tt][Uu][Rr][Ee][Ss]\\.[Mm][Ii][Nn][Ee][Cc][Rr][Aa][Ff][Tt]\\.[Nn][Ee][Tt]/texture/([0-9a-fA-F]{1,128})$")

    /**
     * 마인크래프트 공식 스킨 서버(`textures.minecraft.net/texture/<16진수>`)의 주소면 https 로 맞춰 돌려주고, 아니면 null.
     * 정품 서버의 스킨은 모두 이 주소다. 비정품 서버가 다른 스킨 서버를 쓰면 얼굴 그림 대신 글자 아이콘이 보인다.
     */
    fun skin(url: String?): String? {
        val m = SKIN.matchEntire(url ?: return null) ?: return null
        return "https://textures.minecraft.net/texture/" + m.groupValues[1]
    }
}
