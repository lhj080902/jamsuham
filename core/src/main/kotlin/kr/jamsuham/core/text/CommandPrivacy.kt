package kr.jamsuham.core.text

/**
 * 비밀번호가 든 명령어(`/login 비밀번호` 등)를 화면·채팅 기록 파일·입력 기록에 그대로 남기지 않기 위한 판단.
 * 서버에 보내는 것은 달라지지 않는다 — 적어 두는 글만 가린다.
 * 로그인 플러그인(AuthMe, nLogin 등)이 흔히 쓰는 이름만 본다. 서버가 다른 이름을 쓰면 가리지 못한다.
 */
object CommandPrivacy {
    private val NAMES = setOf(
        "login", "l", "register", "reg", "changepassword", "changepass", "changepw", "unregister", "unreg", "pin", "2fa", "totp",
        "로그인", "회원가입", "가입", "비밀번호", "비밀번호변경", "비번", "비번변경",
    )

    /** 뒤에 비밀번호가 따라오는 명령어인지. 인자가 없으면(`/login`) 가릴 것이 없으므로 아니다 */
    fun isSensitive(input: String): Boolean = split(input) != null

    /** 가릴 명령어면 이름만 남기고 뒤를 `****` 로 (`/login ****`). 아니면 그대로 */
    fun mask(input: String): String = split(input)?.let { "$it ****" } ?: input

    /** 가릴 명령어면 적힌 그대로의 명령어 부분(`/AuthMe:LOGIN`), 아니면 null */
    private fun split(input: String): String? {
        val s = input.trim()
        if (!s.startsWith("/")) return null
        val end = s.indexOfFirst { it.isWhitespace() }
        if (end < 0) return null
        val head = s.substring(0, end)
        if (s.substring(end).isBlank()) return null
        // "/authme:login" 처럼 플러그인 이름을 붙여 쓴 것도 같은 명령어다
        val name = head.substring(1).substringAfterLast(':').lowercase()
        return if (name in NAMES) head else null
    }
}
