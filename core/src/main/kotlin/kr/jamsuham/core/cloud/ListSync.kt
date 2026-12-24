package kr.jamsuham.core.cloud

/** 웹에 연결한 폰의 서버 목록을 웹과 맞추는 판단. 화면·저장·네트워크를 모르는 순수 함수 */
object ListSync {
    /**
     * 폰 목록의 한 줄. [web] = 함께 쓰는 웹 서버의 id (이 폰에만 있으면 null), [account] = 이 줄에 쓰는 마인크래프트 계정의 uuid (안 골랐으면 null),
     * [dirty] = 폰에서 고쳤는데 아직 웹에 못 올렸다
     */
    data class Phone(val id: String, val web: String?, val address: String, val account: String?, val dirty: Boolean = false)

    data class Web(val id: String, val address: String, val account: String?)

    /** [pairs] = 폰 줄 → 같은 것으로 묶을 웹 서버, [only] = 폰에만 있는 줄 (웹에도 넣을지 물어본다) */
    class First(val pairs: Map<String, String>, val only: List<String>)

    /** 처음 연결할 때: 같은 계정·같은 주소면 한 줄로 묶는다. 웹 서버 하나는 한 줄에만 */
    fun first(phone: List<Phone>, web: List<Web>): First {
        val free = web.filter { w -> phone.none { it.web == w.id } }.toMutableList()
        val pairs = LinkedHashMap<String, String>()
        for (p in phone) {
            if (p.web != null) continue
            val w = free.firstOrNull { it.account == p.account && Wire.addressKey(it.address) == Wire.addressKey(p.address) } ?: continue
            free.remove(w)
            pairs[p.id] = w.id
        }
        return First(pairs, phone.filter { it.web == null && it.id !in pairs }.map { it.id })
    }

    /**
     * 웹 목록을 받을 때마다 할 일. [add] = 폰에 더할 웹 서버, [update] = 웹의 설정으로 맞출 폰 줄, [upload] = 폰의 설정을 올릴 줄,
     * [gone] = 웹에서 지워진 줄 (폰에는 이 폰 전용으로 남긴다), [delete] = 폰에서 지웠는데 웹에 아직 남아 있는 서버
     */
    class Plan(val add: List<String>, val update: List<String>, val upload: List<String>, val gone: List<String>, val delete: List<String>)

    /** [deleted] = 폰에서 지웠지만 웹에서 지워졌는지 모르는 웹 서버의 id */
    fun plan(phone: List<Phone>, web: List<Web>, deleted: Set<String> = emptySet()): Plan {
        val ids = web.map { it.id }.toSet()
        val used = phone.mapNotNull { it.web }.toSet()
        val (dirty, clean) = phone.filter { it.web != null }.partition { it.dirty }
        return Plan(
            add = web.map { it.id }.filter { it !in used && it !in deleted },
            update = clean.filter { it.web in ids }.map { it.id },
            upload = dirty.map { it.id },
            gone = clean.filter { it.web !in ids }.map { it.id },
            delete = deleted.filter { it in ids && it !in used },
        )
    }

    /** 폰 잠수가 웹·게임과 같은 자리를 쓰는지: 함께 쓰는 서버이고, 폰과 웹이 같은 계정으로 들어간다 ([web] = 웹에서 고른 계정) */
    fun sameSeat(shared: Boolean, phone: String?, web: String?): Boolean = shared && phone != null && phone == web
}
