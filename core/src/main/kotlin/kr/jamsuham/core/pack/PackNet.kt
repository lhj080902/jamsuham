package kr.jamsuham.core.pack

import java.io.IOException
import java.net.URL

/**
 * 리소스팩을 받는 길에 끼우는 확인 (클라우드 3.5.0: 내부망 막기·회원별 받는 양). 앱은 [OPEN] 이라 예전과 같다.
 */
interface PackNet {
    /** [url] 에 연결하기 직전 (처음 주소와 리디렉션마다). 막으려면 IOException */
    @Throws(IOException::class)
    fun check(url: URL) {}

    /** 받은 바이트 수 (여러 스레드에서 불린다). 막으려면 IOException */
    @Throws(IOException::class)
    fun received(bytes: Int) {}

    companion object {
        /** 아무것도 막지 않음 */
        val OPEN: PackNet = object : PackNet {}
    }
}
