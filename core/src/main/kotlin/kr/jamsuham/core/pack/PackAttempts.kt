package kr.jamsuham.core.pack

/**
 * 받지 못한 리소스팩을 다시 받으러 가도 되는지.
 * 서버는 같은 팩을 몇 번이든 다시 보낼 수 있고, 앱은 그때마다 그림 글자를 받으러 간다. 받는 데 계속 실패하는 팩
 * (너무 크거나 망가진 팩 — 실패하기까지 수십 MB 를 받는다)을 되풀이해 보내면 그만큼 데이터를 쓴다.
 * 그래서 같은 팩이 [free] 번 이어서 실패하면 [restMs] 동안은 받으러 가지 않는다. 한 번 성공하면 처음부터 다시 센다.
 * 잠깐의 통신 문제로 한두 번 실패한 것은 다음 접속에서 바로 다시 받는다.
 */
class PackAttempts(private val free: Int = 3, private val restMs: Long = 10L * 60 * 1000, private val maxKeys: Int = 256) {
    private class State(var fails: Int, var lastFail: Long)

    // 넣은 순서대로 두어, 너무 많아지면 오래된 것부터 잊는다
    private val states = LinkedHashMap<String, State>()

    val size: Int @Synchronized get() = states.size

    @Synchronized
    fun mayTry(key: String, now: Long): Boolean {
        val s = states[key] ?: return true
        return s.fails < free || now - s.lastFail >= restMs
    }

    @Synchronized
    fun failed(key: String, now: Long) {
        val s = states[key]
        if (s != null) {
            s.fails++
            s.lastFail = now
            return
        }
        while (states.size >= maxKeys) states.remove(states.keys.first())
        states[key] = State(1, now)
    }

    @Synchronized
    fun succeeded(key: String) {
        states.remove(key)
    }
}
