# 로비로 옮겨지면 잠수 자리로 돌아가기 — 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (Native — 사용자가 앞 계획에서 고른 방식). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 접속은 그대로인데 서버가 로비로 옮기면(월드·서버 바뀜) 자동 명령어를 다시 보내 잠수 자리로 돌아간다.

**Architecture:** 판단은 순수 클래스 `AfkReturn`(시각과 일어난 일 → 할 일) 하나. `McConnection` 은 "어디서 어디로 옮겨졌다"만 알리고, `AfkSession` 이 둘을 이어 안내 줄·한두 걸음·자동 명령어를 보낸다.

**Tech Stack:** Kotlin/JVM `core/`, PC 하네스 `tools/corebuild/harness`, 시험 서버 `tools/test-server`(node-minecraft-protocol).

**Spec:** `docs/superpowers/specs/2026-12-13-return-to-afk-place-design.md`

## Global Constraints
- 자동 명령어(비밀번호 명령어 말고)를 적은 서버에서만 작동한다. 없으면 지금과 똑같다. 설정·저장·새 화면 없음.
- 숫자: 같은 자리 8칸, 하나로 묶기 1초, 직접 간 것 15초, 명령어로 간 것 5분, 결과 확인 10초, 다시 보내기 30초 → 1분 → 2분 → 5분마다, 사용자가 무엇을 하면 30초 뒤로, 옮긴 적 없는 명령어는 다시 보내기 3번, 1시간에 3번 넘게 내보내지면 멈춤.
- 비밀번호 명령어(`CommandPrivacy.isSensitive`)는 돌아갈 때 보내지 않는다. 서버 기록·안내 줄에 좌표·비밀 값을 찍지 않는다.
- 처음 시작했을 때는 지금처럼 한 번만. `Wire.API` 1·`CloudEntry`·`LINK_VERSION` 4 그대로. 이동 틱은 건드리지 않는다.
- 코드 주석·문구 한국어, 사용자에게 보이는 글은 `tr(ko, en)`.

## Review Focus
1. 같은 자리로 오는 RESPAWN(스킨 플러그인)·죽고 같은 월드에서 되살아남 → 아무것도 보내지 않는다.
2. BungeeCord 처럼 RESPAWN 이 두 번 이어지거나 `START_CONFIGURATION` → LOGIN 으로 오는 서버 이동 → 한 번 옮겨진 것으로 본다.
3. 시드·이름이 없는 1.12.2 서버 → 좌표로 알아챈다.
4. 잠수 서버가 켜지자마자 되튕기는 동안 → 묶음이 겹쳐 명령어가 두 배로 나가지 않는다 (새 묶음이 앞 묶음을 그만두게 한다).
5. 자동 명령어가 `/afk` 하나뿐인 서버(옮겨 주지 않는 명령어) → 내보내지면 다시 보내기 3번에서 멈춘다.

---

### Task 1: `AfkReturn` — 판단

**Files:** Create `core/src/main/kotlin/kr/jamsuham/core/AfkReturn.kt` · Test `tools/corebuild/harness/src/main/kotlin/ReturnTests.kt`(모드 `goback`) · Modify `Harness.kt`(모드), `.github/workflows/cloud.yml`(목록에 `goback`)

**Interfaces — Produces:**
```kotlin
data class Place(val world: String, val seed: Long, val x: Double, val y: Double, val z: Double) // seed 0 = 모름
class AfkReturn {
    enum class Todo { RETURN, WAITING, RETRY, KICKED_TOO_OFTEN, GAVE_UP }
    fun joined()                                            // 접속마다
    fun closed(here: Place?)                                // 끊김
    fun sent(now: Long, here: Place?, first: Boolean, last: Boolean) // 비밀번호가 아닌 자동 명령어 하나
    fun acted(at: Long, canMove: Boolean)                   // 사용자가 한 일
    fun moved(now: Long, from: Place, to: Place, died: Boolean)
    fun poll(now: Long, here: Place?): Todo?
    val wakeAt: Long?                                       // 다음에 poll 할 때
    val out: Boolean                                        // 돌아가는 중
    val settling: Boolean                                   // 옮겨지는 중 (1초 묶기)
}
```
시각은 멈추지 않는 시계의 ms. 부르는 쪽은 세션 스레드 하나.

**판단 (스펙의 표를 코드로):**
- 다름 = 이름이 다르거나 둘 다 아는 지문이 다름. 머묾 = 다르지 않고 (죽었거나 8칸 안) → 없던 일. 같은 곳 = 다르지 않고 (둘 다 지문을 알거나 8칸 안).
- `moved`: 부른 순간에 정한다 — 직접 = `acted(canMove)` 뒤 15초 안이고 그 뒤로 자동 명령어가 없었음 / 명령어 = 마지막 `sent` 뒤 5분 안이거나 OUT. 1초 안에 이어지면 하나로(처음 from, 마지막 to).
- 정해지면: 직접 → HOME, 명령어 창 닫음 / 명령어이고 (이 묶음이 아직 안 옮겼거나 to 가 보낸 곳들과 같은 곳이 아님) → HOME, 명령어가 옮긴 적 있음 / HOME 이었으면 → 내보내짐: 자리 = from, 네 번째면 STAY+KICKED_TOO_OFTEN, 아니면 OUT+RETURN / OUT·STAY 이고 to 가 자리와 같은 곳 → HOME.
- 마지막 명령어 10초 뒤: JOINING 이고 옮긴 적 있고 자리와 다른 곳이고 텔레포트도 안 됨 → OUT+WAITING(다음 30초), 아니면 HOME(여기가 자리, 옮긴 적 있으면 창 닫음) / OUT 이고 텔레포트됐으면 HOME, 아니면 다음 차례(30·60·120·300초), 옮긴 적 없고 네 번째 실패면 STAY+GAVE_UP. 텔레포트됨 = 보낸 뒤 사용자가 한 일이 없고 보낸 곳들에서 8칸 넘게 떨어짐. 자리를 모르면(`here == null`) 1초 뒤 다시.
- `sent` 는 묶던 것을 먼저 끝내고 적는다 (나중 명령어가 앞의 옮겨짐 판단을 바꾸지 않게).

- [ ] **Step 1: 실패하는 시험** — `goBackTest(): Boolean` 이 스펙의 규칙마다 하나씩. 자리 `LOBBY("minecraft:lobby",1,0,64,0)`·`AFK("minecraft:afk",2,100,64,0)`·`QUEUE("minecraft:queue",3,…)`. 확인할 것: 명령어로 감 → 아무것도 / 3시간 뒤 로비 → RETURN, 보낸 뒤 AFK → 끝 / 들어간 지 5초 만에 되튕김 → RETURN / 대기열(로비 → 큐 → 2분 뒤 AFK) / 로비에 선 채 4분 뒤 들어감 / 같은 자리 RESPAWN·죽고 같은 월드 → 없음, 죽고 다른 월드 → RETURN / RESPAWN 두 번이 1초 안 → 하나 / 잠수 서버 꺼짐 → 40·70·130·310초 간격의 RETRY / 사용자가 채팅하면 30초 뒤로 / 옮긴 적 없는 명령어 → RETRY 3번 뒤 GAVE_UP / 1시간 안 네 번째 → KICKED_TOO_OFTEN, 채팅하면 다시 RETURN, 1시간 넘게 벌어지면 계속 RETURN / 직접 감(명령어 뒤 15초 안, 걷기) → 없음이고 그곳이 새 자리 / 사람이 친 `/help` 뒤 16초 → RETURN / 옮겨진 뒤에 친 명령어는 직접 간 것이 아님 / 재접속: 안 옮겨짐 → WAITING·RETRY, 자리에 바로 들어감 → 없음, 옮긴 적 없으면 없음 / 1.12.2(이름 같고 지문 0): 좌표로 / 스폰 월드 안 텔레포트로 도착 → HOME / 첫 명령어 전에 되돌아옴 → `out == false` / 끊길 때 자리 기억(옮겨지는 중에 끊겨도 로비를 자리로 적지 않음).
- [ ] **Step 2:** `h goback` → `AfkReturn` 이 없어 빌드 실패 (RED)
- [ ] **Step 3:** `AfkReturn` 구현
- [ ] **Step 4:** `h goback` → `RESULT goback n/n`
- [ ] **Step 5:** 커밋

### Task 2: `McConnection` — 옮겨짐 알리기

**Files:** Modify `core/…/net/McConnection.kt` · Create `tools/test-server/lobby.js` + `server.js` 의 장면 `lobby` · Test `ReturnTests.kt`(모드 `lobby <포트>` 앞부분)

**Interfaces — Consumes:** `Place`. **Produces:** `ConnectionEvents.onMoved(from: Place, to: Place, died: Boolean) {}`(네티 스레드), `McConnection.place: Place?`(위치를 모르거나 옮겨지는 중이면 null), `McConnection.walkedAt: Long?`(사용자 입력으로 움직인 마지막 틱, `System.nanoTime()/1_000_000`).
- LOGIN·RESPAWN 의 월드 이름 뒤 `hashedSeed`(long)를 읽는다. 떠난 자리는 다시 온 LOGIN·RESPAWN·`START_CONFIGURATION` 에서 **월드 이름과 `hasPosition` 을 바꾸기 전에** 적고(이미 적어 둔 것이 있으면 그대로), 다음 `teleport()` 에서 알린다. died = `respawnPending` 이거나 체력 ≤ 0.
- `walkedAt` 은 방향 비트(`movementInput and 0x0F` — 접속 직후 걷기만 쓴다)가 없을 때의 이동·점프만.

**장면 `lobby`:** 로비(0.5,64,0.5 / 시드 1)에서 시작. 명령어를 채팅으로 돌려주고(`CMD 글 @곳`), 시험용 채팅 명령 `go <곳> [respawn|double|login]`·`die <곳>`·`skin`. `/잠수 이동` 은 환경에 따라 AFK 로(아래 Task 3 의 닉네임별 시나리오).

- [ ] **Step 1: 실패하는 시험** — `McConnection` 을 직접 만들어: `go afk respawn` → 한 번 `(lobby, afk, false)` 와 시드 1 → 2, `double` → 한 번, `login` → 한 번, `skin` → `(afk, afk)`, `die lobby` → died, 처음 접속에는 안 알림, 스틱으로 걸으면 `walkedAt`, `movementInput = 1` 이면 아님
- [ ] **Step 2:** RED (`onMoved` 없음)
- [ ] **Step 3:** 구현
- [ ] **Step 4:** GREEN, 1.12.2 로도 (시드 0)
- [ ] **Step 5:** 커밋

### Task 3: `AfkSession` — 돌아가기

**Files:** Modify `core/…/AfkSession.kt` · Test `ReturnTests.kt`(모드 `lobby <포트>` 뒷부분)

**Interfaces — Consumes:** Task 1·2 전부.
- `scheduleJoinCommands(gen)` 을 `runCommands(gen, 명령어들, 대기 초, returning)` 로 넓힌다. 묶음 번호가 바뀌면 앞 묶음은 그만둔다. `returning` 이면 첫 명령어 앞에서: 옮겨지는 중이면 0.5초 뒤 다시, 이미 돌아왔으면 안 보냄.
- 보낸 명령어마다 비밀번호 명령어면 `acted(canMove = true)`, 아니면 `sent(첫째, 마지막)`.
- `sendChat`(‘/’ 로 시작하면 canMove, 자동 명령어와 같으면 `sent(true, false)`)·`clickMenu`·`useItem`·`useDoor` = canMove, `dropItem` = 무엇을 했음. 걷기는 `walkedAt` 으로.
- 문구: RETURN "잠수 자리에서 다른 곳으로 옮겨졌습니다. 자동 명령어로 돌아갑니다" / WAITING "잠수 자리로 아직 돌아가지 못했습니다. 될 때까지 자동 명령어를 다시 보냅니다" / KICKED_TOO_OFTEN "1시간 안에 4번 옮겨져서 더 돌아가지 않습니다. 이 서버가 잠수를 막는 것일 수 있습니다" / GAVE_UP "자동 명령어로 잠수 자리에 돌아가지 못해서 여기에 머뭅니다".

- [ ] **Step 1: 실패하는 시험** — 닉네임으로 장면을 나눠 동시에: `world`(6초 뒤 RESPAWN 으로 로비)·`proxy`(LOGIN)·`down`(두 번째 명령어부터 60초 동안 실패 → 다시 보내기로 돌아감)·`skin`·`own`(사용자가 `/로비`)·`login`(`/login pw` + `/잠수 이동`: 돌아갈 때 `/login` 은 안 감)·`rejoin`(킥 → 재접속했는데 처음 한 번 실패). 1.12.2 는 `world` 하나.
- [ ] **Step 2:** RED — 명령어가 한 번뿐
- [ ] **Step 3:** 구현
- [ ] **Step 4:** GREEN (1.21.4·1.12.2)
- [ ] **Step 5:** 커밋

### Task 4: 글·버전·문서와 전체 시험

**Files:** `app/…/ServerEditActivity.kt`(설명 글), `web/session.js`(설명 글), `cloud/version.properties` 3.7.2, `CLAUDE.md`, `docs/CLOUD.md`(접속용 서버도 함께 올릴 것)

- [ ] 설명: "접속 중에 서버가 로비로 옮겨도 알아채고 다시 보냅니다"
- [ ] 앱 두 판 컴파일, 전체 시험(`all.sh`·`everything`)
- [ ] 별도 검토자 한 번 → 중요한 것만 고침(각각 RED → GREEN) → 커밋
