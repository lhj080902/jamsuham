# 이동을 실제 게임처럼 (v2.4.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 열린 문을 지나가고(블록별 실제 충돌 상자), 맞으면 밀려나고(서버 속도 반영), 웅크릴 수 있게 한다.

**Architecture:** 충돌 자료를 "높이 하나"에서 "상자 목록"으로 바꾸고(`World`), 이동 계산을 `McConnection` 에서 떼어 서버 없이 시험할 수 있는 `Body`(위치·속도·한 틱)로 옮긴다. `McConnection` 은 패킷(속도·폭발·텔레포트 속도·웅크리기)과 틱 예약만 맡는다. 앱은 지도 탭에 버튼 하나.

**Tech Stack:** Kotlin/JVM(core, Netty), 안드로이드 UI(코드로 구성), Node(자료 생성·시험 서버), 시험은 `tools/corebuild` 하네스.

**Spec:** `docs/superpowers/specs/2026-11-29-movement-fidelity-design.md`

## Global Constraints

- 새 라이브러리 없음. `Wire`/`Wire.API`·클라우드 `Runner` 인터페이스는 건드리지 않는다 (웹·클라우드의 웅크리기는 비목표).
- 실제 게임보다 더 잘 지나가면 안 된다 (닫힌 문·벽 통과 금지 — 빠른 넉백에서도).
- 그대로 둘 것: 청크가 없는 곳은 벽, 표에 없는 상태 번호는 한 칸 블록, 0.6칸 자동 올라서기, 가만히 있을 때 1초 틱, 비계(scaffolding)는 통과.
- 물리 값(스펙 5.2): 가속 땅 0.098 / 공중 0.0196, 웅크림 ×0.3, 점프 0.42, 마찰 땅 0.546 / 공중 0.91, 수직 `(vy − 0.08) × 0.98`, 0.003 미만은 0, 축마다 ±3.9.
- 1.21.4 패킷 번호: 받기 엔티티 속도 `0x5F`, 폭발 `0x21`, 위치 `0x42` / 보내기 엔티티 동작 `0x28`, 플레이어 입력 `0x29`(shift = `0x20`, 앞으로 `0x01`, 점프 `0x10`).
- 코드 주석·UI 문구는 한국어, UI 는 `tr("한국어", "English")`. CRLF 파일(app·core 의 Kotlin, CLAUDE.md)은 줄 끝을 유지한다.
- `main` 에는 올리지 않는다 (릴리스가 나감). 작업 브랜치 `movement-fidelity`. 올리기 전에 사용자에게 묻는다.
- 시험 명령: `./gradlew -p tools/corebuild :harness:installDist -q` 뒤 `tools/corebuild/harness/build/install/harness/bin/harness <모드>`.

## Review Focus

1. **빠른 넉백으로 얇은 블록을 뚫음**: 속도 3.9 로 닫힌 문·유리판·한 칸 벽 쪽으로 밀려도 건너편으로 넘어가지 않는다 → Task 2 `physics` 의 "뚫지 않음" 3개.
2. **발밑 청크가 없을 때 온 속도**(접속 직후·월드 이동 직후): 움직이지 않고, 속도를 버리고, 청크가 온 뒤에 뒤늦게 날아가지 않는다 → Task 3 `physics` 의 "청크 없음".
3. **이상한 값**(NaN·무한대·아주 큰 속도, 넉백이 없는 폭발): 무시하거나 ±3.9 로 자르고 연결이 끊기지 않는다 → Task 2 "이상한 값", Task 3 `knock` 장면의 넉백 없는 폭발.
4. **월드에 들어가기 전·청크가 없는 서버에서 웅크리기**: 켜고 끄는 것이 서버에 그대로 전해지고, 낮은 천장 아래에서는 꺼지지 않으며 버튼이 실제 상태를 보여 준다 → Task 3 `sneak`(1.8.8 등 청크 없는 서버), Task 2 "낮은 천장".
5. **자기 칸 밖으로 나온 상자**(아래 칸에서 올라온 울타리 1.5칸, 옆 칸에서 넘어온 상자)와 **표 밖의 상태 번호** → Task 1 `shapes` 의 "울타리 위 칸", "모르는 상태".

---

### Task 1: 블록 충돌 상자

**Files:**
- Create: `tools/gen-shapes.js`, `core/src/main/resources/jamsuham/shapes-1.21.4.bin`, `tools/corebuild/harness/src/main/resources/shape-states.properties`, `tools/corebuild/harness/src/main/kotlin/MoveTests.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/world/World.kt` (충돌 부분 166~258줄), `tools/corebuild/harness/src/main/kotlin/Harness.kt` (모드 `shapes`)
- Delete: `core/src/main/resources/jamsuham/collision-1.21.4.bin`

**Interfaces — Produces:**
- `object Collision { fun boxes(state: Int): DoubleArray; val loaded: Boolean }` — 상자 하나에 6개(minX, minY, minZ, maxX, maxY, maxZ, 칸 안 좌표). 공기·통과 블록은 빈 배열, 음수(청크 없음)·표 밖 번호는 한 칸 블록.
- `World.collides(x: Double, y: Double, z: Double, height: Double = HEIGHT): Boolean`
- `World.dropDistance(x: Double, y: Double, z: Double, maxDrop: Double): Double` — 뜻은 지금과 같음(발밑 0.6×0.6 이 내려가며 처음 닿는 윗면까지, 없으면 `maxDrop`, 이미 겹쳐 있으면 0). 걸음마다 재는 대신 상자 윗면으로 바로 계산한다.
- `heightAt`·`floorTop`·`Collision.height` 는 없앤다.
- `shape-states.properties`: 시험이 쓰는 블록 상태 번호 (`이름=번호`), 생성 스크립트가 같이 쓴다.

**자료 형식** (`shapes-1.21.4.bin`, gzip, `DataOutputStream`): `int 상태 수` · `int 모양 수` · 모양마다 `byte 상자 수` + 상자마다 `byte × 6`(1/32칸 단위, 부호 있음 — 자료의 좌표는 모두 1/32 의 배수이고 −0.25 ~ 1.5) · 상태마다 `short 모양 번호`. 모양 0 은 빈 모양. 같은 모양은 하나로 합친다. 비계는 빈 모양으로 쓴다.
상자가 칸 밖으로 나오므로(아래 0.25, 위 0.5) `collides` 는 플레이어 상자보다 그만큼 넓게 칸을 훑는다.

- [ ] **Step 1: `tools/gen-shapes.js`** — `node tools/gen-shapes.js` (입력 `tools/test-server/node_modules/minecraft-data/…/pc/1.21.4/blocks.json`·`blockCollisionShapes.json`). 좌표가 1/32 의 배수가 아니거나 −0.25 ~ 1.5 를 벗어나면 오류로 멈춘다. 끝에 상태 수·모양 수·파일 크기를 찍는다. `shape-states.properties` 에는 아래 시험이 쓰는 상태를 `블록이름[속성=값,…]` 로 찾아 적는다(상태 번호 = `minStateId` + 속성을 앞에서부터 섞은 자릿수).
- [ ] **Step 2: 실패하는 시험** — `MoveTests.kt` 에 `fun shapesTest(): Boolean` (`harness shapes`, TextTests 와 같은 "n/m" 출력). 돌 바닥(윗면 y=64) 위에 블록을 놓고 `collides`/`dropDistance` 로 확인:
  - 자료: 상태 수 27866, 돌 = 한 칸 상자 하나, 공기 = 없음
  - 통과: 서 있는 표지판, 벽 표지판, 횃불, 벽 횃불 칸 한가운데에 서도 안 겹침
  - 문(아래·위 두 칸): 닫힘(facing=north) → 칸 남쪽 끝 판(z 13/16~1)만 겹침, 칸 북쪽 절반에 서면 안 겹침 / 열림 → 판이 옆(x 0~3/16)으로 가서 칸 가운데(x=.5)는 남북 어디서도 안 겹침
  - 다락문: 닫힘(half=bottom) → 높이 3/16 판 위에 설 수 있음(`dropDistance` 로 64+3/16 에 닿음) / 열림 → 가운데 안 겹침
  - 반 블록: 위에 서면 64.5 / 계단(half=bottom): 낮은 쪽은 64.5, 높은 쪽은 65.0 에 닿음
  - 울타리: 옆 칸 가운데는 안 겹침, 기둥에 붙으면 겹침, **윗칸(y=65.2)에서도 겹침**(1.5칸), 65.5 에서는 안 겹침
  - 랜턴: 칸 모서리 쪽(가운데에서 0.5 떨어짐)은 안 겹침, 가운데는 겹침 / 사다리: 벽 쪽 판만
  - 유리판(연결 없음): 가운데 기둥만 / 비계: 안 겹침
  - 모르는 상태(40000): 한 칸 블록 / 청크 없는 곳: 겹침
- [ ] **Step 3: 실패 확인** — 빌드가 `Collision.boxes` 없음으로 실패.
- [ ] **Step 4: 구현** — 스크립트 실행 → `World.kt` 의 `collides`·`dropDistance`·`Collision` 교체, 옛 자료 삭제. `grep -rn "heightAt\|Collision.height\|collision-1.21.4" --include=*.kt --include=*.kts --include=*.md .` 로 남은 곳이 없는지 본다.
- [ ] **Step 5: 통과 확인** — `harness shapes` 전부 통과. 기존 `harness world`, 시험 서버 `walk`·`stick`·`idle`(1.21.4) 가 전과 같이 통과.
- [ ] **Step 6: Commit** — `충돌: 블록마다 실제 충돌 상자 (열린 문·다락문 통과, 얇은 블록은 그 모양만큼)`

### Task 2: 속도가 있는 이동 (`Body`)

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/world/Body.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/net/McConnection.kt` (`x`·`y`·`z`·`vy`·`onGround` 필드, `tickMovement`, `moveAxis`, `WALK_SPEED`·`STEP` 상수), `MoveTests.kt`, `Harness.kt`(모드 `physics`, `stick` 의 위치 읽기를 `currentX`/`currentZ` 로)

**Interfaces — Produces:**
```kotlin
class Body(private val world: World) {
    var x: Double; var y: Double; var z: Double
    var vx: Double; var vy: Double; var vz: Double
    var onGround: Boolean      // 처음 true
    var sneaking: Boolean      // 실제 상태. 키 1.5, 가속 ×0.3, 모서리에서 안 떨어짐
    val height: Double         // 1.8 / 1.5
    val active: Boolean        // 빠른 틱이 더 필요함: 공중이거나 속도가 남음
    fun tick(ax: Double, az: Double, jump: Boolean)   // ax·az = 가려는 방향(동·남), 0·0 이면 입력 없음
    fun knock(vx: Double, vy: Double, vz: Double)     // 속도를 바꿈. 숫자가 아니면 전체 무시, 축마다 ±3.9
    fun push(vx: Double, vy: Double, vz: Double)      // 속도에 더함 (같은 검사)
    fun stop()                                         // 속도 0
    fun canStand(): Boolean                            // 지금 자리에 1.8칸이 들어가는지
}
```
`McConnection` 은 `private val body = Body(world)` 를 두고 `x`·`y`·`z`·`vy`·`onGround` 를 그쪽으로 넘긴다(다른 코드는 이름 그대로 씀).

**한 틱의 순서** (`Body.tick`):
1. 틱을 시작할 때의 `onGround` 를 기억해 가속과 마찰에 쓴다 (점프하는 틱은 땅 값 — 실제 게임과 같음).
2. 입력이 있으면 방향을 길이 1 로 맞춰 가속을 더한다.
3. 점프 → `vy = 0.42`.
4. 수평: x 먼저, 그다음 z. **0.25칸 이하로 나눠** 옮긴다(빠른 속도로 얇은 판을 건너뛰지 않게). 나눈 걸음마다 지금 방식 그대로: 안 겹치면 옮기고, 겹치는데 땅에 있고 0.6 위가 비었으면 올라서고, 아니면 그 축을 멈추고 속도를 0 으로. 웅크리는 중 + 땅 + `vy ≤ 0` 이면 옮길 자리의 발밑 0.6 안에 바닥이 없을 때도 막힌 것으로 본다.
5. 수직: 지금 로직 그대로. 다만 오를 때 0.5칸 이하로 나눠 천장을 건너뛰지 않게 한다.
6. 마찰 → 0.003 미만은 0. 공허 아래(`world.minY − 64`)로는 더 안 내려감(지금과 같음).

- [ ] **Step 1: 실패하는 시험** — `fun physicsTest(): Boolean` (`harness physics`). 평평한 돌 바닥(윗면 64)에서 `Body` 만으로:
  - 걷기: 첫 틱 0.098, 40틱 뒤 틱당 0.2158 ± 0.001, 대각선도 같은 빠르기
  - 멈춤: 입력을 떼면 8틱 안에 속도 0, 미끄러진 거리 0.2 ~ 0.3, `active == false`
  - 접속 걸음: 북 7틱 → 남 7틱 → 떼기 = 1칸 넘게 갔다가 처음 자리에서 0.3 안
  - 점프: 가장 높은 곳 1.2 ~ 1.3, 다시 64.0 에 정확히 서고 `onGround`
  - 올라서기: 반 블록은 점프 없이 +0.5, 한 칸 블록은 막힘(속도 0), 계단 두 단(낮은 쪽부터)은 걸어서 +1.0
  - 문: 닫힌 문 앞에서 멈춤(판 앞 0.3 ~ 0.6) / 열린 문은 가운데로 걸어 지나감(양옆은 돌)
  - 넉백: `knock(0.4, 0.3608, 0.0)` → +x 로 1.5 ~ 2.5, 40틱 안에 64.0 에 서서 멈춤 / `push` 는 있던 속도에 더함
  - **뚫지 않음**: `knock(3.9, 0, 0)` 으로 2칸 앞의 닫힌 문 판·유리판·한 칸 벽을 못 넘음 / `knock(0, 3.9, 0)` 으로 머리 위 2칸의 천장을 못 넘음
  - **이상한 값**: `knock(NaN, 0, 0)`·무한대 → 안 움직임 / `knock(100, 0, 0)` → 첫 틱 이동 ≤ 3.9
  - 웅크리기: 틱당 0.0648 ± 0.001 / 한 칸 높이 끝에서 멈춤(가운데가 끝 + 0.3 을 안 넘고 y 그대로) / 반 블록 높이(0.5)는 내려감 / 웅크리지 않으면 떨어짐
  - **낮은 천장**(1.5칸 틈): 웅크리면 들어가고 그 안에서 `canStand() == false`, 서서는 못 들어감
- [ ] **Step 2: 실패 확인** — `Body` 없음으로 빌드 실패.
- [ ] **Step 3: `Body.kt` 구현**, `McConnection.tickMovement` 가 방향·점프만 넘기고 `body.tick` 을 부르게 한다. 물리를 돌리는 조건은 `(입력 || 점프 || body.active) && Collision.loaded && 발밑 청크 있음`, 조건이 안 되면 `body.stop()`. 안 쓰게 된 `moveAxis`·`WALK_SPEED`·`STEP` 을 지운다.
- [ ] **Step 4: 통과 확인** — `harness physics`·`shapes` 전부. 시험 서버(1.21.4)로 `walk`·`stick`·`idle`·`miny`. `stick` 은 멈춘 뒤 기다리는 시간을 300ms → 600ms 로(미끄러지는 시간).
- [ ] **Step 5: Commit** — `이동: 수평 속도·마찰을 실제 게임 값으로 (넉백 준비), 계산을 Body 로 분리`

### Task 3: 넉백·웅크리기 패킷

**Files:**
- Modify: `McConnection.kt`(패킷 처리·`teleport`·`RESPAWN`·`SET_HEALTH`·`PlayIn`/`PlayOut` 상수), `core/src/main/kotlin/kr/jamsuham/core/AfkSession.kt`, `tools/test-server/server.js`(장면 `knock`, `sneak`), `Harness.kt`(모드 `knock`, `sneak`), `MoveTests.kt`

**Interfaces — Produces:**
- `McConnection.sneakWanted: Boolean` (`@Volatile`, 아무 스레드나. 바뀌면 틱을 깨움) — 틱이 실제 상태에 맞춘다: 켜기는 항상, 끄기는 `canStand()` 일 때만(걸을 수 없는 상태면 그냥 끔), 못 끄면 `sneakWanted` 를 다시 true 로.
- `AfkSession.setSneak(on: Boolean)`, `AfkSession.sneaking: Boolean` (연결이 없으면 false)
- 상수 `PlayIn.SET_ENTITY_MOTION = 0x5F`, `PlayIn.EXPLODE = 0x21`, `PlayOut.PLAYER_COMMAND = 0x28`, `PlayOut.PLAYER_INPUT = 0x29`

**동작:**
- `0x5F`: `varint 엔티티`, `short × 3`(1/8000). `selfEntityId` 일 때만 `body.knock` → `wakeTicks()`.
- `0x21`: `double × 3`(위치), `boolean` + `double × 3`(넉백, 없을 수 있음). 있으면 `body.push`. 뒤쪽(파티클·소리)은 읽지 않는다.
- `teleport`: 버리던 24바이트를 속도로 읽고 플래그 `0x20`/`0x40`/`0x80`(상대)면 더하고 아니면 바꾼다 (`vy = 0.0` 줄을 대신함).
- 웅크리기가 바뀔 때 보냄: `0x29` = `(shift 0x20) | (걷는 중 0x01) | (점프 0x10)`, `0x28` = `selfEntityId`, `0`(시작)/`1`(끝), `0`.
- 죽으면(`SET_HEALTH` 체력 ≤ 0) `sneakWanted = false`. `RESPAWN` 은 속도만 0.
- 패킷을 읽다 난 오류는 그 패킷만 버린다(연결 유지).

**시험 서버 장면**
- `knock`(1.21.4, 평평한 땅): 2초 남의 엔티티 속도 → `KNOCK other` / 3.5초 내 엔티티 `(3200, 2886, 0)` → `KNOCK self` / 6.5초 넉백 없는 폭발 → `KNOCK empty` / 8초 넉백 `(0, 0.3, 0.5)` 폭발 → `KNOCK boom` / 11초 원래 자리로 텔레포트 + 속도 `(0.4, 0, 0)` → `KNOCK tp`. 신호는 채팅으로.
- `sneak`(모든 버전): `READY` 를 보낸 뒤, 웅크림을 받으면 `SNEAK on`/`SNEAK off` 를 채팅으로 돌려준다. 프로토콜 771(1.21.6) 이상은 `player_input` 의 shift, 그 아래는 `entity_action` 0/1.

- [ ] **Step 1: 실패하는 시험** — `harness knock <포트>`: other 뒤 0.8초 = 안 움직임(0.01 안) / self 뒤 2초 = +x 1.5 ~ 2.5, y 64.0 / empty 뒤 1초 = 안 움직임·접속 유지 / boom 뒤 2초 = +z 1.5 ~ 3.0 / tp 뒤 1.5초 = x 가 텔레포트 자리 + 0.7 ~ 1.1.
  `harness sneak <포트>`: `setSneak(true)` → 5초 안에 `SNEAK on`, `sneaking == true` / `setSneak(false)` → `SNEAK off`, `sneaking == false`.
  `physics` 에 **청크 없음** 추가: 청크가 없는 자리의 `Body` 에 `knock` → `McConnection` 과 같은 조건(`stop()`)을 거치면 청크를 넣은 뒤 틱에도 안 움직임.
- [ ] **Step 2: 실패 확인** — `knock` 은 "안 움직임"으로, `sneak` 은 빌드(`setSneak` 없음)로 실패.
- [ ] **Step 3: 구현.**
- [ ] **Step 4: 통과 확인** — `knock`(1.21.4), `sneak` 을 1.8.8·1.12.2·1.21.4·1.21.8·26.1 에서, `harness demo`(12) 그대로.
- [ ] **Step 5: Commit** — `넉백(엔티티 속도·폭발·텔레포트 속도)과 웅크리기`

### Task 4: 앱 — 웅크리기 버튼

**Files:**
- Modify: `app/src/main/kotlin/kr/jamsuham/app/SessionHub.kt`(`setSneak`, `sneaking`), `app/src/main/kotlin/kr/jamsuham/app/MapPanel.kt`, `tools/screenshots/smoke.sh`

**Interfaces — Consumes:** `AfkSession.setSneak(on)`, `AfkSession.sneaking`. **Produces:** `SessionHub.setSneak(serverId: String, on: Boolean)`, `SessionHub.sneaking(serverId: String): Boolean`.

- 점프 버튼(88dp, 크기 그대로) 바로 아래에 글자 버튼(높이 40dp, 위 여백 8dp → 합쳐서 조이스틱 150dp 안). 꺼짐 = `tr("웅크리기", "Sneak")` 보통 모양, 켜짐 = `tr("웅크리는 중", "Sneaking")` 강조 모양(`ui.style(b, "primary")`).
- 누르면 `SessionHub.setSneak(serverId, !on)` 뒤 바로 모양을 바꾸고, 지도가 좌표 글씨를 고칠 때마다 `SessionHub.sneaking(serverId)` 로 다시 맞춘다(죽음·재접속·낮은 천장으로 달라진 상태).
- `stopMoving()` 은 웅크리기를 건드리지 않는다(다른 탭으로 가도 유지).
- 조이스틱 아래 안내 글에 한 문장: 웅크리기를 켜면 천천히 걷고 모서리에서 떨어지지 않는다.

- [ ] **Step 1: 실패하는 확인** — `smoke.sh` 4번(지도 탭) 뒤에: `tap "Sneak"` → `tap "Sneaking"` → `absent "Sneaking"`. (에뮬레이터에서만 돈다 — Task 5 에서 실행)
- [ ] **Step 2: 구현.**
- [ ] **Step 3: 컴파일 확인** — `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github -q` 와 `-Pflavor=play`, 출력 없음.
- [ ] **Step 4: Commit** — `지도 탭에 웅크리기 버튼`

### Task 5: 전체 확인 · 문서 · 버전

**Files:** `gradle.properties`(`jamsuham.version=2.4.0`), `CLAUDE.md`(core 설명·시험 모드·다음 할 일), `docs/HANDOFF.md`(버전이 적힌 곳), 메모리(`.claude/memory/`)

- [ ] **Step 1: PC 시험 전부** — 서버 없이: `shapes`·`physics`·`demo`·`world`·`blockmatch`·`lockkey`·`pingpong`·`wire`·`chatlimit`·`sched`·`nodeunit`. 시험 서버: `walk`·`stick`·`idle`·`miny`·`drop`(1.8.8·1.12.2·1.21.4)·`knock`·`sneak`(5개 버전)·`showcase`.
- [ ] **Step 2: 클라우드** — `:cloud:installDist` 뒤 `harness cloud … <walk포트>`(38) 와 `node tools/test-server/cloud/web-test.js … <walk포트>`(23). 이동 항목이 가속 때문에 어긋나면 시험의 기다리는 시간만 맞춘다(동작은 그대로).
- [ ] **Step 3: 에뮬레이터** — 브랜치를 올리고 `gh workflow run smoke.yml --ref movement-fidelity` → 판정 통과, `smoke-shots` 의 지도 탭 그림에서 버튼 자리(점프 아래, 안 겹침)를 눈으로 확인.
- [ ] **Step 4: 문서·버전·메모리, Commit.**
- [ ] **Step 5: 사용자에게** — 한 일·확인한 것·확인 못 한 것(실제 서버·실제 폰), `main` 에 올려 릴리스할지 묻는다.
