# 웹 2단계(2) 큰 화면 3단 배치 · 새 버전 알림 (cloud 3.2.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 넓은 화면(컴퓨터·가로 태블릿)에서 서버 목록 | 채팅 | 오른쪽 칸(지도 자리·상태·[접속자][인벤토리])을 한 화면에 두고 칸 사이를 끌어 크기를 바꾼다. 서버가 업데이트되면 열려 있던 창에 "새 버전 — 새로고침" 알림을 띄운다.

**Architecture:** 웹만 바꾼다(서버 Kotlin 그대로). 지금의 패널(`#p-chat`·`#p-move`·`#p-status`·`#p-players`·`#p-inv`)을 그대로 두고 감싸는 틀을 더해, 넓은 화면은 3단, 좁은 화면(760px 이하)은 지금처럼 한 칸 + 위 탭으로 같은 DOM 을 CSS 로 배치한다. 크기 조절은 새 모듈 `layout.js`, 새 버전 알림은 새 모듈 `version.js`(이미 있는 `GET info` 를 다시 받아 비교).

**Tech Stack:** 빌드 도구 없는 ES 모듈 웹(`cloud/src/main/resources/web/`), 시험 = Playwright `web-test.js`(데스크톱 1280×800)·`web-touch-test.js`(폰·태블릿).

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — 6.6 "큰 화면 배치 = A(3단) + 칸 사이를 끌어서 크기 조절"(한도·기본값·접기·기억), 시안 `docs/superpowers/specs/2026-12-05-web-layout-a.html`(끌기 코드·값의 원본), "2단계 — 조작".

**사용자 결정 (exact quote):**
- 2026-12-05 큰 화면: (시안 A·B·C) "A인데 저거 그 사이 잡고서 크기 조절 가능하게 할 수 있어?" → (끌어 보는 시안) "음 좋다".
- 2026-12-08 순서: "조작 기능 먼저 (추천)" → 조작은 3.1.0, 3단 화면은 3.2.0.
- 2026-12-08 새 버전 알림: ("서버 버전이 바뀌면 '새 버전이 나왔습니다, 새로고침' 알림을 띄우는 기능을 3.2.0 에 같이 넣을까요?") "ㅇㅇ 그렇게해".
- 2026-12-08 컴퓨터 화면: "컴퓨터버전에서 저거 조이스틱이랑 점프버튼이랑 저런건 없어도 될것같은데? wasd로 움직일 수 있는데 굳이..?" → 3.1.0 의 키보드 방식(조이스틱·점프 숨김, 키 안내)을 3단에서도 그대로 (사용자가 본 것은 업데이트 전에 열어 둔 창이었을 가능성이 큼 — 이 계획의 새 버전 알림이 그 문제를 막는다).
- 2026-12-08 웅크리기: "웅크리기 유지 굳이 안해도 상관 없을듯" → 1.5초 풀기 그대로.

## Global Constraints

- 1단계 전역 제약 그대로: "하지 않는 것: 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 회원·노드별로 나누기, `data/` 를 암호화 없이 내보내기, 토큰·인증 코드·PKCE 값·비밀값을 로그에 찍기, 앱(`app/`)·엔진(`core/`) 동작 바꾸기."
- **서버 Kotlin 코드는 바꾸지 않는다** (`Wire.API` 1, `LINK_VERSION` 2 그대로). 정적 파일은 평평한 이름이면 그대로 서빙된다(`Http.static` — 새 `layout.js`·`version.js` 에 서버 변경 없음).
- 웹은 빌드 도구·새 라이브러리 없음. 문구는 `t(ko, en)`·`data-t="ko|en"`. 컴퓨터/터치 구분은 3.1.0 그대로 `(hover: hover) and (pointer: fine)`.
- 좁은 화면 기준은 지금 그대로 `(max-width: 760px)` — 그 이하는 지금의 한 칸 + 위 탭과 똑같이 동작해야 한다(폰 시험이 그대로 통과).
- `cloud/version.properties` = `jamsucloud.version=3.2.0`.

## Rulings (계획에서 정한 것 — 틀리면 드는 값)

- **R1 한 DOM, 두 배치**: `#session` 안을 `.sess-head`·알림 줄·`nav.tabs`(좁은 화면용) 다음에 `.sess-body` 로 감싼다: `#p-chat` | `#h-right`(막대) | `#rightcol`[`#p-move` | `#h-map`(막대) | `#right-low`[`#p-status` + `.side-box`[`nav.side-tabs` + `#p-players` + `#p-inv`]]] + `#reopen`. `.layout` 은 `#list-pane` | `#h-side`(막대) | `#session-pane`. 서버 머리 줄(이름·설정·시작/끊기)과 알림 줄은 가운데·오른쪽 칸 위에 걸쳐 그대로. 맨 위 줄은 지금 그대로(로고 · 이용권 배지 = 기한·동시 n/m · 운영 · 언어 · 계정 — 스펙 6.6 의 위쪽 줄과 같음). 좁은 화면에서는 `#rightcol`·`#right-low`·`.side-box` 를 `display: contents` 로 풀고 막대·`nav.side-tabs`·`#reopen` 을 숨겨 지금과 같은 한 칸이 된다. 틀리면: DOM 한 번 더 바꾸기.
- **R2 넓은 화면에서 보이는 칸**: 채팅·이동(지도 자리)·상태는 늘 보이고, 접속자·인벤토리는 `nav.side-tabs` 의 `[접속자 N]`(`data-side="players"`, `#side-players`)·`[인벤토리]`(`data-side="inv"`)로 하나씩(`state.sideTab`, 기본 `'players'`). 위 `nav.tabs` 는 넓은 화면에서 숨김. 그릴지 판단은 `state.tab === x` 대신 `shown(x)`(넓으면 chat·move·status = 늘, players·inv = `sideTab`; 좁으면 `state.tab`). 좁은 화면에서 접속자·인벤토리 탭을 고르면 `sideTab` 도 같이. 틀리면: 판단 함수 하나.
- **R3 크기 값 = 시안 값**: 기본 `{side: 190, right: 340, map: 330}`, 서버 목록 130~300px, 오른쪽 칸 200px ~ (`.sess-body` 너비 − 340 − 막대), 170px 미만으로 끌면 접힘(`right: 0`), 지도 칸 170px ~ (`#rightcol` 높이 − 190 − 막대). 막대 두 번 누르기 = 그 값만 기본값, `#reopen`("◀ 지도·상태") = 오른쪽 칸을 기본값으로. 브라우저마다 `localStorage['jamsu_layout']`(값이 0 이상의 유한한 숫자가 아니면 그 값만 기본값, `localStorage` 가 막혀 있어도 오류 없이 기본값). 좁은 화면에서는 인라인 크기를 모두 지우고 저장하지 않는다. 틀리면: 숫자 몇 개.
- **R4 오른쪽 칸의 상태**: 막대(체력·허기)와 그 아래 자세한 줄(주소·재접속·데이터 등)을 그대로 보이고, 높이는 `#right-low` 의 절반까지(`max-height: 50%`, 넘으면 그 칸 안에서 스크롤). 시안은 막대만 보였지만 자세한 줄을 옮길 곳이 없어서 (제가 정함). 틀리면: 줄 몇 개를 다른 칸으로.
- **R5 새 버전 알림**: 처음 켤 때 `GET info` 의 `version` 을 `state.version` 에 둔다. SSE `hello`(다시 연결될 때마다 온다)와 창이 다시 보일 때(`visibilitychange` 로 `visible`)마다 `checkVersion()` 이 `GET info` 를 다시 받아, 다르면 머리 줄 아래 `#update-bar` 를 보인다: `새 버전(v{X})이 나왔습니다. 새로고침하면 적용됩니다|A new version (v{X}) is available. Reload to apply it` + `[새로고침|Reload]`(`#btn-reload` → `location.reload()`). 같으면 숨김, 요청이 실패하면 아무것도 안 함. **저절로 새로고침하지 않는다**(쓰던 채팅·읽던 자리가 날아감). 틀리면: 없음.
- **R6 인벤토리는 바뀐 것이 있을 때만 다시 그린다**: (고른 서버·언어·접속 중인지·`inventory`·`locked`)가 지난번과 같고 칸이 비어 있지 않으면 그대로 둔다 — 넓은 화면에서는 인벤토리가 늘 보여서, 소식마다 새로 그리면 누르는 중인 버튼이 사라진다(3.1.0 검토에서 미뤄 둔 것). 긴 설명 줄은 줄바꿈(`.inv-body .lore` 에 `overflow-wrap: anywhere`). 틀리면: 비교 한 줄.
- **R7 넓은 터치 화면(가로 태블릿)도 3단**: 오른쪽 칸 위에 조이스틱·점프(터치 방식 그대로). 폰·세로 태블릿(760px 이하)은 지금처럼 한 칸. 지도 칸이 조이스틱보다 작으면 그 칸 안에서 스크롤(`#p-move` 에 `overflow-y: auto`). 틀리면: 가로 태블릿만 한 칸으로 돌리는 조건 하나.

## Review Focus

1. 창 너비가 760px 를 넘나듦(브라우저 창 줄이기·태블릿 돌리기) → 배치만 바뀌고 고른 서버·쓰던 채팅·걷던 이동이 그대로, 좁은 화면에 인라인 크기가 남지 않음 (Task 1·2 시험).
2. `localStorage` 의 엉터리 값(글자·음수·아주 큰 수) → 그 값만 기본값 또는 한도 안으로, 오류 없음 (Task 2 시험).
3. 작은 노트북 창(1024×600) → 채팅이 먼저 줄고 오른쪽 칸 200px·지도 칸 170px 아래로는 안 줄며, 가로 스크롤이 생기지 않음 (Task 2 시험).
4. 끄는 도중 놓침(`pointercancel`·`lostpointercapture`) → 끌기가 끝나고 막대 강조(`.on`)가 꺼짐 (Task 2 시험).
5. 서버가 다시 켜지는 동안 SSE 가 여러 번 다시 붙음 → 버전이 같으면 알림 없음, 바뀌면 알림 하나, `GET info` 실패는 조용히 무시 (Task 3 시험).

---

### Task 1: 3단 틀과 두 배치

**Files:**
- Modify: `cloud/src/main/resources/web/index.html` (R1 의 틀·막대 3개·`nav.side-tabs`·`#reopen`)
- Modify: `cloud/src/main/resources/web/style.css` (넓은 화면 3단, 좁은 화면 `display: contents`, 막대 모양은 시안의 `.handle` 을 테마 변수 `--divider`·`--accent` 로)
- Modify: `cloud/src/main/resources/web/session.js` (`shown`, `showTab`, 이벤트의 그리기 조건, `renderTabs` 가 `#side-players` 도)
- Modify: `cloud/src/main/resources/web/state.js` (`sideTab: 'players'`)
- Create: `cloud/src/main/resources/web/layout.js` (`isWide()`, `wireLayout(onModeChange)` — 이 Task 에서는 모드 바뀜만, 크기 조절은 Task 2)
- Modify: `cloud/src/main/resources/web/main.js` (`wireLayout(() => renderSession())`, `[data-side]` 누르기 = `showTab`)
- Test: `tools/test-server/cloud/web-test.js`, `tools/test-server/cloud/web-touch-test.js`

**Interfaces:**
- Produces: `layout.js` `export const isWide = () => !matchMedia('(max-width: 760px)').matches`, `export function wireLayout(onModeChange: () => void)` (그 미디어 조건이 바뀌면 부름). `session.js` `export function shown(name: 'chat'|'move'|'status'|'players'|'inv'): boolean`. Task 2 는 `wireLayout` 안에 크기 조절을 더한다.

- [ ] **Step 1: 실패하는 시험** — `web-test.js` (1280×800 = 넓은 화면, `stay` 장면):
  - "넓은 화면: 서버 목록·채팅·지도 자리·상태가 한 화면에" — `#list-pane`·`#p-chat`·`#p-move`·`#p-status`·`nav.side-tabs` 가 보이고 `nav.tabs` 는 안 보임.
  - "오른쪽 칸 아래 탭: 접속자 ↔ 인벤토리" — `[data-side=inv]` → `#p-inv` 보임·`#p-players` 숨음, `[data-side=players]` → 반대. `#side-players` 글자에 `접속자 `.
  - "좁은 화면(700px)은 지금처럼 한 칸 + 위 탭" — `setViewportSize(700, 800)` → `nav.tabs` 보임, `#h-right`·`nav.side-tabs` 안 보임, `[data-tab=move]` → `#p-move` 보임·`#p-chat` 숨음, `[data-tab=chat]` 로 돌아온 뒤 1280 으로 되돌리면 다시 3단이고 고른 서버 그대로(`#s-name` 같음).
  - 지금 있는 항목은 하는 일을 바꾸지 않고 누르는 곳만 바꾼다: 넓은 화면에서 `[data-tab=players|inv]` → `[data-side=…]`, `[data-tab=move|status|chat]` 누르기는 뺀다(늘 보임).
  - `web-touch-test.js`: 세 번째 기기 `devices['Galaxy Tab S4 landscape']`(1138×712, 넓은 터치) — 이동 탭을 누르는 단계는 `nav.tabs` 가 보일 때만, 그 밖의 항목(조이스틱 걷기·손을 떼면 멈춤·점프+조이스틱·웅크리기 켬/끔·문 버튼 흐림)은 그대로 + "넓은 터치 화면: 탭 없이 조이스틱이 보임".
- [ ] **Step 2: 실행해서 실패 확인** — 시험 서버·클라우드 서버를 띄우고(각 파일 머리말) `node web-test.js <ws> 25572`, `node web-touch-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R1·R2·R7. `showTab(name)`: `state.tab = name`, players·inv 면 `sideTab = name`, 위 탭·옆 탭의 `.on`, 각 패널 `hidden = !shown(p)`, 보이는 패널만 그림. 이벤트(`status`·`players`·`vitals`·`traffic`·`death`·`pos`·`inventory`)의 `state.tab === x` 를 `shown(x)` 로.
- [ ] **Step 4: 통과 확인** — 같은 두 명령 + `node complete-test.mjs`. Expected: `RESULT web N/N`, `RESULT touch N/N`(가로 태블릿 줄 포함), `RESULT complete 21/21`.
- [ ] **Step 5: 커밋** — `웹(3.2.0): 큰 화면 3단 틀 — 서버 목록 | 채팅 | 지도 자리·상태·[접속자][인벤토리], 좁은 화면은 지금처럼`

### Task 2: 칸 사이를 끌어서 크기 조절

**Files:**
- Modify: `cloud/src/main/resources/web/layout.js` (값 읽기·저장, `apply()`, 끌기, 두 번 누르기, `#reopen`, `resize`)
- Modify: `cloud/src/main/resources/web/style.css` (막대 강조 `.handle:hover`·`.handle.on`, `#reopen` 세로 글자)
- Test: `tools/test-server/cloud/web-test.js`

**Interfaces:**
- Consumes: Task 1 의 `isWide`·`wireLayout`·DOM id (`#h-side`·`#h-right`·`#h-map`·`#rightcol`·`#reopen`·`.sess-body`).
- Produces: `localStorage['jamsu_layout'] = '{"side":190,"right":340,"map":330}'` 모양(R3).

- [ ] **Step 1: 실패하는 시험** — `web-test.js`:
  - "막대를 끌어 오른쪽 칸 크기 조절, 다시 열어도 그대로" — `#h-right` 를 왼쪽으로 100px 끌기 → `#rightcol` 너비 440±2 → 새로고침 → 440±2, `localStorage.jamsu_layout` 의 `right` 440±2.
  - "두 번 누르면 원래 크기" — `#h-right` 두 번 누르기 → 340.
  - "끝까지 밀면 접히고 ◀ 로 다시 열기" — `#h-right` 를 창 오른쪽 끝으로 → `#rightcol` 숨음·`#reopen` 보임 → `#reopen` 누르기 → 340.
  - "서버 목록 130~300px" — `#h-side` 를 x=20 으로 → 130, x=700 으로 → 300, 두 번 누르기 → 190.
  - "지도 칸 170px 부터" — `#h-map` 을 `#rightcol` 위쪽 +20px 로 → `#p-move` 높이 170, 두 번 누르기 → 330.
  - "엉터리 저장 값은 기본값·한도로" — `jamsu_layout = '{"side":"x","right":-5,"map":99999}'` 넣고 새로고침 → 서버 목록 190, 오른쪽 칸 340, 지도 칸 = `#rightcol` 높이 − 200 이하, 페이지 오류 없음(`pageerror` 0).
  - "작은 노트북 창(1024×600)" — 오른쪽 칸 ≥ 200, 지도 칸 ≥ 170, 채팅 너비 > 0, `document.documentElement.scrollWidth <= innerWidth`.
  - "끌다 놓치면 끝남" — `#h-right` 에서 마우스 누른 채 `lostpointercapture` 를 보내면 `.on` 이 꺼지고, 그 뒤 마우스를 움직여도 너비가 그대로.
  - "좁은 화면에는 인라인 크기가 남지 않음" — 700px 에서 `#list-pane`·`#rightcol`·`#p-move` 의 `style.width`·`style.height` 가 빈 글자, 1280 으로 되돌리면 저장한 크기.
- [ ] **Step 2: 실행해서 실패 확인** — `node web-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R3. 끌기는 시안의 `drag()`(pointer capture, `pointermove`·`pointerup`·`pointercancel`·`lostpointercapture` 로 끝, 끄는 동안 `body` 글자 선택 막기)를 그대로 옮기고, 위치 계산의 기준은 `.layout`(서버 목록)·`.sess-body`(오른쪽 칸)·`#rightcol`(지도 칸)의 `getBoundingClientRect()`.
- [ ] **Step 4: 통과 확인** — `node web-test.js <ws> 25572`, `node web-touch-test.js <ws> 25572`. Expected: 둘 다 `N/N`.
- [ ] **Step 5: 커밋** — `웹(3.2.0): 칸 사이를 끌어서 크기 조절 — 두 번 누르면 원래대로, 오른쪽 칸 접기, 브라우저마다 기억`

### Task 3: 새 버전 알림

**Files:**
- Create: `cloud/src/main/resources/web/version.js` (`checkVersion()`)
- Modify: `cloud/src/main/resources/web/main.js` (`boot` 에서 `state.version = info.version`, `visibilitychange` → `checkVersion`)
- Modify: `cloud/src/main/resources/web/session.js` (`onHello` 끝에서 `checkVersion()`)
- Modify: `cloud/src/main/resources/web/index.html` (`.top` 바로 아래 `<div id="update-bar" class="notice update" hidden>` + `#update-text` + `#btn-reload`), `style.css`
- Test: `tools/test-server/cloud/web-test.js`

**Interfaces:**
- Produces: `version.js` `export async function checkVersion(): Promise<void>` (R5), `state.version: string|null`.

- [ ] **Step 1: 실패하는 시험** — `web-test.js`:
  - "버전이 같으면 새 버전 알림 없음" — `visibilitychange`(visible)를 보내도 `#update-bar` 숨음.
  - "서버 버전이 바뀌면 새로고침 알림" — `page.route('**/api/info')` 로 `version: '9.9.9'` → `visibilitychange` → `#update-bar` 보임, 글자에 `v9.9.9`, `#btn-reload` 누르기 → 새로 열린 화면의 바닥글 `v9.9.9`·알림 숨음.
  - "버전 확인이 실패해도 조용히" — `**/api/info` 를 500 으로 → `visibilitychange` → 알림 숨음, 알림(토스트)·`pageerror` 없음. 끝나면 라우트를 풀고 새로고침해 원래 버전으로.
- [ ] **Step 2: 실행해서 실패 확인** — `node web-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R5.
- [ ] **Step 4: 통과 확인** — `node web-test.js <ws> 25572`. Expected: `RESULT web N/N`.
- [ ] **Step 5: 커밋** — `웹(3.2.0): 서버가 업데이트되면 열려 있던 창에 '새 버전 — 새로고침' 알림`

### Task 4: 인벤토리 다시 그리기 줄이기 · 긴 설명 줄

**Files:**
- Modify: `cloud/src/main/resources/web/inventory.js` (`renderInventory` 의 같은지 확인)
- Modify: `cloud/src/main/resources/web/style.css` (`.inv-body .lore`)
- Test: `tools/test-server/cloud/web-test.js`

- [ ] **Step 1: 실패하는 시험** — `web-test.js` "인벤토리: 바뀐 것이 없으면 다시 그리지 않음" — `[data-side=inv]` → 첫 `.inv-row` 에 `dataset.mark='1'` → `[data-side=players]` → `[data-side=inv]` → 표시가 그대로. 이어서 그 줄의 [잠금] → 다시 그려짐(표시 없음)·`잠김` 보임 → [잠금 해제].
- [ ] **Step 2: 실행해서 실패 확인** — Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R6.
- [ ] **Step 4: 통과 확인** — `node web-test.js <ws> 25572`. Expected: `RESULT web N/N`.
- [ ] **Step 5: 커밋** — `웹(3.2.0): 인벤토리는 바뀐 것이 있을 때만 다시 그림, 긴 설명 줄 줄바꿈`

### Task 5: 문서 · 버전 · 전체 확인 · 릴리스

**Files:**
- Modify: `cloud/version.properties` (3.2.0)
- Modify: `CLAUDE.md` ("클라우드 v3 웹 서비스" 에 3.2.0 줄: 3단·크기 조절·새 버전 알림·인벤토리 다시 그리기, 시험 수)
- Modify: `docs/CLOUD.md` (웹 화면 설명에 3단·크기 조절, 업데이트 절에 "열려 있던 창에는 새로고침 알림")
- Modify: `docs/superpowers/specs/2026-12-05-web-version-design.md` (단계 번호를 나눈 뒤에 맞춤: 3단계 채팅 v3.3.0, 4단계 지도 v3.4.0, 5단계 칭호 v3.5.0, 6단계 설정 v3.6.0. 2단계의 `servers/{id}/sneak` 줄·"3단 틀을 이 단계에서" 줄과 6.6 끝 줄을 3.1.0/3.2.0 나눔에 맞춤, 6.6 에 새 버전 알림과 사용자 답 인용)
- Modify: `docs/superpowers/plans/2026-12-08-web-phase2-layout-decisions.md` (새로 — 대신 정한 것·미뤄 둔 것, 3.1.0 의 결정 문서와 같은 모양)

- [ ] **Step 1: 문서·버전** — 위 파일들. `cloud/guide/README.txt` 는 로그·화면 문구 인용이 바뀌지 않으면 그대로.
- [ ] **Step 2: 전체 확인** — `./gradlew -p tools/corebuild :cloud:installDist :harness:installDist`(클라우드 서버를 끄고), harness `wire chatlimit sched linkcrypto linknet nodeunit members license webapi`, `harness cloud http://127.0.0.1:18787 <stay> <dupe> <walk> <door>`, `web-test.js`, `web-touch-test.js`, `complete-test.mjs`. Expected: 모두 `N/N`, 클라우드 로그에 `v3.2.0`.
- [ ] **Step 3: 커밋 → 브랜치 전체 검토(별도 검토자) → 고칠 것 → `main` 에 푸시 → `cloud.yml` 이 `cloud-N`(3.2.0) → 사용자가 노트북에서 `sudo /opt/jamsu-cloud/bin/update.sh`.** 푸시 전에 `build.yml` 의 `paths-ignore` 밖 파일(예: `tools/test-server/*.js`)이 바뀌었는지 보고, 있으면 머리 커밋에 `[skip ci]` + `cloud.yml` 직접 실행(3.1.0 과 같이).
