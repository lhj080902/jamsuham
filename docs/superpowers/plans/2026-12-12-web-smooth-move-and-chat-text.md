# 웹 3.7.0 누르는 즉시 부드럽게 움직이기 · 채팅 밑줄과 얇은 글씨 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹에서 방향을 누르는 즉시 지도가 부드럽게 움직이고, 노트북은 같은 입력을 그대로 따라 걸어 화면과 실제 자리가 어긋나지 않게 한다. 채팅의 흰 밑줄과 얇은 그림 글자도 고친다.

**Architecture:** 브라우저가 50ms 틱마다 입력을 녹음해 보내고, 같은 걷기 계산(`Body.kt` 를 옮긴 `walk.js`)으로 먼저 움직인다. 엔진은 `InputTape` 로 그 녹음을 한 틱에 하나씩 재생하고, 틱이 끝난 순간의 상태(`MoveState`)를 실행기가 SSE `motion` 으로 초당 10번까지 알린다. 브라우저는 같은 틱끼리 견주어 다를 때만 고친다.

**Tech Stack:** Kotlin/JVM 17 (core·cloud), JDK `HttpServer`(REST + SSE), 순수 JS ES 모듈(빌드 도구 없음), 시험은 harness(Kotlin)·node·Playwright.

**Spec:** `docs/superpowers/specs/2026-12-12-web-smooth-move-and-chat-text-design.md` (아래의 "설계 N" 은 이 문서의 번호)

## Global Constraints

- 한 틱 50ms. 마인크래프트 서버가 받는 이동 패킷은 어느 1초 구간에서도 **21개 이하**(순간이동 확인 빼고). 실제 게임보다 더 잘 지나가게 만들지 않는다.
- 녹음: 방향 −100~100 정수, 양쪽 모두 `n / 100.0`. 비트 1 = 점프, 2 = 웅크리기. `run` = `[A-Za-z0-9-]{1,32}`. 요청 하나에 조각 60개·합쳐 60틱까지. 노트북이 쌓아 두는 틱 60개까지.
- 재생 시작 = 첫 틱을 받고 0.1초 뒤 또는 `end`. 다음 틱을 1.5초 기다려도 없으면 버린다. 버린 번호는 최근 8개 기억.
- 브라우저: 보내기는 시작·끝 바로, 그 사이 0.1초마다, 기다리는 요청 4개까지. 확인 못 받은 틱 40개 초과면 버림. 맞추기용으로 최근 60틱의 입력과 결과를 기억. 밀린 틱은 4개까지만. `next − tick > 6` 이면 한 틱을 52.5ms 로.
- 맞추기: 같음 = 0.001칸, 고칠 때 0.2초, 8칸 넘으면 바로. 따라가기는 0.15초 뒤, 다른 사람은 0.3초 뒤.
- `motion` 은 달라졌을 때만 초당 10번까지, 다른 사람은 초당 5번까지. 줄이 50개 넘게 밀린 연결은 건너뜀. 최근 3초 안에 지도를 물었거나 재생 중일 때만.
- 발 둘레 지형: 40×40×32칸, 만들기 0.5ms 안(PC), 0.25초에 한 번까지. **화면에 그리지 않는다** (광물 탐지기가 되지 않게).
- `Wire.API` 1·`CloudEntry` 그대로. `LinkCrypto.LINK_VERSION` **4**. 클라우드 버전 **3.7.0**. 예전 이동 요청 `{east, south, jump, sneak}` 과 `pos`·`door` 소식은 남긴다.
- 화면 문구는 존댓말 + `t('한국어', 'English')`. 이모지 금지(단색 BMP 기호만). 서버 기록에 입력·좌표·비밀 값을 찍지 않는다.
- 커밋은 로컬 브랜치 `web-smooth-move` 에만. **main 합치기·푸시는 사용자에게 묻고 한다.** 커밋 글 끝에 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

설계가 암시하지만 성공 기준에 없는 것. 앞에 있을수록 먼저 부딪힐 만하다.

1. **걷는 도중 잠수가 끊겼다 다시 붙음**(킥·서버 재시작): 새 접속에서 저절로 걸어가지 않고, 계속 누르고 있으면 다시 걷는다. → Task 7 Step 1
2. **걷는 도중 다른 서버를 고름**: 앞 서버의 캐릭터는 멈추고, 새 서버는 손을 떼었다 다시 누를 때까지 안 움직인다. → Task 8 Step 1
3. **걷는 도중 죽어서 리스폰**: 화면이 리스폰한 자리로 1초 안에 옮겨지고 죽은 자리에 남지 않는다. → Task 10 Step 2
4. **초당 20~30장만 그리는 폰**(절전 모드)이나 화면이 0.3초 멈춤: 느린 화면에서도 걷는 거리가 그대로이고, 멈췄다 돌아와도 고쳐지는 일이 없다. → Task 7 Step 1
5. **망가졌거나 일부러 꾸민 녹음 요청**(소수·음수 `from`·아주 큰 틱 수·배열 아닌 값): 400 으로 거절되고 잠수는 그대로다. → Task 6 Step 1

## 파일 나누기

| 파일 | 맡는 것 |
|---|---|
| 새 `core/…/world/InputTape.kt` | 받은 틱을 순서대로 두고 틱마다 하나씩 (순수) |
| 새 `core/…/world/NearShapes.kt` | 발 둘레 충돌 모양 만들기·열쇠·캐시 |
| `core/…/world/Body.kt`·`World.kt`·`net/McConnection.kt` | 한 틱의 판단을 `Body` 로 모음, 섹션·모양 번호 읽기, 녹음·틱 시각·`MoveState` |
| 새 `cloud/…/Motion.kt` | `motion`·`near`·녹음 조각의 JSON, 무엇을 언제 보낼지(`MotionFeed`) |
| `cloud/…/Runner.kt`·`MapView.kt`·`link/*.kt`·`Sessions.kt`·`Http.kt` | 실행 경계·링크·회원 쪽·REST |
| 새 `web/walk.js` | `Body`·`World.hits`·`dropDistance` 를 옮긴 걷기 계산 (순수) |
| 새 `web/follow.js` | 시계 맞추기·이어 그리기·화살표 돌리기·격자 여유 (순수, `glide.js` 대신) |
| 새 `web/steer.js` | 녹음·보낼 조각·맞추기 (순수, 시각은 인자로 받음) |
| `web/move.js`·`map.js`·`session.js` | 키·조이스틱 → `steer`, 그리기, 소식 연결 |
| `web/glyphrules.js`·`glyphs.js`·`chat.js`·`style.css` | 그림 글자 크기 맞추기, 밑줄 |
| 새 `tools/test-server/course.js` | 장애물을 놓고 받은 이동을 세는 장면 |
| 새 `tools/test-server/cloud/` `delay-relay.js`·`walk-test.mjs`·`follow-test.mjs`·`steer-test.mjs`·`web-walk-test.js` | 지연 중계, 순수 시험, 성공 기준 1~9 |

자주 쓰는 명령 (Git Bash, 저장소 맨 위에서). 아래에서 **빌드**는 첫 줄, **H**는 둘째 줄의 실행 파일이다:

```bash
./gradlew -p tools/corebuild :harness:installDist :cloud:installDist
H=tools/corebuild/harness/build/install/harness/bin/harness
```

---

### Task 1: 입력 녹음 재생기와 한 틱의 판단 (core, 서버 없이)

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/world/InputTape.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/world/Body.kt:43-61`
- Create test: `tools/corebuild/harness/src/main/kotlin/TapeTests.kt` / Modify: `Harness.kt:446` (모드 `tape`)

**Interfaces — Produces:**

```kotlin
class TapeFrame(val east: Int, val south: Int, val bits: Int) {
    val dx: Double; val dz: Double      // n / 100.0
    val jump: Boolean; val sneak: Boolean
    val pressed: Boolean                // 방향이나 점프
}
class InputTape {
    val run: String?; val tick: Int; val next: Int   // 열린 녹음이 없으면 null·0·0
    val pressed: Boolean                             // 열려 있고 마지막에 재생한 틱이 눌려 있었는지
    fun offer(run: String, from: Int, frames: List<TapeFrame>, end: Boolean, nowMs: Long): Boolean  // 새 틱·end 를 받아들였으면 true
    fun poll(nowMs: Long): Poll                      // 엔진 틱마다 한 번
    fun played(run: String, tick: Int): Boolean      // 그 틱까지 재생했거나, 이미 닫혔거나 버려진 번호면 true
    fun drop()
    sealed interface Poll { object None; object Wait; class Play(val frame: TapeFrame) }
    companion object { const val START_MS = 100L; const val GIVE_UP_MS = 1500L; const val MAX_AHEAD = 60; const val REMEMBER = 8 }
}
// Body
fun wantSneak(on: Boolean, loaded: Boolean): Boolean               // applySneak 의 몸 쪽 규칙. 돌려주는 값 = 실제 상태
fun advance(ax: Double, az: Double, jump: Boolean, loaded: Boolean): Boolean  // 움직일 것이 있으면 tick 하고 true, 아니면 stop 하고 false
```

규칙: `from > next` 인 조각은 통째로 버린다. 겹치면 새 틱만 붙인다. 60개를 넘는 틱은 자르고, 잘렸으면 그 조각의 `end` 도 무시한다. 새 번호는 `from = 0` 일 때만 열고, 열려 있던 것은 기억한 뒤 버린다. `end` 가 붙은 마지막 틱을 꺼내는 순간 `run` 은 null 이 된다(꺼낼 틱이 없으면 `offer` 가 바로 닫는다). 이벤트 루프에서만 쓰므로 잠금은 없다.

- [ ] **Step 1: 실패하는 시험** — `tapeTest()`. 도우미: `f(e, s, b = 0)` = `TapeFrame`, `xs(tape, now)` = `poll` 을 `Play` 가 아닐 때까지 불러 모은 `east` 목록.

```kotlin
// 시작 여유
t.offer("a-1", 0, listOf(f(1,0), f(2,0)), false, 1000)
c.check("0.1초 동안 기다림", t.poll(1050) is Wait && t.tick == 0 && t.next == 2)
c.check("0.1초 뒤부터 차례대로", xs(t, 1100) == listOf(1, 2) && t.tick == 2)
// 빠짐·겹침·순서 바뀜
c.check("중간이 빈 조각은 버림", !t.offer("a-1", 5, listOf(f(9,0)), false, 1150) && t.next == 2)
c.check("겹치면 새 틱만", t.offer("a-1", 0, listOf(f(1,0), f(2,0), f(3,0)), false, 1160) && xs(t, 1160) == listOf(3))
c.check("뒤늦은 조각은 그대로", !t.offer("a-1", 0, listOf(f(1,0)), false, 1170) && t.next == 3)
// 기다리다 버리기
c.check("1.5초 안에는 기다림", t.poll(2600) is Wait && t.run == "a-1")
c.check("1.5초가 지나면 버림", t.poll(2700) is None && t.run == null)
c.check("버린 번호는 다시 안 열림", !t.offer("a-1", 0, listOf(f(1,0)), false, 2710) && t.run == null)
// end
t2.offer("b-1", 0, listOf(f(1,0)), true, 0)
c.check("end 면 바로 시작하고 마지막 틱에 닫힘", xs(t2, 0) == listOf(1) && t2.run == null && !t2.pressed)
// 나중 창이 이김
t3.offer("c-1", 0, List(5) { f(1,0) }, false, 0); t3.offer("d-1", 0, listOf(f(7,0)), false, 10)
c.check("나중에 연 녹음이 이기고 앞 녹음의 뒤 조각은 무시", t3.run == "d-1" && !t3.offer("c-1", 5, listOf(f(1,0)), false, 20) && xs(t3, 200) == listOf(7))
// 상한, 문 차례
c.check("60틱까지만, 잘린 조각의 end 는 무시", t4.offer("e-1", 0, List(80) { f(1,0) }, true, 0) && t4.next == 60 && xs(t4, 0).isEmpty() && t4.run == "e-1")
c.check("문 차례: 아직 → 재생한 뒤 → 닫힌 뒤, 모르는 번호는 아직", before == false && after == true && closed == true && unknown == false)
// Body: 예전 조건과 같은 뜻
c.check("천장 아래에서는 웅크리기가 안 풀림", body.wantSneak(false, true) && body.sneaking)
c.check("청크가 없으면 속도를 버리고 false", !b2.advance(1.0, 0.0, false, loaded = false) && b2.vx == 0.0 && b2.vz == 0.0)
c.check("입력이 없어도 속도가 남아 있으면 움직임", b3.advance(0.0, 0.0, false, true))
```

- [ ] **Step 2:** 빌드 → 컴파일 실패(`InputTape` 없음)를 확인한다.
- [ ] **Step 3:** `InputTape.kt` 를 만들고 `Body` 에 두 함수를 더한다. `advance` 의 조건은 `McConnection.kt:1585` 의 `(moving || wantsJump || body.active) && loaded` 그대로다.
- [ ] **Step 4:** 빌드 후 `$H tape` → `RESULT tape n/n`. `$H physics` → `RESULT physics 52/52`.
- [ ] **Step 5: Commit** — `core(3.7.0): 입력 녹음 재생기 InputTape, 한 틱의 판단을 Body 로`

---

### Task 2: 엔진이 녹음을 재생하고 틱 시각을 지킨다

**Files:**
- Modify: `core/…/net/McConnection.kt` — 순간이동 1404-1444, 틱 1462-1541, `tickMovement` 1565-1621, `applySneak` 1641-1660, `inputMoving` 1211, `START_CONFIGURATION`·로그인 처리
- Create: `tools/test-server/course.js` / Modify: `tools/test-server/server.js:133` (장면 `course`)
- Test: `TapeTests.kt` (모드 `tapewalk <포트>`), `DoorTests.kt` (모드 `door`)

**Interfaces:**
- Consumes: Task 1.
- Produces (`McConnection`):

```kotlin
/** 틱이 끝난 순간의 값 한 벌. 녹음이 닫혔으면 run = null, tick = next = 0 */
data class MoveState(val run: String?, val tick: Int, val next: Int, val x: Double, val y: Double, val z: Double,
    val vx: Double, val vy: Double, val vz: Double, val ground: Boolean, val sneak: Boolean, val yaw: Float)
@Volatile var moveState: MoveState?      // 플레이 상태가 아니거나 위치를 모르면 null
fun offerTape(run: String, from: Int, frames: List<TapeFrame>, end: Boolean): Boolean   // 아무 스레드, 플레이 상태가 아니면 false
fun afterTape(run: String, tick: Int, action: () -> Unit)   // 이벤트 루프에서 부름. played 면 바로, 아니면 그 틱 뒤, 길어도 2초 뒤
```

- `course` 장면: 평평한 땅(`sendFlatChunks`), 처음 자리 (10.5, 64, −3.5). 채팅 명령 `set x y z 이름[:상태]` → `SET`, `tp x y z` → `TP`, `vel vx vy vz`(칸/틱) → `VEL`, `die` → 체력 0 뒤 리스폰을 (10.5, 64, −3.5)에, `clear` → 놓은 블록과 세던 값을 지움, `stat` → `STAT n=<이동 패킷 수> max=<어느 1초 구간의 최대> x=<x> y=<y> z=<z>`(좌표는 반올림 없이). 순간이동 확인 뒤의 첫 위치 패킷은 세지 않는다.

정한 것:

- **입력 읽기**: 방향 비트(`movementInput and 0x0F`, 접속 직후 걷기만 씀)나 `frozen` 이면 예전대로 하되 녹음의 틱은 하나 꺼내 버린다. 아니면 녹음이 열려 있는 동안은 녹음만 본다. `offerTape` 로 녹음이 열리는 순간 `stickX`·`stickZ` 와 점프 비트를 0 으로 한다(방향 비트는 그대로).
- **`Wait`**: `applySneak`·`body.advance`·위치 패킷·1초 알림을 쉬고, `doorBeforeMove`·`doorLook` 은 돈다. 고개가 돌아갔으면 `MOVE_PLAYER_ROT` 만. 속도는 버리지 않는다.
- 녹음이 열려 있으면 `tickMovement` 는 늘 true.
- `inputMoving()`: 녹음이 열려 있으면 `tape.pressed`, 아니면 예전 조건. 걷다가 멈춘 뒤의 빈 틱은 움직이는 것이 아니다.
- **틱 시각**: 다음 예정 = 앞 예정 + 50ms. 그 시각이 이미 지났으면 지금 + 50ms. 깨우기(`wakeTicks`)는 빠른 틱이 도는 중이면 아무것도 안 하고, 쉬는 중이면 `max(지금, 마지막 틱 + 50ms)` 에 예약한다. `START_CONFIGURATION`·로그인에서 `fastTick = false` 와 `tape.drop()`.
- `moveState` 는 틱 끝에 새로 만들고, 조각을 받아 `next` 만 바뀐 때는 `copy(next = …)`. 순간이동·밀림은 다음 틱에 실린다.

- [ ] **Step 1: 실패하는 시험** — `tapeWalkTest(port)`. 기대값은 `Body(s.liveConnection!!.world)` 에 같은 틱을 먹여 만든 자취 `want[0..n]`.

```kotlin
c.check("40틱 걷기: 멈춘 자리가 계산과 똑같음", abs(x() - want.last().x) < 1e-9 && abs(z() - want.last().z) < 1e-9)
c.check("알린 상태는 모두 그 틱의 값 (${seen.size}개)", seen.isNotEmpty() && seen.all { near(it, want[it.tick]) })   // 5ms 마다 moveState 를 읽어 모음
c.check("조각이 겹치고 순서가 바뀌어도 같은 자리", near(x(), want2.last().x))
c.check("비면 그 자리에서 기다렸다 이어 걸음", stillDuringGap && near(x(), want3.last().x))
c.check("1.5초 넘게 비면 버리고 멈춤", s.liveConnection!!.moveState!!.run == null && stopped)
c.check("흔들리게 보내고 웅크리기·순간이동·밀림을 섞어도 1초에 21개까지 (max $max)", max in 1..21)
c.check("쉬다가 톡톡 눌러도 1초에 21개까지 (max $max2)", max2 in 1..21)
```

`DoorTests.kt`: 문 장면에서 리치 밖에 서서 문까지 걷는 녹음을 한 번에 보내고 `afterTape(run, 마지막 틱) { s.useDoor() }` → `DOOR open` 이 오고, 같은 순간 바로 부른 `useDoor()` 는 `NO_DOOR`.

- [ ] **Step 2:** `node tools/test-server/server.js 1.21.4 25575 course` 를 띄우고 빌드 → `$H tapewalk 25575` 가 컴파일에서 실패하는 것을 본다.
- [ ] **Step 3:** 위 "정한 것"대로 `McConnection` 과 장면을 만든다. `applySneak` 은 `sneakWanted = body.wantSneak(sneakWanted, canWalk)` 와 예전 알림 패킷으로 줄인다.
- [ ] **Step 4:** `$H tapewalk 25575` → `RESULT tapewalk n/n`. 이어서 각 장면을 띄우고 `physics`·`shapes`·`walk`·`stick`·`knock`·`sneak`(1.8.8·1.21.4)·`sneakroof`·`door`(1.21.4)·`drop` 이 모두 통과하는지 본다. 앱도 컴파일한다: `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github`, 그리고 `-Pflavor=play`.
- [ ] **Step 5: Commit** — `core(3.7.0): 녹음 재생, 밀리지 않는 50ms 틱, 틱마다의 상태 MoveState`

---

### Task 3: 발 둘레 충돌 모양 (core)

**Files:**
- Create: `core/…/world/NearShapes.kt` / Modify: `core/…/world/World.kt:60-71` 근처와 `Collision`(260-292)
- Create test: `tools/corebuild/harness/src/main/kotlin/NearTests.kt` / Modify: `Harness.kt` (모드 `near`)

**Interfaces — Produces:**

```kotlin
class NearShapes(val key: String, val x0: Int, val y0: Int, val z0: Int, val minY: Int,
    val shapes: List<IntArray>,   // 0 = 빈 모양, 1 = 꽉 찬 칸(안 받은 청크), 그 뒤 = 나온 순서. 상자마다 숫자 6개, 1/32칸
    val cells: ByteArray) {       // ((y−y0)*40 + (z−z0))*40 + (x−x0)
    companion object { const val SX = 40; const val SY = 32; const val SZ = 40
        fun of(world: World, x: Double, y: Double, z: Double): NearShapes? }  // 모양이 254가지를 넘으면 null
}
class NearCache { fun get(world: World, x: Double, y: Double, z: Double, nowMs: Long): NearShapes?; val builds: Int }
// World·Collision (internal)
fun sections(cx: Int, cz: Int): Array<ShortArray?>?   // 청크가 없으면 null
fun shapeId(state: Int): Int; fun shape(id: Int): IntArray
```

시작 칸 = `(floor(발) and 7.inv()) − 16`, 세 축 모두. 열쇠 = `"$x0:$y0:$z0:" + (모양·칸의 CRC32 16진수)` — 내용이 같으면 같은 열쇠라서, 먼 곳의 청크가 바뀌어도 화면이 다시 받지 않는다. 캐시는 구역이 바뀌었으면 바로, `world.version` 만 바뀌었으면 0.25초에 한 번까지 다시 만든다. 청크마다 섹션 배열을 바로 훑고, 섹션이 null 이거나 높이 밖이면 빈칸이다.

- [ ] **Step 1: 실패하는 시험** — `flatWorld()` 에 문·계단·울타리·랜턴·피스톤 팔을 놓고:

```kotlin
c.check("모든 칸이 실제 충돌 상자와 같음", wrong == 0)   // 51,200칸: 청크 있으면 Collision.boxes(stateAt) * 32, 없으면 번호 1
c.check("구역: 발 칸을 8의 배수로 내려 −16 부터", n.x0 == -8 && n.y0 == 48 && n.z0 == -8)   // 발 (8.5, 64, 8.5)
c.check("7칸 옮겨도 같은 구역, 8칸이면 다른 구역", NearShapes.of(w, 15.5, 64.0, 8.5)!!.x0 == -8 && NearShapes.of(w, 16.5, 64.0, 8.5)!!.x0 == 0)
c.check("구역 밖 블록이 바뀌면 열쇠 그대로, 안이면 바뀜", keyFar == key0 && keyNear != key0)
c.check("블록만 바뀌면 0.25초에 한 번까지", cache.builds == 2)   // 100ms 동안 10번 고치고 물음 → 1, 260ms 뒤 → 2
c.check("모양 254가지 넘으면 null", NearShapes.of(many, 8.5, 64.0, 8.5) == null)
println("        → 만들기 중앙값 ${ms}ms"); c.check("만들기가 느리지 않음", ms < 2.0)   // CI 여유. 내 PC 에서는 0.5 안이어야 한다
```

- [ ] **Step 2:** 빌드 → 컴파일 실패 확인.
- [ ] **Step 3:** 위 시그니처대로 만든다. 상태 번호 → 구역 안 번호는 `Collision` 의 모양 번호로 찾는 배열(`ByteArray`) 하나로 바꾼다.
- [ ] **Step 4:** `$H near` → `RESULT near n/n`, 찍힌 중앙값 ≤ 0.5ms. `$H shapes` → `RESULT shapes 42/42`.
- [ ] **Step 5: Commit** — `core(3.7.0): 발 둘레 충돌 모양 NearShapes`

---

### Task 4: 브라우저의 걷기 계산과 같은 계산인지 보는 시험

**Files:**
- Create: `cloud/src/main/resources/web/walk.js`, `tools/test-server/cloud/walk-test.mjs`
- Modify: `TapeTests.kt`·`Harness.kt` (모드 `walktrace <파일>`), `.github/workflows/cloud.yml:38-46`

**Interfaces:**
- Consumes: Task 1 `Body.wantSneak`·`advance`, Task 3 `NearShapes`.
- Produces:

```js
export function region(near)   // {k,x0,y0,z0,sx,sy,sz,minY,shapes,cells(base64)} → 계산용 자료, 모양이 틀리면 null
export function covers(r, b)   // 옆 5칸·아래 6칸·위 4칸까지 구역 안인지
export function bodyFrom(me)   // {x,y,z,vx,vy,vz,ground,sneak} 새 객체
export function step(b, f, r)  // f = [동, 남, 비트]. 한 틱 (b 를 고친다): 웅크리기 → 움직일지 → tick 또는 멈춤
```

`near.cells` 는 base64, `shapes` 는 정수 배열의 배열이다. 좌표는 `정수 / 32`. 발 칸의 번호가 1 이면 "발밑 청크 없음"이다. `Body.kt`·`World.kt` 의 이름과 순서를 그대로 옮기고, 상수 옆에 원본 이름을 적는다.

- [ ] **Step 1: 자취 파일과 시험** — `walktrace` 는 `{near, start, f: [[틱 수, 동, 남, 비트]…], path: [[x,y,z,vx,vy,vz,ground,sneak]…]}` 의 배열을 쓴다. `path` 는 `body.wantSneak` → `body.advance` 로 만든다. 장면: 평지 대각선, 조이스틱 방향(37, −81), 벽 타기, 계단·반 블록 오르기, 울타리, 열린 문, 닫힌 문, 낮은 천장에서 점프, 천장 아래 웅크리기 풀기, 웅크리고 모서리, 5칸 구멍에 떨어지기, 속도 (3.9, 0.4, −2)로 시작, 청크 끝, 그리고 씨앗이 정해진 무작위 장애물·입력 20개(200틱씩).

```js
for (const c of cases) {
  const r = region(c.near), b = bodyFrom(c.start); let bad = -1, i = 0;
  for (const [n, e, s, k] of c.f) for (let j = 0; j < n; j++, i++) { step(b, [e, s, k], r); if (bad < 0 && !same(b, c.path[i])) bad = i; }
  check(`${c.name}: ${i}틱이 모두 똑같음`, bad, -1);   // same = 8개 값이 === (반올림 없이)
}
check('장면 수', cases.length, 33);
check('망가진 구역은 null', region({ ...near0, cells: 'AA' }), null);
check('구역 끝에서는 covers 가 false', covers(r0, { x: r0.x0 + 4, y: 64, z: r0.z0 + 20 }), false);
```

- [ ] **Step 2:** 빌드 → `$H walktrace C:/…/walk.json`(임시 폴더) → `node tools/test-server/cloud/walk-test.mjs <파일>` → `walk.js` 가 없어 실패.
- [ ] **Step 3:** `walk.js` 를 옮긴다.
- [ ] **Step 4:** 같은 명령 → `RESULT walk n/n`. 그다음 `Body.JUMP` 를 0.43 으로 바꿔 시험이 **실패하는 것을 보고** 되돌린다.
- [ ] **Step 5:** `cloud.yml` 의 모드 목록에 `tape near` 를 더하고, 그 뒤에 `harness walktrace walk.json` 과 `node tools/test-server/cloud/walk-test.mjs walk.json` 을 돌리는 단계를 넣는다 (실패하면 릴리스가 멈춤).
- [ ] **Step 6: Commit** — `웹(3.7.0): 브라우저의 걷기 계산, 엔진과 같은지 보는 시험(릴리스 조건)`

---

### Task 5: 실행 경계와 접속용 서버 (LINK_VERSION 4)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Motion.kt`
- Modify: `Runner.kt:45-131,140-263`, `MapView.kt:19-107`, `link/LinkCrypto.kt:24`, `link/Worker.kt:254-304`, `link/MasterLink.kt:202-277`
- Test: `CloudNodeUnitTest.kt`(`FakeRunner` 72-120, 링크 시험 740-905), `MapTests.kt`, `WebApiTest.kt` 의 `MapPlayer`·`mapView` 쓰는 곳

**Interfaces:**
- Consumes: `MoveState`, `offerTape`, `afterTape`, `NearCache`.
- Produces:

```kotlin
// Motion.kt
class TapePiece(val run: String, val from: Int, val frames: List<TapeFrame>, val end: Boolean) { fun json(): JsonObject }
fun tapePiece(o: JsonObject): TapePiece?      // {run, from, f:[[틱 수,동,남,비트]…], end} 검사까지. 틀리면 null
class TapeSpot(val run: String, val tick: Int)
class Moved(val id: Int, val x: Double, val z: Double)
class Motion(val t: Long, val me: MoveState?, val nk: String?, val others: List<Moved>, val gone: List<Int>) {
    fun json(): JsonObject                    // {t, me:{run,tick,next,x,y,z,vx,vy,vz,ground,sneak,yaw,nk}, o:[[id,x,z]…], g:[…]} — 빈 것은 뺌
    companion object { fun parse(o: JsonObject): Motion? } }
fun NearShapes.json(): JsonObject; fun parseNear(o: JsonObject): NearShapes?
class MotionFeed {
    fun watch(now: Long)                      // 지도 요청이 왔다
    fun watched(now: Long): Boolean           // 3초
    fun next(now: Long, me: MoveState?, nk: String?, players: () -> List<MapPlayer>): Motion? }  // 보낼 것이 없으면 null
// RunHandle (FakeRunner 도)
fun steer(piece: TapePiece): Boolean
fun steering(): Boolean
fun useDoor(after: TapeSpot?, callback: (DoorReply?) -> Unit): Boolean
fun mapView(radius: Int, known: String?, nearKnown: String?, callback: (MapView?) -> Unit): Boolean
// LaunchHooks
fun motion(m: Motion) {}
// MapView.kt
class MapPlayer(val id: Int, val uuid: String, val x: Double, val z: Double)   // JSON {id, u, x, z}
class MapView(…, val grid: MapGrid?, val t: Long = 0, val me: MoveState? = null, val nk: String? = null, val near: NearShapes? = null)
```

정한 것:

- `MotionFeed.next`: `me`·`nk` 가 지난번과 같으면 `me` 를 뺀다. 다른 사람은 보는 창이 있을 때만, 0.2초에 한 번까지, 달라진 사람과 사라진 번호만. 좌표는 소수 2자리. `me` 의 값은 반올림하지 않는다.
- `LocalRunner`: 전용 스레드 `jamsu-motion` 하나가 0.1초마다(`scheduleAtFixedRate`) 보고 있거나 재생 중인 잠수만 돈다. 녹음이 닫힌 뒤 3초까지는 더 돌아 `run = null` 을 알린다. 잠수 하나의 오류가 다른 잠수를 막지 않는다. `nk` 는 보고 있을 때만 만든다.
- 지도 답과 `motion` 의 `t`·상태는 **같은 잠금 안에서** 시계 → `moveState` 순서로 읽는다. 그래야 `t` 가 큰 쪽이 늘 새 값이다.
- 재생 중에는 `setStick`·`setMovement`·`setSneak` 을 건너뛴다 (`LocalHandle`).
- 링크: `{t:"tape", run, p: 조각}`, `door` 에 `p:{run, tick}`, `map` 에 `nk`, 소식 `{t:"ev", run, k:"motion", v}`. 조각의 번호가 링크의 `run`(실행 번호)과 겹치지 않게 `p` 안에 둔다. `RemoteHandle` 은 마지막 `motion` 으로 `steering()` 을 답한다.
- `parseNear`: 칸 51,200개, 모양 2~256개, 상자 값 −32~64 가 아니면 null.

- [ ] **Step 1: 실패하는 시험** (`nodeunit` 에 추가)

```kotlin
// 조각 검사: 모두 null 이어야 한다
val bad = listOf("""{"run":"a b","from":0,"f":[]}""", """{"run":"a","from":-1,"f":[]}""", """{"run":"a","from":0.5,"f":[]}""", """{"run":"a","from":0,"f":[[1,101,0,0]]}""",
    """{"run":"a","from":0,"f":[[61,0,0,0]]}""", """{"run":"a","from":0,"f":[[0,0,0,0]]}""", """{"run":"a","from":0,"f":[[1,0,0,4]]}""", """{"run":"a","from":0,"f":[[1.5,0,0,0]]}""", """{"run":"a","from":0,"f":5}""", """{"from":0,"f":[]}""")
c.check("망가진 녹음 조각은 모두 거절", bad.all { tapePiece(JsonParser.parseString(it).asJsonObject) == null })
c.check("조각 왕복: 묶은 틱을 풀고 다시 묶음", back.frames.size == 5 && piece.json() == back.json())
c.check("motion 왕복: 좌표가 한 비트도 안 바뀜", Motion.parse(m.json())!!.me == m.me)   // x = 10.123456789012345
// MotionFeed
c.check("달라진 것이 없으면 안 보냄", feed.next(100, me, "k", { ps }) != null && feed.next(200, me, "k", { ps }) == null)
c.check("다른 사람은 0.2초에 한 번, 달라진 사람만", ids == listOf(listOf(1, 2), emptyList(), listOf(2)))
c.check("범위 밖으로 간 사람은 g 에", gone == listOf(1))
c.check("지도를 물은 지 3초가 지나면 me 만", late!!.me != null && late.others.isEmpty())
// 링크
c.check("link: 녹음·문 차례·지형 열쇠가 접속용 서버까지", run.pieces.single().run == "a-1" && run.doorSpots.single()!!.tick == 7 && run.mapAsks.last().third == "nk1")
c.check("link: motion 이 본 서버의 hooks 로, steering 도", got.single().me!!.run == "a-1" && h.steering())
c.check("LINK_VERSION 4", LinkCrypto.LINK_VERSION == 4)
```

`mapgrid` 의 JSON 왕복 검사에는 플레이어 `id`, `t`, `me`, `near` 를 더한다.

- [ ] **Step 2:** 빌드 → 컴파일 실패 확인.
- [ ] **Step 3:** 위대로 만든다. `LocalHandle.useDoor(after, …)` 는 `after` 가 있으면 이벤트 루프에서 `afterTape` 안으로 지금의 본문을 옮기고, `pressedAt` 은 그때 잰다.
- [ ] **Step 4:** `$H nodeunit`·`mapgrid`·`linknet`·`linkcrypto`·`sched` → 모두 `n/n`.
- [ ] **Step 5: Commit** — `클라우드(3.7.0): 실행 경계에 녹음·움직임 소식, 접속용 서버 연결 버전 4`

---

### Task 6: 회원 쪽과 REST

**Files:**
- Modify: `Sessions.kt:280-420,636-645,1335-1385,1422-1453`, `Http.kt:320-327,726-752,798-807`
- Test: `CloudNodeUnitTest.kt`, `WebApiTest.kt:1218-1245` 와 조작 시험

**Interfaces:**
- Consumes: Task 5.
- Produces:

```kotlin
fun steer(memberId: String, id: String, piece: TapePiece): String?     // 실패 이유, 성공은 null
fun door(memberId: String, id: String, after: TapeSpot? = null): DoorReply   // 6초까지 기다림
fun map(memberId: String, id: String, radius: Int, known: String?, nearKnown: String? = null): MapReply
```

REST: `POST servers/{id}/move` 는 몸에 `run` 이 있으면 녹음(틀리면 400 `bad_request`, 접속 중이 아니면 409 `not_sent`), 없으면 예전 그대로. `door` 는 `{run, tick}` 이 있으면 차례대로. `map` 은 `nk` 를 받고 답의 `view` 에 `t`·`me`·`near`. SSE `motion` = `Motion.json()` + `sid`.

정한 것:

- `steer` 는 접속 중인지·`position()` 이 있는지 보고 실행기에 넘긴 뒤 `moveUntil = 지금 + 1.5초`, `moving` 에 넣는다.
- `moveTick` 은 `run.steering()` 인 동안 `moveUntil` 을 계속 미룬다. 그래서 녹음이 닫힌 뒤 1.5초가 지나면 남아 있던 웅크리기가 풀린다.
- `motion` 은 회원 잠금 없이 `gen` 이 지금 실행인지만 보고, `queue.size >= 50` 인 연결은 건너뛴다.
- `api()` 첫머리: `servers/{id}/move`·`map` 의 POST 는 `limit("ipmove:$ip", 3000, 60)`, 나머지는 예전 `ip:` 600. 회원 한도(이동 1,200·지도 300)는 그대로.

- [ ] **Step 1: 실패하는 시험**

```kotlin
// nodeunit
c.check("녹음: 실행기에 그대로 넘기고, 접속 중이 아니면 거절", ok == null && run.pieces.size == 1 && offline != null)
c.check("녹음이 열린 동안은 1.5초가 지나도 안 풀고, 닫히면 1.5초 뒤 웅크리기를 풂", keptWhileSteering && run.sneaks.lastOrNull() == false)
c.check("움직임 소식은 보는 창마다, 줄이 50개 밀린 창은 건너뜀", fast.size == 1 && slow.isEmpty())
c.check("앞 실행의 늦은 움직임 소식은 버림", stale.isEmpty())
c.check("문: 차례를 실행기에 넘김", run.doorSpots.last()!!.let { it.run == "a-1" && it.tick == 7 })
// webapi
c.check("망가진 녹음은 400 이고 잠수는 그대로", badBodies.all { post("move", it).status == 400 } && run.pieces.isEmpty())   // Task 5 의 목록 + 조각 61개
c.check("예전 이동 요청도 그대로 됨", post("move", """{"east":1,"south":0}""").status == 200)
c.check("이동·지도는 IP 600 한도와 따로", (1..700).all { move().status != 429 } && info().status == 200)   // 회원 한도 1,200 안
c.check("지도 답에 t·me·near, nk 가 같으면 near 없음", full.has("near") && full.has("me") && !again.has("near"))
```

`WebApiTest.kt:1219` 의 한도 표에 `listOf("ipmove:", 3000, 60, false)` 를 더한다.

- [ ] **Step 2:** 빌드 → 실패 확인. **Step 3:** 구현. **Step 4:** `$H nodeunit`·`webapi`·`members`·`license`·`wire` → 모두 `n/n`.
- [ ] **Step 5: Commit** — `클라우드(3.7.0): 녹음 이동·motion 소식·문 차례·이동 요청 한도`

---

### Task 7: 화면을 모르는 판단 — 따라가기와 조종 (web, 순수)

**Files:**
- Create: `web/follow.js`, `web/steer.js`, `tools/test-server/cloud/follow-test.mjs`, `tools/test-server/cloud/steer-test.mjs`

**Interfaces:**
- Consumes: Task 4 `walk.js`.
- Produces (시각은 모두 `performance.now()` 의 ms 를 인자로):

```js
// follow.js
export const GRID_MARGIN = 10; export const SNAP = 8;
export function gridDrift(p, grid)        // glide.js 의 것 그대로
export function serverClock()             // { seen(t, now), at(now) } — at = now − (최근 30개의 now − t 가운데 최솟값)
export function track(delay, hold)        // { push(t, p), at(serverNow) → {x, z, y?}|null, busy(serverNow), clear() }
export function turn(cur, to, dt)         // 도. 가까운 쪽으로, 약 0.1초에 걸쳐
// steer.js
export function pilot(id)                 // id = 창마다 다른 무작위 글자
// { live(on), me(me, t, now), region(near), press(e, s, bits, now), tick(now), out(now) → {run,from,f,end}|null, done(), hide(now) → {…}|null,
//   view(now) → {x,y,z,yaw}|null(따라가기), open() → bool, spot() → {run,tick}|null, reset(), fixes }
```

`track`: 앞 값과 `hold + 50`ms 넘게 떨어져 새 값이 오면 `t − hold` 에 앞 자리를 하나 끼운다(가만히 있다가 움직이기 시작). 나는 `track(150, 100)`, 다른 사람은 `track(300, 200)`. `SNAP` 칸 넘게 뛰면 바로.

`pilot` 의 상태 바뀜 (설계 1·4):

| 일 | 하는 것 |
|---|---|
| `press` 로 방향·점프가 눌림, 열린 녹음 없음 | 실시간 연결이 살아 있고 진 상태가 아니면 새 번호로 열고 첫 틱을 바로 한다. `me` 와 구역이 있으면 계산도, 없으면 기록만 |
| `me.run` 이 내 번호 | `next` 까지 확인 처리. 같은 `tick` 의 내 결과와 견주어 0.001칸 넘게 다르면 그 값에서 남은 입력을 다시 걷고 `fixes++`, 보이던 자리에서 0.2초에 걸쳐 옮김(8칸 넘으면 바로) |
| 첫 확인 전 1초 안에 온 다른 `me.run` | 넘긴다 |
| `me.run` 이 다른 번호 | 짐: 녹음을 버리고, 모두 뗄 때까지 새로 열지 않는다 |
| `me.run` 이 null 인데 열려 있음, 또는 확인 못 받은 틱 40개 초과 | 녹음을 버림. 아직 누르고 있고 `me.run` 이 null 이면 다음 `tick` 에서 마지막 `me` 로 새로 연다 |
| 마지막 누른 틱 뒤의 `me.tick` 에서 몸이 멈춤(땅·속도 0), 또는 뗀 지 3초 | `end` 를 보내고 닫는다 |
| 몸이 `covers` 밖이거나 구역이 없음 | 계산만 멈추고(`view` = null) 기록은 계속 |

`view` 는 앞 틱과 지금 틱 사이를 `(now − 틱 시각) / 틱 길이` 로 잇고 고치는 중인 차이를 더한다. `yaw` 는 누른 방향, 안 누르면 null. 보이던 자리에서 따라가기로 바뀔 때도 차이를 0.2초에 걸쳐 없앤다(그리는 쪽이 한 함수로 쓰게 `view` 가 처리하지 않고 Task 8 의 `shownPos` 가 한다).

- [ ] **Step 1: 실패하는 시험** — `steer-test.mjs` 는 가짜 노트북을 둔다: 조각을 지연(편도 50 또는 150±50ms, 순서는 섞이지 않음) 뒤에 받아 `InputTape` 와 같은 규칙으로 50ms 마다 `walk.js` `step` 을 하고 0.1초마다 `me` 를 보낸다. 지형은 Task 4 의 자취 파일에 든 구역을 쓴다(인자로 받음).

```js
for (const net of [FAST, SLOW]) {
  check('누른 그 순간 첫 틱', p.view(now + 16).x > x0, true);
  for (const play of [hold, taps, releaseAgain, switchDir, jumps, stairs, wall, sneakWalk]) check(`${play.name}: 고침 0번, 멈춘 자리 같음`, [p.fixes, near(p, laptop)], [0, true]);
}
check('밀려나면 1초 안에 실제 자리', [p.fixes > 0, near(p, laptop)], [true, true]);
check('8칸 넘는 순간이동은 바로', jumpFrames, 1);
check('두 창: 나중 창만, 먼저 창은 뗄 때까지 안 엶', [a.open(), b.open(), a2.open()], [false, true, true]);
check('초당 22장이어도 고침 0번, 걸은 거리 같음', [p.fixes, dist], [0, distAt60]);
check('화면이 0.3초 멈추면 4틱만 하고 나머지는 버림, 고침 0번', [ticksAfterFreeze, p2.fixes], [4, 0]);
check('잠수가 다시 붙음: 손을 뗐으면 안 걸음, 누르고 있으면 새 번호로', [idle.open(), held.run !== oldRun], [false, true]);
check('실시간 연결이 끊긴 동안은 새로 안 엶', dead.open(), false);
check('확인 못 받은 틱 40개를 넘으면 버림', lost.open(), false);
check('조각: 확인받은 다음부터 전부, 같은 입력은 묶음', p.out(now), { run: 'w-1', from: 3, f: [[2, 100, 0, 0], [1, 0, 0, 0]], end: false });
check('가릴 때: 빈 틱 하나와 end', [last(hidden.f), hidden.end], [[1, 0, 0, 0], true]);
check('구역이 없으면 기록만', [p.open(), p.view(now)], [true, null]);
check('밀린 틱 7개면 52.5ms', ticksIn(10500), 200);
```

`follow-test.mjs`: 시계가 흔들려도 최솟값을 씀 · 10Hz 로 온 걷기를 16ms 마다 읽으면 한 걸음의 속도 차이 20% 안 · 멈췄다 움직이면 0.2초 전까지 제자리 · 8칸 넘으면 바로 · `turn(350, 10, 16)` 은 350 보다 커짐 · `gridDrift` 는 예전 `glide-test.mjs` 의 검사 그대로.

- [ ] **Step 2:** `node tools/test-server/cloud/steer-test.mjs <walk.json>` → 모듈이 없어 실패. **Step 3:** 두 모듈 구현. **Step 4:** 두 시험 → `RESULT steer n/n`, `RESULT follow n/n`.
- [ ] **Step 5: Commit** — `웹(3.7.0): 입력 녹음·맞추기·따라가기 판단`

---

### Task 8: 화면에 붙이기

**Files:**
- Modify: `web/move.js`(1-62, 100-115, 143-165, 190-223), `web/map.js`(전체 흐름·그리기), `web/session.js:30-70,191`, `web/api.js:4`
- Delete: `web/glide.js`, `tools/test-server/cloud/glide-test.mjs`
- Test: `tools/test-server/cloud/web-test.js:213-247,556-630,763-825`, `web-touch-test.js:355-372`

**Interfaces:**
- Consumes: Task 6 의 REST·SSE, Task 7.
- Produces: `move.js` `export const steer`(= `pilot(무작위 8글자)`), `export function onMotion(d)`, `export function onLive(on)`; `map.js` `export function shownPos()` → `{x, y, z}`; `api(method, path, body, opts)` — `opts.keepalive`.

정한 것:

- `mvApply` 는 합친 입력을 `steer.press(동, 남, 비트)` 로 넘긴다. 25ms 타이머가 누르는 동안과 녹음이 열린 동안만 `steer.tick` → `steer.out` → `POST move`. 그릴 때도 `tick` 을 부른다.
- 웅크리기만 켜져 있고 녹음이 닫혀 있으면 예전 `mvSend`(0.45초마다). 녹음이 닫히는 순간 켜져 있으면 바로 한 번.
- `visibilitychange`(가림)·`pagehide` → `steer.hide()` 의 조각을 `keepalive` 로. `blur` → 모두 뗌. `select()` → 앞 서버에 `hide()` 조각을 보내고 `steer.reset()`, 누르던 키는 다시 누를 때까지 무시.
- 실시간 연결: `onopen` → `onLive(true)`, `onerror` → `onLive(false)`. `motion` 은 고른 서버 것만.
- `fetchMap` 은 `{r, k, nk}`. `me.nk` 가 가진 구역과 다르면 일찍 묻는다(지금의 0.4초 제한을 같이 씀). 모르는 엔티티 번호가 `o` 에 있어도 같다. 격자 일찍 받기 규칙(`GRID_MARGIN / 2`)은 그대로.
- `shownPos`: `steer.view` → 없으면 `track(150, 100)` → 없으면 지도 답. 앞의 것에서 뒤의 것으로 바뀌는 순간의 차이는 0.2초에 걸쳐 없앤다(8칸 넘으면 바로). 거리·누른 칸·위치 줄(초당 10번까지)이 모두 이것을 쓴다.
- 그리기: 움직이는 것이 있는 동안만 `requestAnimationFrame`. 지형은 격자가 올 때 한 칸 = `k` 화소로 키운 캔버스를 만들어(`k = round(칸 크기 × 배율)`, 한 변 4,096 화소까지 — 넘으면 `k` 를 줄임) `imageSmoothingEnabled = true` 로 소수 자리에 그린다. 이름표는 글자·색·배율마다 캔버스 하나, 200개까지. 화살표는 `turn(지금, steer.view().yaw ?? me.yaw)`.
- `near` 자료는 `steer.region()` 에만 넘긴다. 어디에도 그리지 않는다.
- 문: `POST door` 에 `steer.spot()`.

- [ ] **Step 1: 시험을 새 동작으로** (`web-test.js`)

```js
check('누르면 녹음으로: 북쪽 −100, 떼면 빈 틱', tapes.some((b) => b.f.some((x) => x[2] === -100)) && lastFrame(tapes).slice(1).join() === '0,0,0');   // 한글 자판의 W 시험 자리
check('서서 웅크리기는 예전 방식으로', bodies.some((b) => b.sneak === true && !b.run) && bodies.at(-1).sneak === false);
check('지도: 걷는 동안 그림마다 이어 움직임', firstX - lastX > 15 && changed >= 20 && fastest <= 0.15);   // 지금 있는 검사 그대로
check('지도: 다른 플레이어 점이 그림마다 조금씩', otherChanged >= 20 && otherFastest <= 0.15);            // onMotion 에 10Hz 로 걷는 사람을 넣음
check('걷다가 다른 서버를 고르면 앞 서버에 end, 새 서버는 다시 누를 때까지 안 움직임', ended && quiet && moves2 > 0);
check('위치 줄은 초당 10번까지', posChanges <= 11);
```

`web-touch-test.js`: 조이스틱+점프는 `f` 의 방향·비트 1 로, 웅크리기 버튼은 예전 방식 요청으로 확인하게 바꾼다.

- [ ] **Step 2:** 시험 서버 `stay`(25570)·`walk`(25572)·`pack`(25574)과 클라우드(18787, `JAVA_OPTS=-Djamsu.devLogin=true`)를 띄우고 `web-test.js` → 새 검사가 실패하는 것을 본다.
- [ ] **Step 3:** 구현하고 `glide.js`·`glide-test.mjs` 를 지운다 (`grep -rn glide cloud/src tools/test-server` 가 비어야 함).
- [ ] **Step 4:** `web-test.js`·`web-touch-test.js` 전부 통과, "브라우저 오류 없음" 포함. `shots/22-move.png` 를 눈으로 본다.
- [ ] **Step 5: Commit** — `웹(3.7.0): 누르는 즉시 움직이는 지도, 화살표·다른 사람도 부드럽게`

---

### Task 9: 채팅 밑줄과 그림 글자

**Files:**
- Modify: `web/chat.js:240-253`, `web/style.css:198-201`, `web/glyphrules.js`, `web/glyphs.js:165-250`, `web/settings.js`(글자 크기를 바꾸는 곳)
- Test: `tools/test-server/cloud/glyphs-test.mjs`, `web-test.js:845-890,1035-1047`

**Interfaces — Produces:**

```js
// glyphrules.js
export const SHARP = 2; export const BOOST = 1.4;
export function fitRgba(rgba, w, h, tw, th)   // 면적 평균(색은 투명도를 곱해 평균) → 투명도 ×1.4(최대 255)
// glyphs.js
export function refitGlyphs()                 // 글자 크기·배율이 바뀜: 화면에 있는 그림 글자만 다시 (glyphHooks.keep 안에서)
```

정한 것:

- 밑줄: `OPEN_URL` 이면 `click link`, 나머지는 `click`. `.click { cursor: pointer; }`, `.click.link { text-decoration: underline; }`, `@media (hover: hover) { .click:hover { text-decoration: underline; } }`.
- 글자 크기(px)는 그림을 만들 때 모른다(아직 문서에 안 붙음). `fill()` 이 끝나면 감싸개를 모아 `queueMicrotask` 에서 한 번에 `getComputedStyle(감싸개).fontSize` 를 읽고 맞춘다. 붙은 뒤·그리기 전이라 깜빡이지 않는다. 그때도 안 붙었으면 다음 `requestAnimationFrame` 에 한 번 더 본다.
- `px = heightEm(g.h) × 글자 크기 × devicePixelRatio`. `px / 원본 줄 수 ≥ 2` 면 지금 그대로. 아니면 `th = max(1, round(px))`, `tw = max(1, round(px × 폭 / 줄 수))` 로 `fitRgba` 한 그림을 쓰고 `style.height = th / 배율 + 'px'`, 클래스 `fit`(`image-rendering: auto`). `made` 의 열쇠에 `tw×th` 를 더한다.
- 배율 바뀜은 `matchMedia('(resolution: …dppx)')` 의 `change` 로 (바뀔 때마다 새로 건다).

- [ ] **Step 1: 실패하는 시험**

```js
// glyphs-test.mjs — 한 줄짜리 가로획을 줄마다 하나씩 넣어 본다
for (const [h, th] of [[16, 13], [24, 13], [32, 13], [16, 20], [32, 20]])
  check(`${h}줄 → ${th}줄: 모든 획이 남음`, rows(h).every((y) => peak(fitRgba(stroke(h, y), h, h, th, th)) >= 64), true);
check('투명한 곳은 투명', peak(fitRgba(empty(16), 16, 16, 13, 13)), 0);
check('꽉 찬 흰 칸은 그대로 흰색', [...fitRgba(full(16), 16, 16, 13, 13).slice(0, 4)], [255, 255, 255, 255]);
check('투명한 검정이 색에 섞이지 않음', fitRgba(halfRed(16), 16, 16, 13, 13)[0], 255);
// web-test.js
check('밑줄은 인터넷 주소에만', deco('OPEN_URL') === 'underline' && deco('RUN_COMMAND') === 'none' && cursor('RUN_COMMAND') === 'pointer');
check('마우스를 올리면 밑줄', hoverDeco === 'underline');
check('그림 글자: 화면 화소 수에 딱 맞는 그림, 글자 크기를 바꾸면 다시', fit1.natural === fit1.css * dpr && fit2.natural !== fit1.natural && fit2.natural === fit2.css * dpr);
check('글자 크기를 바꿔도 읽던 자리 그대로', Math.abs(top2 - top1) <= 1);
```

`web-test.js` 의 예전 그림 크기 검사(859줄, `6x8,4x8,19x10`)는 원본 크기를 보던 것이라 배율에 맞춘 크기로 고친다.

- [ ] **Step 2:** 두 시험이 실패하는 것을 본다. **Step 3:** 구현. **Step 4:** `glyphs-test.mjs`·`web-test.js` 통과. 배율 100%·150% 에서 16줄·32줄 한글 줄을 찍어 눈으로 본다.
- [ ] **Step 5: Commit** — `웹(3.7.0): 밑줄은 인터넷 주소에만, 그림 글자를 화면 화소에 맞춤`

---

### Task 10: 지연을 넣고 성공 기준 1~9, 모든 시험 다시

**Files:**
- Create: `tools/test-server/cloud/delay-relay.js`, `tools/test-server/cloud/web-walk-test.js`
- Modify: `tools/corebuild/harness/src/main/kotlin/CloudNodeTest.kt` (접속용 서버를 거친 녹음 하나)

**Interfaces:**
- Consumes: `steer.fixes`·`steer.view`·`shownPos`(Task 8), 장면 `course`(Task 2)·`door`.
- Produces: `node delay-relay.js <듣는 포트> <대상 포트> <편도 ms> <흔들림 ms>` — TCP 를 양쪽으로 늦춰 넘긴다. 한 연결 안의 순서는 지킨다.

- [ ] **Step 1:** 중계를 만들고 `curl -w '%{time_total}'` 로 재서 편도 50 → 왕복 100~120ms 인지 본다.
- [ ] **Step 2: 성공 기준 시험** — 중계 둘(18801 = 50/0, 18802 = 150/50)에서 같은 것을 돈다. `truth()` = 채팅 `stat` 의 `STAT` 줄, `shown()` = `(await import('/map.js')).shownPos()`.

```js
check(`${n}: 1. 누르고 0.1초 안에 움직이기 시작`, firstMoveMs <= 100);
check(`${n}: 2. 곧게 걷는 동안 멈춘 그림·튀는 그림 없음`, stuck === 0 && fastest <= 1.5 * 4.317);   // 가속이 끝난 뒤, 그림마다의 속도(칸/초)
for (const play of ['평지', '벽', '계단', '점프', '웅크리기', '톡톡', '떼고 다시', 'A→D'])
  check(`${n}: 3. ${play}: 고침 0번, 자리 0.001칸 안`, fixes === 0 && Math.hypot(sx - tx, sy - ty, sz - tz) <= 0.001);
for (const what of ['밀려나기', '순간이동', '도중에 닫힌 문', '죽고 리스폰']) check(`${n}: 4. ${what} 뒤 1초 안에 실제 자리`, gap <= 0.001);
check(`${n}: 5. 가리면·닫으면 2초 안에 멈춤`, stillHidden && stillClosed);
check(`${n}: 6. 어느 1초에도 이동 패킷 21개까지 (${max})`, max <= 21);
check(`${n}: 7. 화살표가 0.2초 안에 누른 방향`, arrowMs <= 200);
check(`${n}: 8. 걸어가다 멈추는 즉시 F → 문이 열림`, doorOpened);
check(`${n}: 9. 두 창: 나중 창만 움직이고 먼저 창은 따라감`, laterMoves && firstFollows);
```

- [ ] **Step 3:** 실패하는 것은 원인을 찾아 해당 Task 의 코드에서 고친다 (`superpowers:systematic-debugging`). 기준 값을 느슨하게 바꾸지 않는다.
- [ ] **Step 4:** `cloudnode` 에 "접속용 서버를 거쳐도 녹음한 자리에 멈춤, motion 이 옴"을 더한다.
- [ ] **Step 5: 전부 다시** — harness `cloud.yml` 의 모든 모드 + `physics shapes walk stick knock sneak(5개 버전) sneakroof door doorvia drop demo`, `cloud`(전체 인자), `cloudnode`; node `walk steer follow glyphs author complete`; 브라우저 `web-test web-touch-test web-admin-test web-login-test web-walk-test`; 앱 두 판 컴파일. 실패 0 이어야 한다. 결과 숫자를 적어 둔다(Task 11 에서 씀).
- [ ] **Step 6: Commit** — `시험(3.7.0): 지연을 넣은 이동 시험, 접속용 서버를 거친 녹음`

---

### Task 11: 버전·문서·마지막 검토

**Files:**
- Modify: `cloud/version.properties`(3.7.0), `CLAUDE.md`(클라우드 v3 절에 3.7.0 항목 — 구조·정한 값·시험 수, 3.6.2 항목의 `glide.js` 설명을 "3.7.0 에서 바뀜"으로), `docs/CLOUD.md` 16번·`cloud/guide/README.txt`(접속용 서버도 3.7.0 으로 같이), `docs/HANDOFF.md`, 메모리 `.claude/memory/project-web-stage-plan.md`·`MEMORY.md`

- [ ] **Step 1:** 버전을 올리고 빌드 → 켜는 로그와 `GET info` 의 version 이 3.7.0.
- [ ] **Step 2:** 문서를 고친다. 사용자가 실제로 확인할 것도 적는다: 폰 데이터망에서 걷기, 실제 서버(안티치트)에서 되돌려지지 않는지, 자기 서버의 칭호 글씨.
- [ ] **Step 3:** 별도 검토자 하나에게 브랜치 전체를 맡긴다(`superpowers:requesting-code-review`, 설계·이 계획·Review Focus 를 함께). 고칠 것을 고치고 관련 시험을 다시 돌린다.
- [ ] **Step 4: Commit** — `클라우드 3.7.0: 문서·버전`
- [ ] **Step 5: 사용자에게 묻기** — main 에 합치고 푸시할지. 하게 되면 `core/` 가 바뀌었으므로 머리 커밋에 `[skip ci]` 를 붙이고 `cloud.yml` 을 손으로 돌린다(앱 빌드·릴리스 없음).
