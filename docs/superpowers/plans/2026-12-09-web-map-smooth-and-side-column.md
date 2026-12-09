# 웹 3.6.2 — 지도 부드럽게 · 4칸 화면 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 걸을 때 지도가 툭툭 끊기지 않게 이어 그리고, 넓은 창(1200px 이상)에서는 접속자·인벤토리를 채팅과 지도·상태 사이의 따로 된 칸으로 보여 준다.

**Architecture:**
- 지도: 이어 그리기 판단을 순수 모듈 `web/glide.js` 로 뺀다. `map.js` 는 위치 소식 때 목표를 넣고, 소식 사이에는 `requestAnimationFrame` 으로 그림만 다시 그린다.
- 4칸: `layout.js` 가 화면 너비에 따라 `.side-box` 를 상태 아래(지금) 또는 채팅과 오른쪽 칸 사이로 옮기고, 새 막대 `#h-mid` 로 그 칸 너비를 바꾼다.
- 서버는 그대로 둔다.

**Tech Stack:** 빌드 도구 없는 ES 모듈(웹), node(순수 시험), Playwright(`web-test.js`), 자바 클라우드 서버(시험용으로만 띄움).

**Spec:** `docs/superpowers/specs/2026-12-09-web-map-smooth-and-side-column-design.md`

## Global Constraints

- **바꾸는 범위**:
  - 웹만 바꾼다(`cloud/src/main/resources/web/`). Kotlin·`Wire.API` 1·`LinkCrypto.LINK_VERSION` 3·`CloudEntry` 는 그대로.
  - 좁은 화면(760px 이하)과 761~1199px(3단)은 지금과 같게 동작한다.
- **글**: 주석·UI 문구는 한국어. 화면 글은 `data-t="한국어|English"` 또는 `t('한국어', 'English')`.
- **값**:
  - 이어 그리기 0.3초(`GLIDE_MS = 300`), 바로 옮김 16칸(`SNAP = 16`), 지형 여유 10칸(`GRID_MARGIN = 10`).
  - 일찍 받기: 격자 가운데에서 5칸 초과, 0.4초에 한 번까지, `m.busy`·`m.failed` 이면 안 함.
  - 4칸 경계 `(min-width: 1200px)`. 새 칸 기본 260·최소 200·접힘 170.
  - `jamsu_layout.mid`(0 = 접음). ◀ 단추 자리 32px(26 + 여백 6).
- **빌드**: 웹 파일은 jar 안에서 읽으므로 고친 뒤 `./gradlew -p tools/corebuild :cloud:installDist` 를 해야 한다. **클라우드 서버가 켜져 있는 동안 installDist 하지 않는다.**
- **릴리스**: `cloud/version.properties` 3.6.2 → main 푸시 → `cloud.yml` 이 `cloud-7` 을 만든다(`--latest=false`).
  - 바뀌는 경로가 `cloud/**`·`docs/**`·`tools/test-server/cloud/**`·`*.md` 뿐이라 `build.yml`(앱)은 돌지 않는다. 그래서 `[skip ci]` 를 붙이지 않는다.

## Review Focus

1. **바로 옮김의 연결**: 순간이동·월드 바뀜에서 바로 옮기고 일찍 받기를 하는지. 판단은 `glide-test.mjs` 가 보지만 `map.js` 의 연결은 시험이 없다.
2. **서버를 바꾼 사이에 남은 그림 주기**: 서버를 바꾸는 순간 기다리던 그림 주기가 옛 서버의 격자를 새 위치에 그리면 안 된다 → `draw()` 는 `m.sid !== state.selected` 이면 그리지 않는다.
3. **지도가 안 보일 때 그림 주기 멈춤**: 오른쪽 칸을 접었거나(캔버스 크기 0) 탭이 뒤로 갔을 때다. 지도 요청이 멈추는 것은 기존 시험 "오른쪽 칸을 접으면 지도 요청이 멈춤"이 본다.
4. **1200px 경계를 넘나드는 창**: 막대를 끄는 중이거나 칸을 접어 둔 채 넘나들 때다. 3단에서 상자가 숨은 채 남으면 안 된다 → Task 3 의 1100↔1280 시험.
5. **아주 큰 지도**: 칸 2px 에 큰 캔버스면 반경이 162 에 걸린다. 일찍 받기는 격자 가운데와의 거리로 보므로 되풀이 요청이 없어야 한다.

---

### Task 1: 이어 그리기 판단 `web/glide.js`

**Files:**
- Create: `cloud/src/main/resources/web/glide.js`
- Test: `tools/test-server/cloud/glide-test.mjs` (마지막 줄 `RESULT glide n/n`, 실패면 종료 코드 1 — `complete-test.mjs` 와 같은 모양)

**Interfaces:**
- Produces:
  - `GLIDE_MS = 300`, `SNAP = 16`, `GRID_MARGIN = 10`.
  - `glider(ms = GLIDE_MS) → { to(p, now), at(now) → {x,y,z,world}|null, busy(now) → boolean, clear() }`. `p` 는 `{x,y,z,world}`.
  - `gridDrift(p, g) → number`. `g` 는 `{x0, z0, size, world}`. 값은 가로·세로 중 큰 쪽이고, 월드가 둘 다 있고 다르면 `Infinity`.

- [ ] **Step 1: 시험 쓰기.** 이어 그리기(같은 g = glider()):
  - `at(0)` 은 목표가 없으면 null. `to({x:0,…},0)` 뒤 `at(0)` = 그 위치, `busy(0)` false.
  - `to({x:1,…},1000)`:
    - `at(1000).x` 0, `at(1150).x` 0.5, `at(1300).x` 1.
    - `busy(1299)` true, `busy(1300)` false.
  - 도중에 새 위치: 다시 0 → 1 로 이어 그리는 중 1150 에 `to({x:3})`.
    - `at(1150).x` 는 넣기 바로 전과 같다(0.5).
    - `at(1300).x` = 0.5 + 2.5×0.5 = 1.75, `at(1450).x` 3.
  - 같은 위치를 또 넣어도 다시 시작하지 않는다: 다 따라간 뒤 같은 값 → `busy` false.
  - 바로 옮김:
    - 17칸 떨어진 목표 → `at(now)` = 목표, `busy` false.
    - 월드가 바뀜 → 바로.
  - y 도 이어 그린다. `clear()` 뒤 `at` null.
  - `gridDrift`:
    - 격자 `{x0:-20,z0:-30,size:41}` 의 가운데 (0.5, -9.5) 에서 0.
    - (7.5, -9.5) 에서 7, (0.5, -16.5) 에서 7.
    - 월드 다름 → `Infinity`, 한쪽 월드가 빈 글자 → 숫자.
- [ ] **Step 2: 실패 확인.** `node tools/test-server/cloud/glide-test.mjs` → `glide.js` 가 없어서 import 오류.
- [ ] **Step 3: 구현.**
  - `to` 는 같은 x·y·z·world 면 아무것도 안 한다.
  - 아니면 지금 보이는 자리(`at(now)`)에서 시작한다. 없거나, 월드가 다르거나, x·z 거리(`Math.hypot`)가 `SNAP` 넘으면 시작점 없이 바로 옮긴다.
- [ ] **Step 4: 통과 확인.** 같은 명령 → `RESULT glide n/n`.
- [ ] **Step 5: 커밋** `웹(3.6.2): 지도 이어 그리기 판단 glide.js + 시험`.

### Task 2: 지도를 이어 그리기 (`map.js`)

**Files:**
- Modify: `cloud/src/main/resources/web/map.js` (`m`·`reset`·`radiusFor`·`mapPointOf`·`mapCellAt`·`renderMap` → `renderMap` + `draw`)
- Test: `tools/test-server/cloud/web-test.js` (지도 구간)

**Interfaces:**
- Consumes: Task 1 의 `glider`, `gridDrift`, `GRID_MARGIN`.
- Produces: 내보내는 이름은 그대로(`renderMap`·`mapPointOf`·`mapCellAt`·`currentWorld`·`wpVisible`·`nearbyCount`·`wireMap`).

- [ ] **Step 1: 시험 쓰기** (`web-test.js`):
  - (a) 반경: `rBefore` 를 잰 뒤, 같은 칸 크기에서 `vis = ceil(max(캔버스 w,h)/2/cell)` 를 구한다. `check('지도: 화면 밖으로 10칸 더 받음 …', rBefore === min(160, max(4, vis)) + 10)`.
  - (b) 이어 그리기: 기존 D 걷기 바로 전에 준비한다.
    - REST 로 웨이포인트를 만든다: 색 `0xFF00FF`, 지금 x + 12, 지금 z, 지금 월드(`currentWorld()`).
    - 페이지 안 rAF 기록기가 그림마다 `[시각, 지도 가운데 줄 ±4px 의 0xFF00FF 화소 평균 x]` 를 모은다.
    - D 를 1.3초 누르는 동안과 뗀 뒤 0.9초를 기록한다.
    - 움직인 구간에서 판정: 옮겨 간 거리 > 20px, 값이 바뀐 그림 ≥ 20, 이웃한 두 그림 사이 `|Δx|/Δt` ≤ 0.15px/ms.
- [ ] **Step 2: 실패 확인.** installDist → 시험 MC 서버(25570 stay·25572 walk) → `WS=… webrun.sh red2 web`.
  - 기대: 두 새 항목만 실패한다. 반경은 +2 이고, 이어 그리기는 바뀐 그림이 약 5개·약 0.5px/ms.
- [ ] **Step 3: 구현.**
  - `radiusFor` 의 `+ 2` → `+ GRID_MARGIN`.
  - `m` 에 `glide`, `frame`, `early`, `look` 을 더한다. `reset` 이 `glide.clear()`.
  - `shownPos(s)` = (`m.sid === state.selected` 이면 `m.glide.at(now)`) 아니면 `me(s)`. `mapPointOf`·`mapCellAt`·그리기가 이것을 쓴다.
  - `renderMap()`:
    - 지금의 서버 바꿈·끊김·안내·반경 확인을 한다.
    - 접속 중이면 `m.glide.to(me(s), now)` 를 넣는다.
    - 일찍 받기: `m.grid && !m.busy && !m.failed && now - m.early >= 400 && gridDrift(me(s), m.grid) > GRID_MARGIN / 2` → `m.early = now; fetchMap()`.
    - 화면 색을 `m.look` 에 읽어 두고 `draw()` 를 부른다.
  - `draw()`:
    - `m.sid !== state.selected` 이거나 캔버스 크기가 0 이면 그리지 않는다.
    - 지금의 그림 코드를 `shownPos` 기준으로 그린다.
    - 끝에서 `m.glide.busy(now)` 이고 기다리는 그림이 없으면 `requestAnimationFrame(() => { m.frame = 0; draw(); })`.
- [ ] **Step 4: 통과 확인.** installDist → `webrun.sh green2 web` → 모든 항목 통과(기존 지도·웨이포인트 항목 포함).
- [ ] **Step 5: 커밋** `웹(3.6.2): 지도를 위치 소식 사이에 이어 그림, 지형 여유 10칸, 멀리 가면 바로 받기`.

### Task 3: 4칸 화면 (`layout.js`·`index.html`·`style.css`)

**Files:**
- Modify:
  - `cloud/src/main/resources/web/index.html`: `.sess-body` 안 `#p-chat` 뒤에 `<div id="h-mid" class="handle v" hidden>` 와 `<button id="reopen-mid" class="reopen" type="button" hidden data-t="◀ 접속자·인벤토리|◀ Players · Inventory">` 를 넣고 머리말 주석을 고친다.
  - `cloud/src/main/resources/web/style.css`:
    - `.sess-body > .side-box { width: var(--mid, 260px); flex: none; min-width: 0; }`
    - `#right-low > #p-status:only-child { flex: 1; max-height: none; }`
    - `#reopen-mid { margin-left: 0; }`
  - `cloud/src/main/resources/web/layout.js`
- Test: `tools/test-server/cloud/web-test.js` (화면 틀 구간)

**Interfaces:**
- Produces: `isFour()`(넓은 화면이고 1200px 이상). `apply()` 가 상자 자리·`#h-mid`·`#reopen-mid`·`--mid` 를 맞춘다.

- [ ] **Step 1: 시험 쓰기** (1280×800, 기존 "좁은 화면 → 넓히면" 항목 바로 뒤):
  - 4칸 배치:
    - `.side-box` 의 부모가 `.sess-body`. 채팅 오른쪽 끝 ≤ 상자 왼쪽, 상자 오른쪽 끝 ≤ 오른쪽 칸.
    - `#h-mid` 보임, 상자 260px, 상태 아래 끝 = 오른쪽 칸 아래 끝.
    - [인벤토리] 탭이 그 상자 안에서 열림.
  - 막대: `#h-mid` 를 100px 왼쪽으로 → 360, 새로고침해도 360, `saved.mid` 360, 두 번 누르면 260.
  - 채팅 지키기: `#h-mid` 를 x 200 까지 → 채팅 340·오른쪽 칸 340. 두 번 누르고 `#h-right` 를 x 200 까지 → 채팅 340·상자 260.
  - 접기:
    - `#h-mid` 를 오른쪽 칸 왼쪽 끝까지 → 상자 숨김 + `#reopen-mid`.
    - 1100px 로 줄이면 상자가 `#right-low` 에서 보이고 `#h-mid` 숨김.
    - 1280 으로 넓히면 다시 접힌 채이고, ◀ 를 누르면 260.
  - 기존 3단 막대 시험(오른쪽 칸 440·두 번·접기·서버 목록·지도 칸·놓치기·엉터리 값)은 그 앞에서 `setViewportSize(1100×800)` 으로 돌리고, 접기 끌기 목표는 `1279` → `1099`.
  - 그 뒤의 1024×600·700→1280 항목은 그대로 둔다.
- [ ] **Step 2: 실패 확인.** installDist → `webrun.sh red3 web` → 새 4칸 항목들 실패(상자가 `#right-low` 에 있음, `#h-mid` 없음).
- [ ] **Step 3: 구현** (`layout.js`):
  - 값: `FOUR`, `DEF.mid = 260`, `MID_MIN = 200`, `MID_FOLD = 170`, `REOPEN = 32`. `load()`·`eff` 에 `mid`.
  - 너비 계산:
    - `room()` = `.layout` 너비 − 서버 목록 − 여백 − `CHAT_MIN` − 막대 수(4칸 3, 아니면 2)×10.
    - `rightMax()` = `room()` − (4칸이면 `eff.mid || REOPEN`).
    - `midMax()` = `room()` − (`eff.right || REOPEN`).
  - `apply()`:
    - 상자를 4칸이면 `#reopen-mid` 앞에, 아니면 `#right-low` 끝에 둔다(부모가 다를 때만 옮김).
    - 좁은 화면은 `--mid` 도 지우고 상자·`#h-mid`·`#reopen-mid` 를 정리한다.
    - 4칸이면 `eff.right = st.right===0 ? 0 : clamp(st.right, RIGHT_MIN, room − (st.mid===0 ? REOPEN : MID_MIN))`, `eff.mid = st.mid===0 ? 0 : clamp(st.mid, MID_MIN, room − (eff.right || REOPEN))`.
    - `--mid` 를 정하고, `#h-mid` = 4칸일 때만, 상자 숨김·`#reopen-mid` = 4칸이고 접었을 때.
  - 막대·단추:
    - `#h-mid` 끌기 = 그 칸 너비(왼쪽으로 끌수록 넓음, `MID_FOLD` 밑이면 0, 최대 `midMax()`). 두 번 누르면 260.
    - `#reopen-mid` 누르면 260.
    - `matchMedia(FOUR)` 가 바뀌면 `apply()`.
- [ ] **Step 4: 통과 확인.** installDist → `webrun.sh green3 both` → web·touch 모두 통과.
- [ ] **Step 5: 커밋** `웹(3.6.2): 창이 1200px 이상이면 접속자·인벤토리를 채팅과 지도·상태 사이의 칸으로 (막대로 크기·접기)`.

### Task 4: 버전·문서, 전체 시험, 검토, 릴리스

**Files:**
- Modify: `cloud/version.properties`(3.6.2), `docs/CLOUD.md`(174번 줄의 화면 설명), `CLAUDE.md`(3.6.2 항목·`cloud-7`)

- [ ] **Step 1: 버전·문서를 고치고 커밋한다** `클라우드 3.6.2: 문서·버전`.
- [ ] **Step 2: 전체 시험.**
  - `webrun.sh final all`: web·touch·admin·login.
  - `node` 순수 시험 넷: `glide`·`complete`·`glyphs`·`author`.
  - 서버 없는 하네스 12개(`gates.sh`): 서버는 안 바꿨지만 `cloud.yml` 이 릴리스 전에 돌리므로 확인한다.
  - 기대: 모두 n/n.
- [ ] **Step 3: 브랜치 전체 검토** (별도 검토자, 가장 좋은 모델). 중요한 것만 한 번에 고치고(실패 시험 먼저), 작은 것은 결정 기록에 남긴다.
- [ ] **Step 4: 릴리스.**
  - main 에 빨리 감기 푸시 → `cloud.yml` 실행 → `cloud-7`.
  - 확인할 것: v3.6.2, `--latest=false`, `.sha256`, `build.yml` 은 안 돎.
  - 릴리스 글에 이번 바뀐 점과 노트북 업데이트(`sudo /opt/jamsu-cloud/bin/update.sh`)를 적는다. 메모리를 고친다.

### Task 5: 폰·태블릿 화면 (구현 도중 사용자 추가 요청 — 설계 문서 "추가: 폰·태블릿 화면")

Task 4 의 버전·문서 단계 뒤, 전체 시험·검토·릴리스 단계 앞에 한다 (3.6.2 에 같이 나감).

**Files:**
- Modify: `cloud/src/main/resources/web/index.html` (제목을 "잠수크래프트" + " 클라우드" 두 조각, 760 주석), `style.css` (위 줄 한 줄·560px 폰·900px 경계·한 칸에서 서버를 볼 때 바닥글), `layout.js` (`NARROW` 900), `license.js` (짧은 이용권 글 `.lic-short`)
- Test: `tools/test-server/cloud/web-touch-test.js`

- [ ] **Step 1: 시험** (채팅 보내기 뒤): `위 줄: 제목 한 줄, 낮게, 버튼이 화면 안`(제목 줄 수 1 · `.top` ≤ 56px · 단추가 화면 안 · 옆 넘침 없음), `위 줄: 이용권 표시가 있어도 …`(`state.license` 를 유료로 바꿔 `renderLicenseBadge()` — 560px 이하는 보이는 글이 `/^~\d{2}\.\d{2}$/`), `한 칸 화면: 서버를 보는 동안 바닥글 숨김`, `서버 목록 화면에는 바닥글`, (세로 태블릿 기기) `세로로 든 큰 태블릿(834px)도 한 칸, 이동 버튼 글자가 안 잘림`.
- [ ] **Step 2: 실행** → 폰의 위 줄 두 항목·바닥글, 태블릿의 바닥글·834px 이 실패.
- [ ] **Step 3: 구현** (설계 문서 "정한 것" 1~4).
- [ ] **Step 4: installDist → `webrun.sh … both`** → touch 전부 통과, web 134 그대로.
- [ ] **Step 5: 커밋** "웹(3.6.2): 폰·세로 태블릿 — 위 줄 한 줄, 서버를 보는 동안 바닥글 숨김, 900px 까지 한 칸"
