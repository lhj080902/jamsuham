package kr.jamsuham.core.cloud

import kr.jamsuham.core.tr

/** 웹에 연결한 폰의 서버 목록을 웹과 맞추는 판단. 화면·저장·네트워크를 모르는 순수 함수 */
object ListSync {
    /**
     * 폰 목록의 한 줄. [web] = 함께 쓰는 웹 서버의 id (이 폰에만 있으면 null), [account] = 이 줄에 쓰는 마인크래프트 계정의 uuid (안 골랐으면 null),
     * [dirty] = 폰에서 고쳤는데 아직 웹에 못 올렸다, [undecided] = 연결할 때 폰과 웹의 설정이 달라서 어느 쪽 것을 쓸지 아직 안 골랐다
     */
    data class Phone(val id: String, val web: String?, val address: String, val account: String?, val dirty: Boolean = false, val undecided: Boolean = false)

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
     * [gone] = 웹에서 지워진 줄 (폰에는 이 폰 전용으로 남긴다), [delete] = 폰에서 지웠는데 웹에 아직 남아 있는 서버.
     * 어느 쪽 설정을 쓸지 고르지 않은 줄은 폰의 것도 웹의 것도 고치지 않는다
     */
    class Plan(val add: List<String>, val update: List<String>, val upload: List<String>, val gone: List<String>, val delete: List<String>)

    /** [deleted] = 폰에서 지웠지만 웹에서 지워졌는지 모르는 웹 서버의 id */
    fun plan(phone: List<Phone>, web: List<Web>, deleted: Set<String> = emptySet()): Plan {
        val ids = web.map { it.id }.toSet()
        val used = phone.mapNotNull { it.web }.toSet()
        val (dirty, clean) = phone.filter { it.web != null }.partition { it.dirty && !it.undecided }
        return Plan(
            add = web.map { it.id }.filter { it !in used && it !in deleted },
            update = clean.filter { it.web in ids && !it.undecided }.map { it.id },
            upload = dirty.map { it.id },
            gone = clean.filter { it.web !in ids }.map { it.id },
            delete = deleted.filter { it in ids && it !in used },
        )
    }

    /** 같은 서버인데 폰과 웹이 서로 다른 설정의 이름들 (주소는 적은 모양만 다를 수 있어 보지 않는다) */
    fun differences(phone: CloudEntry, web: CloudEntry): List<String> {
        fun differ(vararg of: (CloudEntry) -> Any?) = of.any { it(phone) != it(web) }
        return listOfNotNull(
            tr("이름", "name").takeIf { differ(CloudEntry::name) },
            tr("버전", "version").takeIf { differ(CloudEntry::fixedVersion) },
            tr("자동 명령어", "auto commands").takeIf { differ(CloudEntry::joinCommands, CloudEntry::joinDelaySec, CloudEntry::joinIntervalSec) },
            tr("메뉴 자동 클릭", "auto-click rules").takeIf { differ(CloudEntry::autoClickRules) },
            tr("재접속", "reconnecting").takeIf { differ(CloudEntry::autoReconnect, CloudEntry::reconnectOnKick) },
            tr("들어가면 걷기", "walking after joining").takeIf { differ(CloudEntry::walkOnJoin) },
        )
    }

    /** 서버 설정 화면에서 [was] 를 보며 [mine] 으로 고쳐 저장하는 사이 웹에서 [now] 로 바뀌었다: 손대지 않은 칸은 [now] 를 따른다 */
    fun rebase(was: CloudEntry, mine: CloudEntry, now: CloudEntry): CloudEntry {
        fun <T> pick(of: (CloudEntry) -> T): T = if (of(mine) == of(was)) of(now) else of(mine)
        return CloudEntry(
            now.id, pick(CloudEntry::name), pick(CloudEntry::address), pick(CloudEntry::fixedVersion), pick(CloudEntry::joinCommands), pick(CloudEntry::joinDelaySec), pick(CloudEntry::joinIntervalSec),
            pick(CloudEntry::autoReconnect), pick(CloudEntry::reconnectOnKick), pick(CloudEntry::autoClickRules), pick(CloudEntry::walkOnJoin),
        )
    }

    /**
     * 웹의 소식을 받은 뒤 폰 줄이 쓸 마인크래프트 계정. [mine] = 폰이 쓰던 것, [was] → [now] = 웹이 쓰던 것과 지금 것.
     * 폰도 웹의 것을 쓰고 있었으면 바뀐 것을 따라가고, 따로 고른 것이면 그대로 둔다. 웹에서 계정이 빠졌다고 폰의 것을 비우지 않는다
     */
    fun account(mine: String?, was: String?, now: String?): String? = if (now != null && (mine == null || mine == was)) now else mine

    /** 폰 잠수가 웹·게임과 같은 자리를 쓰는지: 함께 쓰는 서버이고, 폰과 웹이 같은 계정으로 들어간다 ([web] = 웹에서 고른 계정) */
    fun sameSeat(shared: Boolean, phone: String?, web: String?): Boolean = shared && phone != null && phone == web
}
