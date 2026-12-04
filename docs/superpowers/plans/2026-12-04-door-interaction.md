# 문 우클릭 (v2.6.0) 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 지도 탭 버튼으로 손이 닿는(서바이벌 리치) 가장 가까운 문을 실제 게임처럼 우클릭한다 (철문 포함, 열지 말지는 서버가 정함).

**Architecture:** 문 판별·고르기·빈손 규칙은 core 의 순수 코드(`world/Doors.kt`)로 두고 서버 없이 시험한다. `McConnection` 은 이동 틱에 묶인 작은 단계 기계(빈 칸 들기 → 고개 → 우클릭·팔 → 되돌리기)로 패킷만 보낸다. 앱은 버튼·지도 테두리·알림만.

**Tech Stack:** Kotlin(core JVM / Android app), Netty, node-minecraft-protocol 시험 서버, harness.

**Spec:** `docs/superpowers/specs/2026-12-04-door-interaction-design.md`

## Global Constraints
- 리치 = min(4.5, 서버의 `block_interaction_range`(1.21.4 속성 번호 6) 최종값). 눈 높이 1.62 / 웅크림 1.27. 거리는 눈 → 실제로 누르는 점.
- 1.21.4 패킷: `USE_ITEM_ON 0x3C`(varint 손, long 위치, varint 면, float×3 커서, bool 안, bool 경계, varint 순번), `SWING 0x3A`(varint 손), `MOVE_PLAYER_ROT 0x1E`(float yaw, float pitch, byte 플래그 0x01 땅).
- 틱 하나에 이동 패킷 하나. 빠른 틱을 당기지 않는다(`wakeIfIdle` 만).
- 사용자 문구는 `tr("한국어", "English")`, 코드 주석 한국어, 이모지 없음.
- Gson 저장 클래스를 새로 만들지 않는다 (R8 규칙 변경 없음).

## Review Focus
1. 걷는 중에 누름 — 걷기가 바라보는 방향을 덮어 우클릭과 회전이 어긋나면 안 된다 (Task 4 시험: 걷는 중 누르기 뒤 LOOK·USE 순서와 yaw).
2. 누르는 도중 텔레포트·메뉴 열림·연결 끊김 — 바꿔 든 핫바 칸이 그대로 남으면 안 된다 (Task 4: 텔레포트 시 되돌림).
3. 연타 — 우클릭이 겹쳐 나가거나 이동 패킷이 초당 20번을 넘으면 안 된다 (Task 5: 연달아 누르기).
4. 문이 아닌 블록이 된 자리(누르는 사이 문이 부서짐) — 우클릭을 보내지 않는다 (Task 4 재확인 코드).
5. 서버가 리치를 줄인 뒤 / 다시 로그인(프록시 서버 이동) — 줄인 리치가 남거나 4.5 를 넘으면 안 된다 (Task 5: reach 명령).

---

### Task 1: 문 자료와 판별
**Files:** Create `tools/gen-doors.js`, `core/src/main/resources/jamsuham/doors-1.21.4.txt`(생성), `tools/corebuild/harness/src/main/resources/door-states.properties`(생성), `core/src/main/kotlin/kr/jamsuham/core/world/Doors.kt`, `tools/corebuild/harness/src/main/kotlin/DoorTests.kt`; Modify `Harness.kt`(모드 `doors`).
**Interfaces — Produces:** `object Doors { class Info(val byHand: Boolean, val open: Boolean, val upper: Boolean); fun of(state: Int): Info?; val loaded: Boolean }`
- [ ] gen-doors.js: blocks.json 의 `*_door` 21종 → `첫상태 이름 hand|iron` 줄, 시험용 `oak_lower_closed`·`oak_upper_closed`·`oak_lower_open`·`oak_upper_open`·`iron_lower_closed`·`iron_upper_closed`·`copper_upper_open`·`oak_west_upper_closed` 등과 `stone`·`oak_trapdoor`. 실행.
- [ ] 시험 `doors` 1부: 위 상태들의 byHand/open/upper, 문 아닌 것 null, 21종 모두 읽힘.
- [ ] Doors.kt 구현 (상태 − 첫 번호 = facing×16 + half×8 + hinge×4 + open×2 + powered, 참이 0).
- [ ] 통과 확인 → 커밋.

### Task 2: 고르기·겨누기
**Files:** Modify `Doors.kt`(+`DoorAim`, `DoorTargeting`), `DoorTests.kt`.
**Interfaces — Produces:** `class DoorAim(val x: Int, val y: Int, val z: Int, val face: Int, val hitX: Double, val hitY: Double, val hitZ: Double, val yaw: Float, val pitch: Float, val door: Doors.Info, val distance: Double)`;
`object DoorTargeting { const val SURVIVAL_REACH = 4.5; const val EYE = 1.62; const val SNEAK_EYE = 1.27; fun find(world: World, ex: Double, ey: Double, ez: Double, reach: Double, yaw: Float): DoorAim?; fun aimAt(world: World, bx: Int, by: Int, bz: Int, ex: Double, ey: Double, ez: Double, reach: Double): DoorAim? }`
- [ ] 시험 `doors` 2부 (flatWorld): 1.5칸 앞 닫힌 문 → 그 문, 면 3(남), yaw≈180, P 가 판 위(z=−5.0 쪽 면), 거리≈1.5 / 4.6칸 → null, 리치 3.0 이면 3.2칸 문 null / 앞에 돌벽 → null / 청크 밖 너머 → null / 둘이면 가까운 것 / 눈이 판 안 → 그 문 제외 / 동쪽 문 yaw≈−90 / 위층에서 아래 문 pitch>0 / aimAt 이 문 아닌 칸에 null.
- [ ] 구현: 칸마다 상자 가운데 광선의 입구 점(슬랩 방식) → 안 되면 눈에 가장 가까운 점(상자 안쪽 0.05) 한 번 더. 가림 = 눈→P 선분이 주변 칸(문 두 칸 제외) 상자와 교차(슬랩), 상태 음수 = 막힘.
- [ ] 통과 → 커밋.

### Task 3: 빈손 규칙
**Files:** Modify `Doors.kt`(+`DoorUse`, `DoorUseResult`, `DoorRules`), `DoorTests.kt`.
**Interfaces — Produces:** `enum class DoorUse { SENT, NOT_READY, MENU_OPEN, NO_DOOR, SNEAK_OFFHAND, NO_EMPTY_SLOT, BUSY }`; `class DoorUseResult(val result: DoorUse, val target: DoorAim?)`;
`object DoorRules { class Plan(val refuse: DoorUse?, val switchTo: Int?); fun plan(byHand: Boolean, sneaking: Boolean, mainEmpty: Boolean, offEmpty: Boolean, emptyHotbar: Int?): Plan }`
- [ ] 시험 `doors` 3부 (표): 나무·빈손 → 바로 / 나무·아이템 → 바로 / 철·아이템·빈칸 2 → 2 로 / 철·아이템·빈칸 없음 → NO_EMPTY_SLOT / 철·빈손 → 바로 / 웅크림·아이템 → 빈칸으로 / 웅크림·왼손 → SNEAK_OFFHAND / 웅크림·빈손 → 바로.
- [ ] 구현 → 통과 → 커밋.

### Task 4: 연결에서 누르기
**Files:** Modify `core/src/main/kotlin/kr/jamsuham/core/net/McConnection.kt`, `core/src/main/kotlin/kr/jamsuham/core/AfkSession.kt`.
**Interfaces — Consumes:** Task 1~3. **Produces:** `McConnection.reach: Double`, `fun doorTarget(): DoorAim?`, `fun useDoor(): DoorUseResult`, `fun useBlockAt(x: Int, y: Int, z: Int, face: Int, cx: Float, cy: Float, cz: Float, swing: Boolean): Boolean`; `AfkSession.useDoor(): DoorUseResult`.
- [ ] PlayOut 에 `MOVE_PLAYER_ROT 0x1E`, `SWING 0x3A`, `USE_ITEM_ON 0x3C`. 속성 6 → `blockReach = min(4.5, 값)` (LOGIN 에서 4.5 로).
- [ ] 보낸 회전 기억(`sentYaw/sentPitch`), 가만히 있을 때 회전이 바뀌었으면 `ROT`(1초 알림과 겹치면 `POS_ROT`).
- [ ] 단계 기계 `DoorJob`(이벤트 루프 전용): 바꿔 들기 → 고개(그 틱 이동 패킷에 실림, `lookHold` 2틱 동안 걷기가 yaw/pitch 를 안 덮음) → 다음 틱 재확인(문·메뉴·PLAY) 후 USE(+SWING) → 바꿔 들었으면 2틱 뒤 되돌림. 진행 중에는 빠른 틱. 텔레포트 받으면 취소(되돌림 포함). 끝나고 200ms 동안 BUSY.
- [ ] `useDoor()`: 호출한 스레드에서 판단(준비·메뉴·대상·규칙) → 이벤트 루프에 작업 넣기(`wakeIfIdle`).
- [ ] core 컴파일 → 커밋 (동작 시험은 Task 5).

### Task 5: 시험 서버 장면과 통합 시험
**Files:** Modify `tools/test-server/server.js`(장면 `door`), `DoorTests.kt`(+`doorTest(port)`, `doorViaTest(port)`), `Harness.kt`.
- [ ] 장면 `door`: 1.21.4 = 평평한 땅 + 나무 문 A(10,64~65,−6 북향)·철문 B(16,…)·벽 뒤 문 C(4,…, 벽 4,64~65,−5), 인벤토리(36 돌·37 흙), 받은 회전 바뀜 `LOOK`·우클릭 `USE x y z face cx cy cz hand seq`·`SWING hand`·`HELD slot` 채팅, 나무 문 여닫기(`DOOR open|closed`), 철문 `DOOR denied`(채팅 `lock` 뒤에는 열림), 순번 답. 채팅 명령 `tp home|iron|wall|far`, `lock`, `fill`, `offhand`, `menu`, `reach N`. 다른 버전 = 받은 우클릭·팔만 돌려줌.
- [ ] `harness door <포트>`: 스펙 6.6 의 확인 항목 + Review Focus 1·3·5 (걷는 중 누르기, 연타, reach 6 → 4.5).
- [ ] `harness doorvia <포트>`: `useBlockAt(10, 64, −6, 3, …, swing = true)` → `USE 10 64 -6` 면 3·`SWING`.
- [ ] 1.21.4 에서 `door`, 1.8.8·1.12.2·1.21.8·26.1 에서 `doorvia` 통과 → 커밋.

### Task 6: 앱 화면
**Files:** Modify `app/src/main/kotlin/kr/jamsuham/app/SessionHub.kt`, `MapPanel.kt`.
- [ ] `SessionHub.useDoor(serverId): DoorUseResult` (클라우드면 NOT_READY).
- [ ] MapPanel: 웅크리기 아래 문 버튼(글자 4가지, 대상 없으면 흐리게·안 눌림), 지도 대상 칸 테두리, 거절 알림, 1.5초 뒤 안 바뀌었으면 알림, 안내 글 한 줄.
- [ ] `:appcheck:compileKotlin -Pflavor=github` / `play` → 커밋.

### Task 7: 마무리
- [ ] `gradle.properties` 2.6.0, CLAUDE.md(구조·시험·다음 할 일), 기존 시험(physics·shapes·walk·knock·sneak·demo) 다시.
- [ ] smoke.yml(브랜치) 통과, 별도 검토자 한 명이 브랜치 전체 검토 → 고칠 것 반영.
- [ ] 사용자에게 결과 보고 + main 합치기·푸시 여부 묻기.
