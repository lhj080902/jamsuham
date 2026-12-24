# 앱 연동 구현 계획 (앱 2.9.0 · 클라우드 3.11.0)

> **For agentic workers:** 자기 Task 와 "서버 약속"·"앱 안 약속" 만 보면 된다. 사용자 결정(2026-12-24)으로 단계마다 하는 검토는 없고 끝에 한 번 본다. 커밋은 조율하는 쪽이 한다.

**Goal:** 앱을 웹 회원에 코드로 연결해 서버 목록을 하나로 쓰고, 앱에서 클라우드 잠수를 폰 잠수처럼 보고 움직이며, 폰 잠수가 웹·게임과 서로 비켜 준다.

**Architecture:** 서버는 3.10.0 의 "게임에서 플레이 중"(`Games`)을 폰 잠수에도 쓴다. 목록 맞추기·폰 자리 판단은 `core` 의 순수 코드로 두고 실제 서버에 붙여 시험한다. 앱은 `CloudHub`(연결·거울), `PhoneSeats`(폰 자리), `MapSource`(지도) 세 곳으로 나눈다.

**Tech Stack:** Kotlin/JVM(엔진·서버), 안드로이드 뷰(XML 없음), 순수 JS 모듈(웹).

**Spec:** `docs/superpowers/specs/2026-12-24-app-linking-design.md`

## Global Constraints

- `Wire.API` 1, `CloudEntry`, `LinkCrypto.LINK_VERSION` 4, `TERMS_VERSION` 2 는 그대로. **모드 1.0.0 은 고치지 않고 그대로 돌아야 한다.**
- 앱에는 결제 화면·가격·웹 결제 안내를 넣지 않는다. 이용 기간이 없으면 "이용 기간이 없어 클라우드에서 잠수할 수 없습니다" 까지만.
- 마이크로소프트 로그인 정보는 보내지 않는다. 토큰·코드·비밀번호 명령어는 기록에 찍지 않는다.
- 연결하지 않은 사람에게는 아무것도 달라지지 않는다. Play 판(`Flavor.PLAY`)에는 연결 카드가 없다.
- 받은 둘레 모양(`NearShapes`)은 화면에 그리지 않는다.
- 저장하는 클래스(`ServerEntry`·`CloudLink`)에 칸을 더하면 `proguard-rules.pro` 를 본다.
- `main` 합치기·릴리스는 사용자에게 묻는다.

## Review Focus

1. 게임이 들어가는 중(리소스팩을 천천히 받는 중)에 쉬던 폰이 다시 들어가 게임을 튕기지 않는다 → Task 1 `쉬는 폰은 그 게임의 소식 연결이 살아 있는 동안 기다린다`.
2. 우리 서버를 다시 켠 직후 쉬던 폰이 물어도 바로 들어가지 않는다 → Task 1 `모르는 번호가 쉬는 중이라고 하면 1분 기다린다`.
3. 우리 서버가 꺼져 있어도 폰 잠수는 예전처럼 시작된다 (4초 안) → Task 2 `PhoneSeat: 닿지 않으면 그냥 시작`.
4. 웹 목록이 비어 왔을 때(기간이 끝나 지워짐) 폰의 서버가 사라지지 않는다 → Task 2 `ListSync: 웹에서 없어진 것은 폰에만 남긴다`.
5. 폰과 웹의 계정이 다른 서버는 자리로 치지 않는다 → Task 2 `ListSync.shared`.

---

## 서버 약속 (Task 1 이 만들고 나머지가 쓴다)

3.10.0 의 약속에 더하는 것만 적는다.

| 요청 | 답 |
|---|---|
| `POST link/claim {code, client: "app", device: "Galaxy S24"}` | `{ok, token, member: {name}}` (게임과 같은 거절) |
| `POST presence {run, playing: sid, take?, rest?}` (토큰 `app`) | `{ok, leave, rest, holder?, label?}` · 404 |
| `POST presence {run, playing: null}` (토큰 `app`) | `{ok, leave: false, rest: false}` |

- `run` = 폰 잠수 하나마다 새 번호. 같은 기기가 같은 서버를 새 번호로 알리면 앞의 것을 대신한다.
- 답: `leave=false, rest=false` 들어가도(있어도) 된다 · `rest=true` 게임이 있으니 쉬며 기다린다 · `leave=true` 다른 쪽(`holder` cloud/app/game, `label`)이 있으니 들어가지 않는다, 들어가 있었으면 나온다.
- `take: true` = 그 자리의 클라우드·다른 폰·게임을 내보내고 잡는다. 8초까지 기다렸다 답한다.
- `rest: true` = 쉬는 중이다(또는 게임이 끝나기를 기다리겠다). 모르는 번호면 1분 동안 게임이 나타나기를 기다린다.
- 게임(`game`)의 `presence` 는 예전 그대로.

`app` 토큰으로 되는 것 (나머지는 403 `not_allowed`): `GET events`(전체·`only=control`), `POST presence|logout|settings`, `GET|POST blocks`, `POST blocks/remove`, `PUT|DELETE servers/{id}`, `GET servers/{id}/waypoints`, `POST servers/{id}/` + `start stop chat suggest move map door waypoints waypoints/remove menu/click menu/open menu/close death/clear inventory/use inventory/drop inventory/lock`.

소식에 더하는 것:

```
takeover {sid, run?, by}   by = game(게임이 들어온다 → 쉰다) | start(클라우드·다른 폰이 이어받았다) | stop(누가 껐다) | end(게임은 끝났고 다시 켜지 않는다)
resume   {sid, run}        쉬던 폰이 다시 들어가도 된다
HOLD     holder "app" 에 rest: true (쉬는 중)
SERVER.on·status.on        폰이 잠수 중이면(쉬는 중은 아님) true, STATUS = {state: ONLINE, message: "폰에서 잠수 중", onlineSinceMs}
hello(전체)                 license (GET me 의 것과 같은 모양) 를 더한다
```

- `start` 의 409 `in_use {holder: "app"}` 는 `canTake: true`. `stop`(take 없이)은 그 자리의 폰 잠수도 끈다.
- 게임 토큰의 `start` 는 그 자리에 쉬는 폰이 있으면 클라우드를 켜지 않고 폰에 `resume`.
- 쉬는 폰을 푸는 규칙: 자리에 게임이 있으면 계속 쉰다. 게임이 스스로 나갔다고 했으면 30초 안에 `start` 가 와야 돌아가고, 안 오면 `end`. 그 게임의 소식 연결이 끊긴 지 1분이면(컴퓨터가 꺼짐) `resume`.

## 앱 안 약속

```kotlin
// core/cloud/PhoneSeat.kt — 폰 잠수 하나의 자리 (서버 없이 시험). 부르는 쪽은 돌려받은 할 일을 한다
class PhoneSeat(val sid: String, val run: String)
sealed interface SeatDo { Enter; Leave(message); Rest(message); Ask(holder, label); Report(take, rest); Release }

// core/cloud/ListSync.kt — 목록 맞추기 (순수 함수)
data class PhoneLine(id, cloudId, address, uuid)   data class WebLine(id, address, uuid)
object ListSync { fun first(phone, web): First(pairs, add, only)   fun shared(line, web): Boolean }

// app/CloudHub.kt — 회원 하나의 연결과 웹의 거울
object CloudHub {
    val linked: Boolean; val member: String?; val connected: Boolean; val licensed: Boolean
    fun box(server: ServerEntry): CloudBox?          // 웹 목록의 그 서버 (없으면 null)
    fun start(activity, server); fun stop(serverId)  // …와 채팅·메뉴·인벤·문·☰·이동·지도
}

// app/MapSource.kt — 지도 탭이 읽는 것. 폰 잠수 = PhoneMap(McConnection), 클라우드 = CloudMap(Pilot·Track·POST map)
interface MapSource {
    val x: Double; val y: Double; val z: Double; val yaw: Float; val world: String
    fun terrain(radius: Int): Terrain2D?   // 칸마다 색·높이
    fun others(): List<Other>; fun door(): DoorAim?
    fun stick(east: Float, south: Float); fun jump(on: Boolean); fun sneak(on: Boolean); fun useDoor(done: (DoorUse, …) -> Unit)
}
```

`ServerEntry` 에 더하는 칸: `cloudId: String? = null`(웹 목록의 id), `cloudAccount: String? = null`(웹에서 고른 계정 uuid). `cloud` 는 "잠수할 곳이 클라우드".

화면이 무엇을 보이는지: 폰 잠수가 켜져 있으면 폰 것. 아니면 잠수할 곳이 클라우드이거나 클라우드에서 돌고 있을 때 클라우드 것. 그 밖에는 폰의 마지막 것.

---

### Task 1: 서버 3.11.0

**Files:** Modify `cloud/…/Games.kt`(종류·쉬는 중), `HttpLink.kt`(`appMay`, `link/claim` 의 app, `phonePresence`), `Http.kt`(문, `presence`, `login/dev`, 옛 `presence` 지우기), `Sessions.kt`(`Presence` 지우기, 자리 비우기, `resume`, 쉬는 폰 풀기, 가벼운 소식의 `on`, `hello.license`), `Members.kt`·`CloudApp.kt`(옛 `Presence`), `cloud/version.properties`. Create `tools/corebuild/harness/…/AppLinkTests.kt`. Modify `Harness.kt`(`cloud` 의 앱 표시 항목), `GameLinkTests.kt`, `CloudNodeUnitTest.kt`, `cloud.yml`.

- [x] `harness applink` 를 먼저: 코드로 연결(이름표 "앱 · Galaxy S24"), `app` 토큰으로 모든 경로 → 적어 둔 것만, 전체 소식의 `license`, 폰 자리(빈 자리·클라우드 있음·다른 폰·게임 × 묻기·`take`), 답이 없는 쪽 → 8초 뒤 진행하고 다음 알림에 `leave`, 웹 `start {take}` → `takeover by start`, `stop` → `by stop`, 게임의 `stop {take}` 와 `presence` → `by game`·`took`, `on` 이 꺼짐, 게임이 나가고 `start` → `resume`(클라우드는 안 켜짐), 30초 `end`, 소식 연결이 끊긴 뒤 1분 `resume`, 들어가는 중에는 기다림, 모르는 번호의 `rest`, 앱이 다시 켜진 경우(새 번호), 로그아웃·기기 정리·서버 지우기, 폰 자리는 이용 기간 없이도 됨.
- [x] 구현 → `applink gamelink webapi nodeunit members license wire` 통과, 서버를 띄워 `cloud` 의 앱 항목 통과.

### Task 2: 엔진 (`core/cloud`)

**Files:** Modify `CloudClient.kt`(`claim`·`seat`·`tape`·`map`·`door`·`waypoint…`·`item…`·`block…`·`openMenu`, `CloudStream(control)`; `loginTransfer`·`deleteAccount`·`reportPresence` 지우기). Create `PhoneSeat.kt`, `ListSync.kt`, `tools/corebuild/harness/…/PhoneLinkTests.kt` (`harness phonelink`, CI).

- [x] `ListSync`: 같은 계정·같은 주소는 묶기(한 웹 서버는 한 줄에만), 웹에만 있는 것 더하기, 폰에만 있는 것, 웹에서 없어진 것은 폰에만 남기기, 체험 서버는 빼기, 계정이 다르면 `shared` 아님.
- [x] `PhoneSeat`: 물음 → 들어가기/묻기/쉬기, 닿지 않으면 그냥 시작, 1분마다 다시 알림, `takeover` 네 가지, `resume`, 쉬는 동안 [끊기], 다른 곳에서 들어와 튕김(`duplicate`) → 3초 뒤 물어보고 게임이면 쉬기.
- [x] 두 가지를 진짜 서버(`CloudApp`)에 붙여 한 번: 폰 흉내 → 게임 흉내가 들어옴 → 쉼 → 게임이 나감 → 다시 들어감.

### Task 3: 웹

**Files:** Modify `web/link.js`, `web/account.js`, `web/session.js`, `web/patchnotes.js`(3.11.0), `web/privacy-ko.html`·`privacy-en.html`, `tools/test-server/cloud/web-link-test.js`.

- [x] [게임·앱 연결] 칸(코드 옆 [복사]), 목록의 "폰에서 잠수 중 (Galaxy S24)"·"폰이 쉬는 중", 폰이 있을 때 [끊기] 와 이어받기 물음("폰(Galaxy S24)에서 잠수 중입니다. 끊고 클라우드에서 시작할까요?"), 방침(폰 잠수 알림), 패치노트.

### Task 4: 앱 — 연결과 목록

**Files:** Rewrite `CloudHub.kt`, `CloudSection.kt`. Modify `Store.kt`, `SessionHub.kt`, `BaseActivity.kt`, `MainActivity.kt`, `ServerEditActivity.kt`, `AccountsSection.kt`, `BlockList.kt`, `JamsuApp.kt`, `proguard-rules.pro`.

- [x] 설정의 "웹과 연결" 카드(코드 칸·[연결]·연결된 회원·[연결 끊기]·'묻지 않기' 스위치), 처음 연결할 때 묶기와 한 번 묻기, 고친 것 올리기(안 되면 다음에), 웹에서 지운 서버는 폰에 남기기, 차단·웨이포인트 같이 쓰기, "잠수할 곳"·"웹과 함께 쓰기", 계정이 폰에 없으면 클라우드에서만.
- [x] 두 판 컴파일. 연결하지 않으면 화면이 예전과 같다.

### Task 5: 앱 — 클라우드 잠수의 지도·아이템·메뉴

**Files:** Create `MapSource.kt`, `CloudMap.kt`. Modify `MapPanel.kt`, `InventoryPanel.kt`, `ChatPanel.kt`(☰), `StatusPanel.kt`.

- [x] 폰 잠수의 지도는 그대로 두고, 클라우드는 `CloudMap`(판단은 엔진의 `CloudWalk`)이 `move.js`·`map.js` 와 같은 간격(입력 25ms 펌프, 지도 1초·움직이면 일찍 0.4초까지).
- [x] 문 결과 글, 사용·버리기·잠금(웹의 잠금), ☰.

### Task 6: 앱 — 폰 자리

**Files:** Create `PhoneSeats.kt`. Modify `AfkService.kt`, `SessionHub.kt`(쉬는 상태 = 재접속 대기 + 까닭), `BaseActivity.kt`(시작 전에 묻기), `BootReceiver.kt`.

- [x] 시작 전 자리 잡기와 물음, 1분마다 알림, 폰 잠수가 있는 동안 가벼운 소식 유지, 쉬는 알림 "게임에서 플레이 중 — 끝나면 다시 잠수합니다", 다시 켜진 앱.

### Task 7: 문서·버전·확인

- [ ] `gradle.properties` 2.9.0, `assets/patchnotes.json`(날짜는 비움 — 낼 때 적는다), 앱 개인정보처리방침, `docs/store-listing.md` 의 Play 메모, `docs/CLOUD.md`·`README.txt`(3.11.0), `CLAUDE.md`, 메모리.
- [ ] `smoke.yml`: 연결하지 않은 앱이 예전과 같은지 + 시험 클라우드에 코드로 연결 → 클라우드 잠수 켜기 → 지도에서 걷기.
- [ ] 따로 둔 검토자 한 번 → 고치기 → 사용자 시험 목록 → 승인 뒤 `main`.
