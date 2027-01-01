# NPC 누르기 · 지도에 NPC 구현 계획 (클라우드 3.14.0 · 앱 2.12.0)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. 사용자가 2027-01-01 "dd 만들어"(= ㅇㅇ 만들어)라고 해서 앞 기능(건의·문의)처럼 계획 승인은 따로 묻지 않고 끝까지 만든다. 검토는 끝에 새 검토자 한 번.

**Goal:** 지도 탭의 문 버튼이 NPC 앞에서는 그 NPC 를 실제 게임처럼 우클릭하고, NPC 가 지도에 점과 이름으로 보인다. 웹·앱 모두.

**Architecture:** 엔진이 NPC 로 보이는 엔티티와 머리 위 글자만 `world/Npcs.kt` 에 기억하고(사람 모양 NPC 는 처음부터 `World.players` 에 넣지 않는다 — 그러면 지도·움직임 소식·"주변 N명"이 저절로 맞는다), 고르기(`NpcTargeting`)와 누르기(`McConnection` 의 일감)는 문과 같은 틱 차례를 쓴다. 클라우드는 지도 답·SSE·주소 하나를 더하고, 웹과 앱은 지금의 문 버튼 하나를 바꿔 쓴다.

**Tech Stack:** Kotlin/JVM(core·cloud), ViaBackwards 5.13.2, 빌드 도구 없는 ES 모듈 웹, Android(코드로 만든 화면), 하네스·node 시험 서버·Playwright·바닐라 26.4.1.

**Spec:** `docs/superpowers/specs/2027-01-01-npc-interaction-design.md` (Unresolved 2·3 은 제안대로 승인됨: 버튼 하나, NPC 먼저. 1 은 아직 모름 → 표대로 만들고 작업 5 의 기록으로 사용자와 확인)

## Global Constraints

- 그대로: `Wire.API` 1, `LinkCrypto.LINK_VERSION` 4, `CloudEntry`, `TERMS_VERSION` 2, 설정 파일, 게임 토큰의 권한, SSE `door` 의 뜻(손이 닿는 **문**).
- 리치: NPC `min(3.0, 속성 9)`, 문 `min(4.5, 속성 6)`. 바라보는 쪽 = 좌우 60도 안. 누른 뒤 200ms 는 안 받음. 고개 → 다음 틱, 세 번까지.
- 한도: NPC 후보 500 · 머리 위 글자 500(월드마다, 넘으면 새 것을 버림) · 이름 24자 · 지도에 가까운 100 · `POST …/npc` 분당 60번.
- **진짜 사람(확실한 표시가 없는 사람 모양)은 누르지 않고, 몬스터는 보이지 않는다.** 저절로 되풀이해 누르지 않는다.
- `Body`·`World` 의 움직임·충돌 계산은 건드리지 않는다(`walk.js` 그대로). 블록 이름·모양은 화면에 새로 보내지 않는다.
- 기록(로그)에 닉네임·NPC 이름을 새로 찍지 않는다. 시험에서 `dose.kr` 을 시작하지 않는다. 게임은 이 PC 에서 띄우지 않는다. `main` 푸시(= 릴리스)는 따로 묻는다.
- 글은 `tr("한국어", "English")`·`t(…)`. 파일은 CRLF.

## Review Focus

1. NPC 가 걸어 다니거나 누르는 사이 사라진다 → 빗나간 채 누르지 않고 다시 겨누거나 알려 준다 → Task 3 `움직이는 NPC`·`누르는 사이 사라진 NPC`.
2. 상점 앞에 사람이 몰려 NPC 와 겹치거나 앞을 막는다 → 그 사람을 누르지 않고, 틈이 보이면 그 틈으로 NPC 를 누른다 → Task 2 `사람이 앞을 막으면`·`머리만 보이면`.
3. 이름이 없거나, 그림 글자뿐이거나, 아주 길거나, 여러 줄이거나, 플러그인이 만든 가짜 이름(`CIT-0f1e…`)이다 → 지도와 버튼 글이 깨지지 않고 읽을 수 있는 이름이나 "NPC" → Task 1 `이름`.
4. 다른 서버로 옮기거나 월드가 바뀌거나 죽은 직후 → 예전 자리의 NPC 가 남지 않고, 누르던 것은 그만둔다 → Task 3 `텔레포트·다시 로그인`, Task 1 `비우기`.
5. 예전 앱·새로고침하지 않은 창·예전 접속용 서버와 섞인다 → 문은 예전처럼 되고 오류가 없다 → Task 6 `예전 접속용 서버`.

## 파일 지도

| 파일 | 맡는 일 |
|---|---|
| `tools/gen-entities.js` → `core/…/jamsuham/entities-1.21.4.txt` | 알아볼 엔티티 종류(번호·크기·역할) |
| `core/…/world/Npcs.kt` | 기억하기·NPC 판단·이름·겹친 것 묶기, `NpcTargeting`(고르기), `NpcUse` |
| `core/…/world/Doors.kt` | `Aim`(문·NPC 공통), 앞쪽 먼저, 선분·상자 계산을 함께 쓰게 |
| `core/…/net/McConnection.kt` | 엔티티 패킷 읽기, 누르기, 거래 창 닫기 |
| `core/…/world/NpcDump.kt` | `-Djamsuham.npcDump` 기록 |
| `core/…/cloud/MapView.kt`·`CloudClient.kt` | 지도 답의 `npcs`·`npc`, `CloudClient.npc` |
| `cloud/…/Runner.kt`·`link/*.kt`·`Sessions.kt`·`Http.kt`·`HttpLink.kt` | 실행기 → 소식 → 주소 |
| `cloud/…/web/map.js`·`move.js`·`session.js`·`index.html` | 웹 |
| `app/…/MapPanel.kt`·`CloudMap.kt`·`CloudHub.kt`·`SessionHub.kt`·`ChatPanel.kt` | 앱 |
| `tools/test-server/npc.js`, `harness …/NpcTests.kt` | 시험 |

---

### Task 1: 기억하기 · 이름 · 묶기

**Files:** Create `tools/gen-entities.js`, `core/src/main/resources/jamsuham/entities-1.21.4.txt`, `core/src/main/kotlin/kr/jamsuham/core/world/Npcs.kt`, `tools/corebuild/harness/src/main/kotlin/NpcTests.kt`; Modify `World.kt`(`val npcs = Npcs()`, `clear()`), `Harness.kt`(모드 `npcs`), `.github/workflows/cloud.yml`(모드 목록).

**Interfaces — Produces:**

```kotlin
object EntityKinds { enum class Role { PLAYER, INTERACTION, TRADER, ANIMAL, TEXT, STAND }
    class Kind(val id: Int, val name: String, val width: Double, val height: Double, val role: Role)
    fun of(type: Int): Kind?; fun named(name: String): Kind? }
/** 화면의 점 하나. 위치는 발, [id] 는 겹친 것 가운데 가장 작은 번호 */
class Npc(val id: Int, val name: String, val x: Double, val y: Double, val z: Double, internal val parts: List<NpcBox>)
internal class NpcBox(val id: Int, /* minX…maxZ */, val x: Double, val y: Double, val z: Double, val swing: Boolean)
class Npcs {
    fun add(id: Int, uuid: UUID, type: Int, x: Double, y: Double, z: Double, mannequin: Boolean, info: PlayerInfo?): Boolean // false = NPC 도 글자도 아님
    fun move(id: Int, dx: Double, dy: Double, dz: Double); fun at(id: Int): DoubleArray?; fun place(id: Int, x: Double, y: Double, z: Double); fun remove(id: Int)
    fun knows(id: Int): Boolean                          // 정보·속성을 읽을 엔티티인지
    fun data(id: Int, index: Int, value: Any?)           // 1.21.4 정보 칸: String?·Boolean·Float·Int
    fun scale(id: Int, value: Double); fun ride(vehicle: Int, riders: IntArray); fun named(info: PlayerInfo); fun clear()
    fun near(x: Double, y: Double, z: Double, limit: Int = 100): List<Npc>  // 발 높이 ±5칸, 가까운 것부터
}
```

자료 줄 = `번호 이름 너비 높이 역할`. 역할: `player`·`interaction`, `villager`·`wandering_trader` = trader, category "Passive mobs" 에서 camel·donkey·horse·llama·mule·trader_llama 를 뺀 것 = animal, `text_display` = text, `armor_stand` = stand. 그 밖은 적지 않는다.

- [ ] **Step 1: 자료와 실패하는 시험** — `npcs`(서버 없이). 이름 = `c.check` 첫 인자:
  - `자료`: player 147·interaction 66·villager 132·text_display 124·armor_stand 5, 좀비·말·액자·보트는 없음
  - `NPC 로 봄`: 마네킹 표시 / UUID 버전 2 / 이름에 `§` / interaction / 주민·떠돌이 상인 / 이름표가 늘 보이는 여우
  - `안 봄`: 표시 없는 사람 모양(접속자 정보가 있든 없든 `add` 가 false), 이름표 없는(또는 늘 보이지 않는) 여우, 이름표가 늘 보이는 갑옷 거치대, 글자
  - `이름`: 이름표 > 목록 이름 > 계정 이름 > 머리 위 글자 > "NPC"; `§a§l잠수 상점` → 잠수 상점, `Mannequin`·`CIT-0f1e2d3c4b5a`·빈칸·`§` 만 → 다음 것으로; 여러 줄이면 글이 있는 첫 줄; 24자, 반쪽 이모지 안 남김; 줄바꿈·제어 문자 뺌
  - `머리 위 글자`: 얹힌 것(자리가 멀어도), 옆 0.7·위 3.5칸 안의 text_display 와 이름표가 보이는 갑옷 거치대(보통·작은·marker 의 이름표 높이), 여러 줄이면 맨 위, 0.8칸 옆·3.6칸 위는 아님, 지우면 다시 "NPC"
  - `이름이 나중에 바뀜`: `named(info)`(FancyNpcs 처럼 목록 이름이 뒤에 옴), 접속자 목록에서 빠져도 이름 그대로
  - `겹친 것은 하나`: 마네킹 + interaction(0.3칸) → 하나, 번호는 작은 쪽, 이름은 있는 쪽; 0.6칸 → 둘; 위층(4칸 위) → 둘
  - `크기`: interaction 너비·높이(안 오면 1×1), 속성 scale 2 → 두 배, 새끼 → 반, 사람 모양의 자세(웅크림 1.5·누움 0.2·엎드림 0.6)
  - `옮기기·지우기·비우기`, `같은 번호로 다시 옴`(정보가 새로), `위아래 5칸·가까운 것부터 100개`
  - `한도`: 후보 501번째·글자 501번째는 안 들어감, 하나 지우면 들어감; 500 + 500 을 다 겹쳐 세워도 `near` 한 번 50ms 안
- [ ] **Step 2:** `./gradlew -p tools/corebuild :harness:installDist` → 컴파일 실패(없는 이름) 확인
- [ ] **Step 3:** 만든다. `ConcurrentHashMap` 둘(몸·글자) — 쓰는 것은 이벤트 루프, 읽는 것은 지도·화면 스레드라 바뀌는 칸은 `@Volatile`
- [ ] **Step 4:** `harness npcs` → `RESULT npcs n/n`; `shapes physics near` 그대로
- [ ] **Step 5: Commit** `엔진: NPC 로 보이는 것을 기억하기 (이름·겹친 것·한도)`

### Task 2: 고르기

**Files:** Modify `Npcs.kt`(`NpcTargeting`), `Doors.kt:20-215`, `NpcTests.kt`, `DoorTests.kt`.

**Interfaces — Produces:**

```kotlin
interface Aim { val yaw: Float; val distance: Double }          // DoorAim·NpcAim
internal fun aimBefore(a: Aim, b: Aim, yaw: Float): Boolean     // 앞쪽(60도 안) → 거리(1e-4) → 덜 도는 쪽
/** [entity] 실제로 누르는 번호(겹친 것 가운데 광선에 먼저 닿는 것), [dx]… 그 발에서 누르는 점까지 */
class NpcAim(val npc: Npc, val entity: Int, val dx: Double, val dy: Double, val dz: Double, override val yaw: Float, val pitch: Float, override val distance: Double, val swing: Boolean) : Aim
object NpcTargeting { const val REACH = 3.0
    fun find(world: World, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim?
    fun aimAt(world: World, npc: Npc, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim?
    fun along(world: World, npc: Npc, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float, pitch: Float): NpcAim? }  // 그 고개 그대로 닿는지
```

겨누는 점은 차례대로: 몸 가운데 기둥의 눈높이 → 눈에 가장 가까운 쪽(0.05 안쪽) → 머리 쪽 → 발 쪽. 점마다 고개(float)를 구해 `along` 으로 확인하므로, 누를 때의 확인과 계산이 같다.

- [ ] **Step 1: 실패하는 시험** — `npcs` 에:
  - `앞의 NPC`: 2칸 앞 사람 모양 → 거리 1.7, 눈높이로 수평, 누르는 점이 상자 앞면
  - `리치`: 상자까지 2.95 닿음·3.05 안 닿음, 리치 2.0 이면 2.5 안 닿음; 눈이 상자 안 → 거리 0, 고개 그대로
  - `벽`: 돌벽 너머 안 됨, 한 칸 높이 계산대 너머는 됨, 청크 없는 곳 너머 안 됨
  - `사람이 앞을 막으면`(온몸이 가려짐) 안 됨, `머리만 보이면`(앞에 낮은 것이 섬) 됨, 내 눈이 다른 사람 안이면 안 됨
  - `겹친 것`: 마네킹을 감싼 interaction → `entity` 는 interaction, `npc.id` 는 묶음 번호
  - `바라보는 쪽 먼저`: 1칸 뒤 NPC 와 2.5칸 앞 NPC → 앞; 둘 다 뒤면 가까운 것; 59도 안·61도 밖
  - `along`: 겨눈 뒤 NPC 가 옆으로 0.2칸 → 그대로 닿음, 0.6칸 → null
  - `팔`: 주민·떠돌이 상인·반응하는 interaction 만 `swing`
  - `문과 NPC`: `aimBefore` 로 앞의 문 > 뒤의 NPC, 둘 다 앞이면 가까운 쪽
  - `doors` 에: `문이 둘이면 바라보는 쪽` — 1.5칸 뒤의 문과 3칸 앞의 문 → 앞, 뒤로 돌면 뒤
- [ ] **Step 2:** 실패 확인 → **Step 3:** 만든다(`clear`·`crosses`·`turn` 을 `internal` 로 꺼내 함께 씀) → **Step 4:** `npcs`·`doors`(기존 64 그대로 + 새 것) 통과 → **Step 5: Commit** `엔진: 바라보는 쪽의 NPC 고르기, 문도 바라보는 쪽 먼저`

### Task 3: 읽고 누르기

**Files:** Create `tools/test-server/npc.js`; Modify `McConnection.kt`(607 속성, 644 정보, 851~885 엔티티, 886 메뉴, 991 접속자, 1262~1545 문, 1838~1910 틱, 상수), `AfkSession.kt:222`, `via/ViaSetup.kt`, `tools/test-server/server.js`, `NpcTests.kt`, `Harness.kt`(`npc`·`npcvia`).

**Interfaces — Produces:**

```kotlin
enum class NpcUse { SENT, NOT_READY, MENU_OPEN, NO_NPC, BUSY, MOVED }
// McConnection
fun npcTarget(): NpcAim?            // 누를 것이 NPC 일 때만(더 먼저인 문이 있으면 null). doorTarget() 은 문만 본다
fun useNpc(id: Int, done: (NpcUse) -> Unit)   // 아무 스레드에서나. done 은 꼭 한 번 (끊기면 NOT_READY)
fun useEntityAt(entity: Int, dx: Float, dy: Float, dz: Float, swing: Boolean): Boolean   // 시험용: 고르기·고개 없이
// AfkSession
fun useNpc(id: Int, done: (NpcUse) -> Unit)
```

패킷: `0x18` = 대상 varint, 종류(2 `INTERACT_AT`: float 셋 + 손 0 + 웅크림 / 0 `INTERACT`: 손 0 + 웅크림), 팔이면 `SWING 0`. 탑승 `0x65`. 정보 칸: 2 이름표, 3 늘 보임, 6 자세, interaction 8·9·10, text_display 11 자리 옮김·23 글, 갑옷 거치대 15, 온순한 생물 16. 속성: 내 것 9, NPC 의 것 24. 거래 창 = 메뉴 종류 19.
변환기: `always-show-original-mob-name` 을 끈다 — 1.21.9+ 서버의 구리 골렘이 이름표가 늘 보이는 개구리로 바뀌어 NPC 로 보인다.

- [ ] **Step 1: 장면 `npc`** (1.21.4: 평평한 땅, 처음 자리 (8.5, 64, 8.5), 북쪽을 봄). 받은 것을 채팅으로: `AT 번호 x y z 손 웅크림 n=회전 뒤 이동 패킷 수`·`USE 번호 손 웅크림`·`SWING`·`LOOK yaw pitch`. 채팅 명령: `put 종류 번호 x y z [이름]`·`walk 번호 dx dz 틱`·`gone 번호`·`reach N`·`tp x y z`·`relogin`·`menu`·`trade`(종류 19)·`crowd N`·`goneonlook 번호`. 다른 버전은 주민 하나를 보내고 받은 것만 돌려준다.
- [ ] **Step 2: 실패하는 시험** `harness npc`:
  - `접속자 목록에 있는 사람은 그대로 players, NPC 는 npcs 에만`, 이름·자리
  - `누르기`: LOOK(NPC 쪽) → 다음 틱 `AT` → `USE` 한 벌, 손 0, 누른 점이 상자 안, `done` = SENT 한 번; 사람 모양은 SWING 없음, 주민은 있음; 웅크리고 누르면 웅크림 true; 손에 든 것 그대로(HELD 없음)
  - `문과 번갈아`: 앞에 문·뒤에 NPC → `npcTarget()` null·`doorTarget()` 있음, 돌아서면 반대
  - `보던 것과 다른 번호`·`3칸 밖`·`벽 너머` → NO_NPC, 아무것도 안 보냄
  - `움직이는 NPC`(초당 4.3칸으로 옆으로) → 누른 점이 그때 상자 안이거나 MOVED, 세 번까지; `누르는 사이 사라진 NPC` → NO_NPC
  - `텔레포트·다시 로그인` 중이면 그만두고 `done` 한 번, 목록이 비움
  - `메뉴가 열려 있으면` MENU_OPEN, `연타` 0.2초에 한 번(BUSY), 문을 누르는 중이면 BUSY, `끊으면` NOT_READY
  - `걸으면서 누르기`: 녹음 재생 중에도 누르고, 어느 1초에든 이동 패킷 21개 이하
  - `눌러서 다른 서버로`: 누른 뒤 월드가 바뀌어도 자동 명령어로 돌아가지 않음(`AfkReturn`)
  - `거래 창`: 바로 CLOSE, 안내 한 줄, 메뉴 소식 없음, 바로 다시 누를 수 있음
  - `NPC 500개`: 걷는 동안 초당 20틱 그대로
- [ ] **Step 3:** 실패 확인 → 만든다. 일감은 문과 `doorJobActive`·`doorBusyUntil`·`lookHold` 를 같이 쓴다. 틱이 끝날 때 "빠른 틱 계속" 조건에 NPC 일감도. 정보 칸은 모르는 형식이 나오면 거기서 그만 읽는다. `AfkSession.useNpc` 는 문처럼 `userActed(canMove = true)` 를 먼저(로비에서 돌아가기가 "직접 간 것"으로 보게)
- [ ] **Step 4:** `harness npc`(1.21.4)·`npcvia`(1.8.8·1.12.2·1.21.8 = `AT`·`USE` 한 번씩, 26.1 = 새 우클릭 하나; 모두 주민의 이름과 자리가 보임) 통과, `door doorvia tapewalk knock sneak` 그대로
- [ ] **Step 5: Commit** `엔진: NPC 우클릭 (고개 → 다음 틱에 확인하고 누르기), 거래 창은 닫고 알림`

### Task 4: 접속 직후 걸음이 제자리로

**Files:** Modify `AfkSession.kt:613-636`(`WALK_STEP_MS` 삭제), `Harness.kt` 의 `walk`.

- [ ] **Step 1:** `harness walk` 의 기준을 0.3 → 0.01칸으로 조이고 세 번 돌려 실패를 본다
- [ ] **Step 2:** 시계로 누르고 떼던 것을 입력 녹음으로: `conn.offerTape("join-<세대>", 0, 북 8틱 + 남 8틱, end = true)` → 재생이 끝나면 안내 줄. 사용자가 그사이 걷기 시작하면(다른 녹음·방향 입력) 그쪽이 이긴다
- [ ] **Step 3:** `walk` 세 번 연속 통과, `stick goback lobby(1.21.4) tapewalk` 그대로 → **Commit** `엔진: 접속 직후 한두 걸음이 딱 제자리로 (시계 대신 틱 수로)`

### Task 5: 종류 기록 · 바닐라 26.4.1

**Files:** Create `world/NpcDump.kt`; Modify `McConnection.kt`, `Kex26Tests.kt:332`(`vanillaTest`), `NpcTests.kt`.

`-Djamsuham.npcDump=<폴더>` 일 때만: 내 둘레 6칸의 **모든** 엔티티를 `npc-<때>.txt` 에 — 줄마다 `종류 번호 UUID버전 거리 dx dy dz 너비×높이 이름표(늘 보임) 글 표시(마네킹·v2·§)`. 5초마다, 지난 것과 같으면 안 적음. **표시 없는 사람 모양은 이름을 `(사람)` 으로만.**

- [ ] **Step 1: 시험** — `npcs` 에 `기록에 닉네임이 없음`·`같으면 다시 안 적음`; `vanilla` 에: 마네킹·interaction(response)·주민(NoAI, 거래 하나)·이름표가 늘 보이는 여우·구리 골렘(이름표 있음)·좀비를 소환 → `npcs` 에 앞의 넷만, interaction 을 누르면 `/data get entity … interaction` 에 내 번호, 주민은 거래 창이 닫히고 안내, 이름 적은 이름표를 들고 마네킹을 누르면 `npcs` 의 이름이 바뀜
- [ ] **Step 2:** 만든다 → 바닐라 26.4.1 에서 `vanilla` 통과(거래 창 번호 19 도 여기서 확인) → **Commit** `엔진: 둘레 엔티티 기록(-Djamsuham.npcDump), 바닐라 26.4.1 에서 NPC 확인`

### Task 6: 클라우드

**Files:** Modify `core/…/cloud/MapView.kt`·`CloudClient.kt:197`, `cloud/…/Runner.kt:112,238,305`, `link/MasterLink.kt`, `link/Worker.kt`, `Sessions.kt:106,528,1909-1930,2085`, `Http.kt:807,1018`, `HttpLink.kt:35`, 시험 `CloudNodeUnitTest.kt`·`MapTests.kt`·`WebApiTest.kt`·`AppLinkTests.kt`·`Harness.kt`(`cloud`).

**Interfaces — Produces:**

```kotlin
class MapNpc(val id: Int, val name: String, val x: Double, val z: Double)       // JSON {id, n, x, z}
MapView(…, val npcs: List<MapNpc> = emptyList(), val npc: Int? = null)          // JSON npcs·npc (없으면 뺌)
class NpcRef(val id: Int, val name: String)                                     // JSON {id, n}
RunHandle.npcAim(): NpcRef?; RunHandle.useNpc(id: Int, after: TapeSpot?, callback: (String?) -> Unit): Boolean
CloudClient.npc(id: String, npc: Int, after: TapeSpot?): String                 // result
```

링크: 본 서버 → 접속용 `npc {rid, p:{id,run,tick}}`, 답 `npcR {rid, r}`, 소식 `ev npc`. SSE `npc {sid, npc: {id,n}|null}`, 세션 JSON 의 `npc`. `POST servers/{id}/npc {id, run?, tick?}` → `{result}` = `NpcUse` 이름 + `NOT_ONLINE`·`NO_ANSWER`; `id` 가 숫자가 아니면 400, 없는 서버 404, 분당 60번, 웹·앱만.

- [ ] **Step 1: 실패하는 시험**: `mapgrid` `NPC 왕복`(받는 쪽은 500개까지·이름 24자)·`예전 답(npcs 없음)도 읽음`; `nodeunit` `누를 것이 바뀔 때만 npc 소식`·`접속용 서버를 거친 누르기`·`예전 접속용 서버`(답이 없으면 NO_ANSWER, 문은 그대로)·`연결이 끊기면 기다리던 누르기는 바로`; `webapi` `npc 주소`(웹·앱 됨, 게임 403, 400·404·60번 넘으면 429, 기록에 이름이 안 찍힘); `applink` `npc 소식과 스냅샷`; `cloud` 에 `npc` 장면(7번째 인자)
- [ ] **Step 2:** 실패 확인 → 만든다(모두 `door` 옆에 같은 모양으로) → **Step 3:** `wire linknet nodeunit webapi applink phonelink gamelink mapgrid near cloud` 통과 → **Commit** `서버: 지도에 NPC, NPC 누르기 주소와 소식`

### Task 7: 웹 (클라우드 3.14.0)

**Files:** Modify `web/map.js`·`move.js`·`session.js`·`index.html`·`patchnotes.js`, `cloud/version.properties`, 시험 `web-test.js`·`web-touch-test.js`, `helpers/whole.sh`(git 밖).

- 지도: 주황 `#FF922B` 네모(한 변 9px, 흰 테두리 2) + 이름(같은 색), 누를 것은 강조색 테두리. 그리는 차례는 웨이포인트 다음·사람 앞. "주변 N명"은 그대로
- 버튼(`#btn-door`): `npc` 가 있으면 [NPC 누르기|Use NPC], 문이면 지금 글, 없으면 흐린 [문 · NPC|Door · NPC]. 키 안내 `F 문·NPC|F door/NPC`
- 알림: SENT `<이름> — 눌렀습니다|<name> — clicked`, NO_NPC `손이 닿는 곳에 NPC 가 없습니다|No NPC within reach`, MOVED `NPC 가 움직여서 누르지 못했습니다|The NPC moved — couldn't click it`, 그 밖은 문의 글
- 누르면 5초 동안 열리는 메뉴는 창으로(`session.js` 의 ☰ 규칙을 함수 하나로)

- [ ] **Step 1: 실패하는 시험** `web-test.js`(장면 `npc`): 지도의 NPC 네모·이름, 버튼 글이 문 ↔ NPC ↔ 흐림, 누르면 서버가 `AT`·`USE` 를 받고 알림, F 키, 자동 클릭 규칙이 있어도 NPC 가 연 메뉴가 창으로, 문 소식만 아는 예전 화면 흉내(`door` 그대로 옴); `web-touch-test.js`: 세 기기에서 가장 긴 글("Close iron door"·"Use NPC")이 안 잘림
- [ ] **Step 2:** 만든다 → 웹 시험 모두(`web-test web-touch web-walk`) + webkit 으로 지도 → **Step 3:** 패치노트 3.14.0(쓰는 법 포함) → `notes-test` → **Commit** `웹: 지도에 NPC, 문 버튼으로 NPC 누르기 (클라우드 3.14.0)`

### Task 8: 앱 지도 탭 (앱 2.12.0)

**Files:** Modify `MapPanel.kt`, `CloudMap.kt`, `CloudHub.kt:113,419,501,1143`, `SessionHub.kt:527`, `ChatPanel.kt:590-612,881`, `assets/patchnotes.json`, `gradle.properties`, `tools/screenshots/link.sh`.

웹과 같은 글·색·모양(네모 한 변 9dp). 폰 잠수는 `conn.npcTarget()`·`world.npcs.near(…)` 를 0.1초마다, 클라우드 잠수는 `CloudHub.npc(serverId)`·`view.npcs`. 앱 버전은 2.12.0 으로 올리되 **패치노트 날짜는 비워 둔다**(= 안 나감. 건의·문의 카드와 함께 낼 때 적는다).

- [ ] **Step 1:** `patchnotes`·`applink` 시험을 먼저 고쳐 실패 확인 → **Step 2:** 만든다 → **Step 3:** `:appcheck:compileKotlin -Pflavor=github`·`play` 통과, `demo`(체험 서버) 그대로 → **Step 4:** `link.sh` 에 NPC 단계(장면 `npc`) — 에뮬레이터는 브랜치를 푸시해야 돌므로 그때 → **Commit** `앱: 지도에 NPC, 문 버튼으로 NPC 누르기`

### Task 9: 문서 · 전체 시험

- [ ] `CLAUDE.md`(엔진 `Npcs`·클라우드 3.14.0·다음 할 일), `docs/HANDOFF.md`, 설계 "상태" 줄, 결정 문서 `…/plans/2027-01-01-npc-interaction-decisions.md`
- [ ] `whole.sh quick` → `web` → `scene` → `slow` 나눠서, 바닐라 26.4.1 `vanilla`·`dialog`, 앱 두 판 컴파일
- [ ] 시험 클라우드(`localhost:18800`)를 기록을 켠 채 준비하고, 사용자에게 NPC 앞에 서서 눌러 보기를 부탁 → 종류가 표와 다르면 표를 고친다

앱의 건의·문의 카드는 이 계획이 끝난 뒤 따로 계획한다(앱 2.12.0 에 함께 들어감).
