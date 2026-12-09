package kr.jamsuham.core.pack

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 리소스팩을 받는 길에 끼우는 확인 (클라우드 3.5.0: 내부망 막기·회원별 받는 양). 앱은 [OPEN] 이라 예전과 같다.
 */
interface PackNet {
    /** [url] 에 연결하기 직전 (처음 주소와 리디렉션마다). 막으려면 IOException */
    @Throws(IOException::class)
    fun check(url: URL) {}

    /**
     * [url] 로 가는 연결을 만든다 (처음 주소와 리디렉션마다, 아직 붙기 전). 기본은 [check] 뒤 그 주소 그대로.
     * 클라우드는 평문 http 를 확인한 IP 로 바로 붙게 바꾼다 — 이름을 다시 물으면 그사이 내부망 주소로 바뀔 수 있다
     */
    @Throws(IOException::class)
    fun open(url: URL): HttpURLConnection {
        check(url)
        return url.openConnection() as HttpURLConnection
    }

    /** 받은 바이트 수 (여러 스레드에서 불린다). 막으려면 IOException */
    @Throws(IOException::class)
    fun received(bytes: Int) {}

    companion object {
        /** 아무것도 막지 않음 */
        val OPEN: PackNet = object : PackNet {}
    }
}
