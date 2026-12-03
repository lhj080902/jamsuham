package kr.jamsuham.core.pack

/**
 * 메모리에 올려 둔 리소스팩 그림 글자의 합계 한도.
 * 팩 하나하나의 한도(PackFonts)만으로는 서버가 팩을 여러 개 보낼 때 그만큼 쌓인다.
 */
class PackBudget(private val max: Long = 96L * 1024 * 1024) {
    private val held = HashMap<String, Long>()
    private var total = 0L

    /** [set] 을 메모리에 올려 두어도 되는지. 된다면 그 무게를 센다 (같은 주소가 다시 오면 바꿔 센다) */
    @Synchronized
    fun admit(url: String, set: PackFonts.FontSet): Boolean {
        val weight = set.weight
        val before = held[url] ?: 0L
        if (total - before + weight > max) return false
        held[url] = weight
        total += weight - before
        return true
    }

    /** 올려 둔 것을 모두 내렸다 */
    @Synchronized
    fun clear() {
        held.clear()
        total = 0
    }
}
