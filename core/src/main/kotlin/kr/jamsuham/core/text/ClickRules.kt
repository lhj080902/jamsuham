package kr.jamsuham.core.text

/**
 * 채팅의 누르는 글자(run_command)를 눌렀을 때 바로 보내도 되는지.
 * 서버(또는 서식을 걸러 내지 않는 서버의 다른 사람)가 보낸 값이므로, 누르는 순간 내 이름으로 나가는 것은 명령어뿐이어야 한다.
 */
object ClickRules {
    /**
     * 바로 보낼 명령어("/…")를 돌려준다. "/" 로 시작하지 않으면 null — 그대로 보내면 **내 이름으로 채팅**이 나간다
     * (실제 게임도 1.19.1 부터 "/" 없는 값은 실행하지 않는다). 그때는 입력창에 넣기만 하고 보낼지는 사람이 정한다.
     * 1.21.5+ 형식의 "/" 없는 명령어는 [ChatText] 가 읽을 때 "/" 를 붙여 두므로 여기서는 명령어로 온다.
     */
    fun commandToRun(value: String): String? = value.trim().takeIf { it.startsWith("/") }
}
