# 웹 2단계(1) 조작 — 웅크리기·문·인벤토리·키보드 (cloud 3.1.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹에서 웅크리기·문 우클릭·인벤토리(사용·버리기·버리기 잠금)를 쓰고, 컴퓨터에서는 키보드(WASD·Space·Shift·F)로 조작한다. 지금 화면 틀(탭) 그대로 — 3단 화면은 다음(3.2.0).

**Architecture:** 엔진(`AfkSession`)에 이미 있는 조작을 실행 경계 `RunHandle` 과 접속용 서버 link 에 더하고(`LINK_VERSION` 2), `SessionManager` 가 판단(접속 중·잠금·메뉴·아이템이 바뀜)한 뒤 실행기에 넘긴다. 웹은 REST 로 누르고 SSE(`door`·`inventory`)로 상태를 받는다.

**Tech Stack:** Kotlin/JVM(`cloud/`), 빌드 도구 없는 ES 모듈 웹(`cloud/src/main/resources/web/`), 시험 = harness `nodeunit`·`webapi`·`cloud` + Playwright `web-test.js`.

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — "2단계 — 조작 (v3.1.0)", 6.6(키보드·화면), 부록 A(웅크리기·문·인벤토리 줄, 문 알림 문구·인벤토리 항목).

**사용자 결정 (2026-12-08, exact quote):** 순서 질문에 "조작 기능 먼저 (추천)" — 조작을 지금 화면에 먼저 넣어 3.1.0 으로 내보내고, 3단 화면·칸 크기 조절은 그다음(3.2.0).

## Global Constraints

- 1단계 전역 제약 그대로: "하지 않는 것: 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 회원·노드별로 나누기, `data/` 를 암호화 없이 내보내기, 토큰·인증 코드·PKCE 값·비밀값을 로그에 찍기, 앱(`app/`)·엔진(`core/`) 동작 바꾸기."
- `Wire.API` = 1 그대로, `CloudEntry` 그대로. **`LinkCrypto.LINK_VERSION` 1 → 2** (스펙 2단계).
- 알림 문구는 앱의 한국어/영어 쌍을 **글자 그대로** 쓴다: `MapPanel.pressDoor`·`checkDoorLater`, `InventoryPanel`(사용·버리기·잠금·전부 버리기 확인).
- 웹은 빌드 도구 없이, 새 라이브러리 없음. 화면 문구는 `t(ko, en)`·`data-t="ko|en"`.
- `cloud/version.properties` = `jamsucloud.version=3.1.0`.
- 새 경로는 회원별 요청 한도(`Http.limit`)를 두고 `ROUTE_WORDS` 에 경로 낱말을 더한다(로그에 `{…}` 로 가려지지 않게).

## Rulings (계획에서 정한 것 — 틀리면 드는 값)

- **R1 웅크리기는 이동 요청에 싣는다** (`POST servers/{id}/move {east, south, jump, sneak}`, 스펙의 따로 된 `sneak` 경로 대신): 다시 보내기 한 줄·1.5초 풀기(`MOVE_HOLD_MS`) 하나로 둘 다. 틀리면: 경로 하나 더.
- **R2 문은 한 요청이 확인까지 답한다**: `POST servers/{id}/door` → `{ok, result, check, iron}`. `result` = 엔진 `DoorUse` 이름, 보냈으면(SENT) 실행기가 1.5초 뒤 `MapPanel.checkDoorLater` 와 같은 확인을 하고 `check` = null | `stash_failed` | `not_opened` | `not_closed`, `iron` = 철문. 응답은 최대 약 1.6초 걸린다. 누르는 동안 버튼을 막지 않는다(앱과 같이 두 번 누르면 첫 확인이 틀리게 말할 수 있음 — 앱의 미룬 항목과 같음). 틀리면: 확인을 SSE 로 따로 보내게 바꿈.
- **R3 손이 닿는 문**: `RunHandle.doorAim(): String?` = null | `open` | `close` | `ironOpen` | `ironClose` (나무 문 열기·닫기, 철문 열기·닫기 — `byHand` 가 아니면 철문). 바뀌면 SSE `door {sid, door}`. 본 서버는 움직이는 세션은 `moveTick`(0.25초), 그 밖의 접속 중 세션은 구독자가 있을 때 `tick()`(1초)에서 본다. 접속용 서버는 `posTick`(0.25초)이 바뀔 때만 `ev` `door` 를 보낸다.
- **R4 사용·버리기 요청에 아이템 id 를 싣는다** (`{slot, item}` / `{slot, item, all}`): 화면을 그린 뒤 그 칸이 바뀌었으면 409 `changed` — 다른 아이템을 버리지 않게.
- **R5 잠금은 회원의 서버 파일에**: `ServerFile.locks: HashMap<String, LinkedHashSet<String>>`(서버 id → 열쇠), 파일에는 `"locks": {id: [열쇠]}`(없으면 빈 것), 서버마다 최대 200개. 열쇠는 서버가 그 칸의 지금 아이템으로 `ItemNames.lockKey(itemId, name.plain)` 를 만든다(웹은 열쇠를 모름). 웹은 인벤토리 소식의 `locked: [칸 번호]`(Wire.inventory 밖, 이벤트 데이터에 덧붙임)로 안다. 서버를 지우면 그 잠금도 지운다.
- **R6 키보드는 어느 탭에서든** (스펙 6.6): 글 쓰는 칸·대화상자가 아니면 먹고, 한글 조합 중(`isComposing`)은 무시, 채팅 입력칸의 Esc = 빠져나오기. 탭을 바꿔도 멈추지 않는다(키를 뗄 때 멈춤). 창을 떠나거나(blur·visibilitychange·pagehide) 서버를 바꾸면 모두 뗀 것으로.
- **R7 화면 자리 (3단 화면 전)**: 이동 탭의 조이스틱 줄 아래에 [웅크리기] [문 버튼]을 반씩. 키보드 방식(`(hover: hover) and (pointer: fine)`)이면 조이스틱·점프를 숨기고 키 안내 한 줄(`WASD·방향키 이동 · Space 점프 · Shift 웅크리기 · F 문`). 터치 방식의 웅크리기는 눌러서 켜고 끄며, 켜 둔 동안 이동과 같은 주기로 다시 보낸다. 인벤토리는 새 탭 [인벤토리](접속자 다음).

## Review Focus

1. 브라우저를 닫거나 탭이 가려졌는데 Shift·웅크리기 켬이 남는 것 → 1.5초 안에 서버가 푼다 (Task 2 시험).
2. 잠근 아이템을 다른 칸·직접 만든 요청으로 버리기 → 서버에서 거절 (Task 2 시험).
3. 문을 누르는 사이 접속용 서버가 끊김 → 몇 초 안에 오류로 답하고 매달리지 않음 (Task 1 시험: 연결이 닫히면 기다리던 문 요청을 null 로 끝냄).
4. 그린 뒤 칸이 바뀐 아이템을 버리기 → 409 `changed` (Task 2 시험).
5. 채팅·대화상자에 글을 쓰는 중이거나 한글 조합 중에 WASD·F 가 조작으로 먹는 것 → 무시 (Task 4 시험).

---

### Task 1: 실행 경계와 link — 웅크리기·문·사용·버리기

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Runner.kt` (`RunHandle`, `LocalRunner.LocalHandle` 은 Task 3 에서 채움 — 여기서는 컴파일되게 TODO 없는 최소 구현: Task 3 전까지 `setSneak` 등은 엔진에 바로 넘기고 `useDoor` 는 확인 없이 결과만)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/link/LinkCrypto.kt:24` (`LINK_VERSION = 2`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/link/MasterLink.kt` (`RemoteHandle`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/link/Worker.kt` (`when (t)` 처리, `posTick`)
- Test: `tools/corebuild/harness/src/main/kotlin/CloudNodeUnitTest.kt` (`FakeRunner` 기록 + 새 항목)

**Interfaces:**
- Produces (`Runner.kt`):
  - `data class DoorReply(val result: String, val check: String? = null, val iron: Boolean = false)` + `fun DoorReply.json(): JsonObject`, `fun doorReply(o: JsonObject?): DoorReply?`
  - `RunHandle` 에 추가: `fun setSneak(on: Boolean)`, `fun doorAim(): String?`, `fun useDoor(callback: (DoorReply?) -> Unit): Boolean`(false = 보내지 못함), `fun useItem(slot: Int): Boolean`, `fun dropItem(slot: Int, all: Boolean): Boolean`
- link 메시지 (모두 `run` 포함): 본 서버 → 접속용 `sneak{on}`·`door{rid}`·`use{slot}`·`drop{slot, all}`, 접속용 → 본 서버 `doorR{rid, result?, check?, iron?}`(result 가 없으면 null 답), `ev` 의 `k = "door"`, `v` = 종류 문자열 또는 JSON null.
- `RemoteHandle.useDoor` 는 `requestSuggestions` 의 rid 방식을 따른다(10초 지난 항목 정리, `onClosed()` 에서 기다리던 것을 모두 `callback(null)` 로 끝냄). `doorAim()` 은 마지막으로 받은 `door` 소식(`lastPos` 처럼).

- [ ] **Step 1: 실패하는 시험** — `CloudNodeUnitTest.kt`:
  - `FakeRunner.Run` 에 기록 추가: `sneaks: MutableList<Boolean>`, `uses: MutableList<Int>`, `drops: MutableList<Pair<Int, Boolean>>`, `var aim: String? = null`, `var reply: DoorReply? = DoorReply("SENT")`, `doorCalls: Int`.
  - "link 본 서버 → 접속용: 웅크리기·사용·버리기·문" (433~470 줄의 MasterLink + 날 peer 방식): 시작한 잠수의 `box.run` 에 `setSneak(true)`·`useItem(37)`·`dropItem(36, true)` → peer 가 `{"t":"sneak","on":true}`·`{"t":"use","slot":37}`·`{"t":"drop","slot":36,"all":true}` 를 받음. `useDoor` → peer 가 `door{rid}` 를 받고 `doorR{rid,result:"SENT",check:"not_opened",iron:true}` 로 답 → callback 이 `DoorReply("SENT","not_opened",true)`. peer 가 `ev k=door v="ironOpen"` → `doorAim() == "ironOpen"`.
  - "link 끊기면 기다리던 문 요청은 null": `useDoor` 뒤 답 없이 peer 를 닫음 → 5초 안에 callback(null).
  - "접속용 서버: 받은 조작을 실행기로" (478~502 줄의 Worker + FakeRunner + `LinkNet.serve` 방식): 본 서버 역할 peer 가 `sneak`·`use`·`drop`·`door` 를 보냄 → `FakeRunner.Run` 기록이 맞고, `doorR` 가 같은 rid 로 돌아옴. `aim` 을 `"open"` 으로 바꾸면 1초 안에 `ev k=door v="open"` 한 번(그대로면 다시 안 보냄).
- [ ] **Step 2: 실행해서 실패 확인** — `./gradlew -q -p tools/corebuild :harness:installDist && tools/corebuild/harness/build/install/harness/bin/harness nodeunit > <ws>/nodeunit.log 2>&1; tail -3 <ws>/nodeunit.log`. Expected: 컴파일 오류(새 메서드 없음) 또는 새 항목 실패.
- [ ] **Step 3: 구현** — 위 Interfaces 대로. `Worker` 의 `door` 처리는 `h.useDoor { r -> p.send(doorR) }`, 보내지 못하면 rid 만 담은 `doorR`. `posTick` 은 `pos` 옆에 `door` 를 같은 방식(바뀔 때만, `lastDoor[runId]`)으로. `LINK_VERSION = 2`.
- [ ] **Step 4: 통과 확인** — 같은 명령. Expected: `RESULT nodeunit N/N` (기존 27 + 새 항목), `harness linknet`·`linkcrypto`·`sched` 도 그대로 통과.
- [ ] **Step 5: 커밋** — `클라우드(3.1.0): 실행 경계·link 에 웅크리기·문·아이템 사용·버리기 (LINK_VERSION 2)`

### Task 2: 판단·저장·REST — `SessionManager`·잠금·경로

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Sessions.kt` (`move`, `moveTick`, `tick`, `boxJson`, 새 `door`·`useItem`·`dropItem`·`setLock`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt` (`ServerFile.locks`, `servers()` 읽기, `saveServers()` 쓰기, 서버 지울 때)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Http.kt` (경로·한도·`ROUTE_WORDS`)
- Test: `CloudNodeUnitTest.kt`, `tools/corebuild/harness/src/main/kotlin/WebApiTest.kt`

**Interfaces:**
- Consumes: Task 1 의 `RunHandle` 추가 메서드·`DoorReply`.
- Produces (`SessionManager`):
  - `fun move(memberId, id, east, south, jump, sneak: Boolean = false): String?` — `stop` 은 `sneak` 도 꺼져 있을 때만. `setSneak(sneak)` 를 매번 부르고, 풀 때(`moveTick` 의 기한 지남·`stop`) `setSneak(false)`.
  - `fun door(memberId, id): DoorReply` — 접속 중이 아니면 `DoorReply("NOT_ONLINE")`, 4초 안에 답이 없으면 `DoorReply("NO_ANSWER")`.
  - `fun useItem(memberId, id, slot: Int, item: String): String?` / `fun dropItem(memberId, id, slot: Int, item: String, all: Boolean): String?` — 실패하면 코드: `not_found`·`not_online`·`bad_slot`(사용 9..45, 버리기 5..45)·`changed`(그 칸의 지금 아이템 id ≠ item)·`locked`(버리기만)·`menu_open`(버리기만, `box.menu != null`)·`not_sent`(실행기가 false).
  - `fun setLock(memberId, id, slot: Int, item: String, on: Boolean): String?` — 같은 코드(`changed` 포함), 서버마다 200개 넘으면 `too_many`. 바꾸면 `saveServers` + 인벤토리 다시 알림(`inventoryDirty = true`).
  - 인벤토리 소식·`boxJson`: `"locked": [칸 번호…]` (그 서버의 열쇠와 맞는 칸). `boxJson` 에 `"door"` 도.
- REST (`Http.kt`, 모두 `whoAgreed`, 실패 = `ApiError(409, 코드, 한국어 문구)` / 칸 없음 = 400 `bad_request`):
  - `POST servers/{id}/move` 의 body 에 `sneak` (불리언) — 한도 그대로 `move:` 1200/60
  - `POST servers/{id}/door` → `ok(ex, "result" to …, "check" to …, "iron" to …)` — 한도 `door:` 60/60
  - `POST servers/{id}/inventory/use {slot, item}` · `/inventory/drop {slot, item, all}` · `/inventory/lock {slot, item, on}` — 한도 `inv:` 300/60
  - `ROUTE_WORDS` 에 `door`·`inventory`·`use`·`drop`·`lock`

- [ ] **Step 1: 실패하는 시험** — `CloudNodeUnitTest.kt` (FakeRunner, 접속 중으로 만든 뒤 `box.inventory` 를 직접 넣음 — 칸 36 = 다이아몬드 검 "전설의 검", 칸 37·38 = 같은 이름의 같은 검, 칸 9 = 흙):
  - "웅크리기: 다시 보내지 않으면 1.5초 뒤 풀림" — `move(…, 0f, 0f, false, sneak = true)` → `sneaks == [true]`, 2초 기다림 → 마지막 기록 `false`.
  - "웅크리기만 켜도 이동 중으로 침" — 위에서 1초 안에 다시 보내면 2초 뒤에도 마지막이 `true`.
  - "잠근 아이템은 다른 칸이어도 버리지 않음" — `setLock(36, 검, true)` → `dropItem(37, 검, false) == "locked"`, `drops` 비어 있음. `dropItem(9, 흙, true) == null` → `drops == [(9, true)]`.
  - "그린 뒤 바뀐 칸은 거절" — `dropItem(9, "minecraft:stone", false) == "changed"`, `useItem(9, "minecraft:stone") == "changed"`.
  - "메뉴가 열려 있으면 버리기 거절, 사용은 됨" — `box.menu` 를 채움 → `dropItem(9, 흙, false) == "menu_open"`, `useItem(9, 흙) == null`.
  - "잠금은 다시 켜도 남고, 서버를 지우면 사라짐" — `setLock` 뒤 새 `DataStore` 로 읽은 `servers(member).locks[id]` 에 열쇠, 서버 지운 뒤 없음. 인벤토리 소식의 `locked == [36, 37, 38]`.
  - "문: 실행기 답을 그대로, 접속 안 했으면 NOT_ONLINE" — `door()` = `DoorReply("SENT")`, 끊은 뒤 `result == "NOT_ONLINE"`.
  - "손이 닿는 문이 바뀌면 door 소식 한 번" — `aim = "open"` → 구독자에게 `door` 이벤트 1개(`door == "open"`), 그대로 두면 더 없음.
- [ ] **Step 2: `WebApiTest.kt` 실패하는 시험** — 접속하지 않은 서버에: `door` → `result == "NOT_ONLINE"`, `inventory/use {slot:9,item:"minecraft:dirt"}` → 409 `not_online`, `inventory/drop` 에 slot 없음 → 400, 로그 경로 모양 `servers/{…}/inventory/drop`·`servers/{…}/door`, 한도 표에 `door:` 60/60·`inv:` 300/60.
- [ ] **Step 3: 실행해서 실패 확인** — `harness nodeunit`, `harness webapi` (Task 1 Step 2 와 같은 방식). Expected: 새 항목 실패.
- [ ] **Step 4: 구현** — 위 Interfaces 대로. `locked` 칸 계산은 `ItemNames.lockKey(it.itemId, it.name.plain)` ∈ 열쇠. `door()` 는 `suggest()` 처럼 잠금 안에서 run 을 꺼내고 잠금 밖에서 `CountDownLatch` 로 4초.
- [ ] **Step 5: 통과 확인** — `harness nodeunit`·`webapi`·`members`·`license`. Expected: 모두 `RESULT … N/N`.
- [ ] **Step 6: 커밋** — `클라우드(3.1.0): 웅크리기 유지·문·아이템 사용·버리기·버리기 잠금 (판단·저장·REST)`

### Task 3: 엔진 연결 (`LocalHandle`) + 실제 서버 시험

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Runner.kt` (`LocalHandle`)
- Modify: `tools/test-server/door.js` (웅크리기 돌려주기)
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (`cloudTest` 에 문 장면 포트, 모드 인자)

**Interfaces:**
- Consumes: Task 1 의 `RunHandle`·`DoorReply`, 엔진 `AfkSession.setSneak/useDoor/useItem/dropItem`, `McConnection.doorTarget()`·`doorStashFailedAt`·`world.stateAt`, `Doors.of`.
- `LocalHandle.useDoor`: `s.useDoor()` → SENT 가 아니면 바로 `callback(DoorReply(result.name))`. SENT 면 1.5초 뒤(실행기 하나짜리 예약 스레드) `MapPanel.checkDoorLater` 와 같은 판단: `doorStashFailedAt >= 누른 시각` → `stash_failed`, 그 칸의 문 열림이 그대로면 `not_opened`/`not_closed`, `iron = !target.door.byHand`. 연결이 없어졌으면 check 없이.
- `LocalHandle.doorAim()`: `s.liveConnection?.doorTarget()` → R3 의 종류.

- [ ] **Step 1: `door.js` 에 웅크리기 돌려주기** — `server.js:121-131` 의 `sneak` 장면과 같은 방식(`entity_action` + `player_input` 의 shift → `SNEAK on`/`SNEAK off`).
- [ ] **Step 2: 실패하는 시험** — `cloudTest(base, mcPort, dupePort, walkPort, doorPort)`(모드 `cloud` 의 다섯 번째 인자), 문 장면 서버에 붙인 서버 `h4`:
  - 채팅 `tp home` 뒤 3초 안에 `door` 이벤트 `open`.
  - `POST door` → `result == "SENT"`, 채팅에 `USE` 와 `DOOR open`, 그 뒤 `door` 이벤트 `close`.
  - 채팅 `tp iron` → `door` 이벤트 `ironOpen`, `POST door` → `result == "SENT"`, `check == "not_opened"`, `iron == true`.
  - `move {sneak:true}` 한 번 → 채팅 `SNEAK on`, 다시 보내지 않으면 3초 안에 `SNEAK off`.
  - `inventory/drop {slot:36,item:<칸 36 의 id>}` → 채팅 `CLICK window=0 slot=36 button=0 mode=4`.
  - `inventory/lock {slot:36,…,on:true}` 뒤 `inventory/drop` → 409 `locked`.
  - `inventory/use {slot:37,…}` → 채팅 `HELD 1`.
- [ ] **Step 3: 실행해서 실패 확인** — 시험 서버 `node server.js 1.21.4 <stay> stay`, `<dupe> dupe`, `<walk> walk`, `<door> door` + 클라우드 서버(`-Djamsu.devLogin=true`, `premiumMode=open allowPrivateTargets=true maxAccountsPerTarget=2`) → `harness cloud http://127.0.0.1:<포트> <stay> <dupe> <walk> <door> > <ws>/cloud.log`. Expected: 새 항목 실패(문 결과가 확인 없이 옴 등).
- [ ] **Step 4: 구현** — 위 Interfaces 대로.
- [ ] **Step 5: 통과 확인** — 같은 명령. Expected: `RESULT cloud N/N` (기존 41 + 새 항목). 엔진 시험 `harness door`(1.21.4)도 그대로.
- [ ] **Step 6: 커밋** — `클라우드(3.1.0): 내장 실행기에 웅크리기·문(1.5초 확인)·아이템 사용·버리기, 실제 시험 서버 시험`

### Task 4: 웹 화면 — 키보드·웅크리기·문·인벤토리 탭

**Files:**
- Modify: `cloud/src/main/resources/web/move.js` (키보드 방식, 어느 탭에서든, 웅크리기·문)
- Create: `cloud/src/main/resources/web/inventory.js` (인벤토리 탭 그리기·사용·버리기·잠금)
- Modify: `cloud/src/main/resources/web/session.js` (`s.inventory`·`s.locked`·`s.door` 저장, `inventory`·`door` 이벤트, `showTab` 에 `inv`)
- Modify: `cloud/src/main/resources/web/index.html` (탭 버튼 `data-tab="inv"` `인벤토리|Inventory`, `#p-inv`, 이동 탭의 `#btn-sneak`·`#btn-door`·키 안내)
- Modify: `cloud/src/main/resources/web/main.js`, `style.css`
- Test: `tools/test-server/cloud/web-test.js`

**Interfaces:**
- Consumes: Task 2 의 REST·이벤트(`door {sid, door}`, `inventory {sid, inventory, locked}`, 스냅샷의 `inventory`·`locked`·`door`).
- 문 버튼 글자(앱 `showDoor`): `open` → `문 열기|Open door`, `close` → `문 닫기|Close door`, `ironOpen` → `철문 열기|Open iron door`, `ironClose` → `철문 닫기|Close iron door`, null 이면 `문 열기|Open door` 흐리게(disabled). 키보드 방식이면 글자 뒤에 ` (F)`, 웅크리기 뒤에 ` (Shift)`.
- 문 결과 → 알림(`toast`): 앱 `pressDoor` 의 결과별 쌍(NOT_READY·MENU_OPEN·NO_DOOR·SNEAK_OFFHAND·NO_EMPTY_SLOT·MOVING·NO_EMPTY_HOTBAR, SENT·BUSY 는 없음), 확인 → `checkDoorLater` 의 쌍(`stash_failed`, `not_closed`, `not_opened`, 철문이면 덧붙임). `NOT_ONLINE` = `접속 중일 때만 쓸 수 있습니다|Only available while connected`, `NO_ANSWER` = `서버가 답하지 않았습니다|The server didn't answer`.
- 인벤토리 탭(앱 `InventoryPanel` 과 같은 묶음·문구): 손에 든 것(36 + selected) / 핫바 36..44 / 갑옷·왼손 5,6,7,8,45 / 가방 9..35. 줄 = 이름(×개수)·설명(메뉴 창처럼 `appendSpans`)·[사용 (우클릭)](9..45)·[1개 버리기]/[버리기]·[전부 버리기](개수 > 1, 확인 창)·[잠금]/[잠금 해제]·`잠김` 표시(잠기면 버리기 버튼 숨김). 거절 코드 → 앱 문구(`locked`·`menu_open`·그 밖 `접속 중일 때만 쓸 수 있습니다`), `changed` = `아이템이 바뀌었습니다. 다시 확인해 주세요|The item changed. Check again`. 접속 중이 아니면 버튼을 흐리게.

- [ ] **Step 1: 실패하는 시험** — `web-test.js` (데스크톱 Chromium = 키보드 방식, `stay` 장면):
  - "키보드 방식: 조이스틱 숨김, 키 안내" — 이동 탭에서 `#stick` 이 안 보이고 키 안내에 `Shift`.
  - "채팅 탭에서도 Shift = 웅크리기" — `page.route('**/move')` 로 받은 body 를 모음 → 채팅 탭(입력칸 밖)에서 Shift 누르고 있기 → `sneak: true` 가 담긴 요청, 떼면 `sneak: false`.
  - "글 쓰는 중에는 조작 안 함" — 채팅 입력칸에 `wasd` 입력 → move 요청 없음, 입력칸 값 `wasd`. Esc → 입력칸에서 빠져나옴.
  - "F: 문이 없으면 알림" — F → 알림에 `손이 닿는 곳에 문이 없습니다` 또는 `아직 주변 정보를 받는 중입니다`.
  - "인벤토리 탭" — 탭에 아이템 줄 1개 이상(`stay` 장면이 보내는 인벤토리), [잠금] → `잠김` 표시와 버리기 버튼 사라짐, [잠금 해제] → 돌아옴.
- [ ] **Step 2: 실행해서 실패 확인** — `node web-test.js <ws>` (서버 띄우는 법은 파일 머리말). Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — 위 Interfaces 와 R6·R7 대로. 키 판단은 `move.js` 한 곳: `isTyping()`(활성 요소가 input·textarea·select·contenteditable) 또는 `!$('shade').hidden` 이면 무시.
- [ ] **Step 4: 통과 확인** — 같은 명령 + `node complete-test.mjs`. Expected: `RESULT web N/N`, `RESULT complete 21/21`.
- [ ] **Step 5: 커밋** — `웹(3.1.0): 키보드 조작·웅크리기·문 버튼·인벤토리 탭(사용·버리기·잠금)`

### Task 5: 문서·버전·내보내기

**Files:** `cloud/version.properties`(3.1.0), `CLAUDE.md`(v3 절에 "조작 (3.1.0)" 한 항목 — 경로·이벤트·link 2·시험 수), `docs/CLOUD.md` 8번(키·인벤토리), 스펙 2단계에 "조작 3.1.0 / 3단 화면 3.2.0 으로 나눔 (사용자 결정)" 한 줄, `cloud/guide/README.txt`(로그 문구를 바꾸지 않았으면 그대로).

- [ ] **Step 1:** 위 문서·버전.
- [ ] **Step 2:** 전체 시험 — `harness wire chatlimit sched linkcrypto linknet nodeunit members license webapi` (CI 와 같은 9개) + Task 3 의 `cloud` + `web-test.js`·`complete-test.mjs`. Expected: 모두 통과.
- [ ] **Step 3:** 커밋 → 브랜치 전체 검토(별도 검토자) → 고칠 것 → `main` 에 푸시 → `cloud.yml` 이 `cloud-N`(3.1.0) → 사용자가 노트북에서 `sudo /opt/jamsu-cloud/bin/update.sh`.
