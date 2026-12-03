package kr.jamsuham.core.pack

/**
 * 한 접속에서 받아 줄 리소스팩 주소의 수. 서버는 팩 요청을 몇 번이든 보낼 수 있고, 앱은 주소마다 그림 글자를 받으러 간다
 * — 주소를 바꿔 가며 끝없이 보내면 데이터와 저장 공간을 계속 쓰게 된다.
 * 보통 서버는 한두 개, 프록시로 서버를 옮겨 다녀도 몇 개다. 다시 접속하면 처음부터 센다.
 */
class PackLimiter(private val max: Int = 16) {
    private val seen = HashSet<String>()

    /** 이 주소의 팩을 받아도 되는지. 이미 받아 준 주소는 다시 와도 된다 */
    @Synchronized
    fun allow(url: String): Boolean {
        if (url in seen) return true
        if (seen.size >= max) return false
        seen.add(url)
        return true
    }
}
