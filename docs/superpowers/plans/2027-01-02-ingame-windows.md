# 서버 창을 게임처럼 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹과 앱에서 서버 창(다이얼로그)이 게임과 같은 그림으로 보이고, 그 그림을 바로 누르면 된다.

**Architecture:** 엔진이 ViaBackwards 의 `Dialog` 에서 글·모양·누르는 번호만 뽑아 `ServerWindow` 로 내보내고(누르는 값은 안 내보냄), 화면이 바닐라의 글자 놓는 규칙대로 놓고 그린다. 규칙은 `WindowLayout`(Kotlin, 앱) 과 `windowrules.js`(웹) 두 벌 — 하네스가 만든 같은 입력·답으로 맞춘다. 버튼 목록(`onMenu`)은 그대로 함께 나가고, 그릴 수 없으면 목록이 보인다.

**Tech Stack:** Kotlin/JVM 17, ViaBackwards 5.13.2 의 `Dialog`, `com.sun.net.httpserver`, 순수 JS + canvas 2D, Android `View`/`Canvas`, GNU Unifont(OFL 1.1).

**Spec:** `docs/superpowers/specs/2026-12-29-ingame-windows-design.md` — 사용자가 2027-01-02 에 만들라고 함("그냥 게임 화면처럼 보여주기 그것도 같이 작업하고 … 모든 작업은 추천대로"). 1-가(엔진·웹)와 1-나(앱)를 이어서 만들고, 릴리스는 사용자가 정한다.

## Global Constraints
- 놓는 값: 폭 W 기본 200(1~1024), 접는 폭 W−8, 줄 높이 9, 글 높이 9×줄+8, 줄 왼쪽 = ⌊W/2⌋−⌊ceil(폭)/2⌋, 줄 위 = 4+9×줄 번호. 그림 위 = 줄 위+7−ascent, 이동 폭 = trunc(0.5+투명 열을 뺀 폭×배율)+1, 굵으면 +1(Unifont 글자는 +0.5). 본문 사이 10칸. 그림자 = `shadow_color` 또는 글자 색의 1/4. 더하기는 게임처럼 float(웹은 `Math.fround`).
- 한도: 조각 20,000·깊이 48·글자 20,000·줄 200·모양 2,000·누름 200·설명 200(하나 2,000자)·보낼 자료 300,000자, 그림판 한 변 4,096화소, 본문 가운데에서 1,024×1,024칸. 넘으면 목록.
- 누르는 값(동작 태그)은 엔진 밖으로 나가지 않는다. 로그·브라우저 저장소에 창의 글·누른 값을 남기지 않는다.
- `Wire.API` 1·`LINK_VERSION` 4·`TERMS_VERSION` 2 그대로, 더하기만. 새 REST 는 `HttpLink.kt` 의 `appMay` 에(게임은 안 됨). 지금 되는 버튼 목록은 모두 그대로 된다.
- 마인크래프트의 글꼴·아이템 그림은 넣지 않는다(글자 폭 표는 잰 숫자라 넣는다). 도스온라인 창·팩·닉네임은 커밋하지 않는다.
- 화면 글 [한국어, 영어], 기호는 단색 BMP, 코드 주석 한국어. 새 리소스팩 읽기 → `PackFonts.CACHE_VERSION` 8, 서버 팩 id `pack3`.
- 네트워크 스레드: 소식 하나의 길이만큼만 훑는다.

## Review Focus
1. 누르려는 순간 창이 바뀐다(상품이 밀리거나 이름 없는 단추의 값만 바뀜) → 다른 상품이 눌리면 안 된다. 차례 번호처럼 보이는 숫자가 사실은 상품 번호인 서버(`1|buy`·`2|buy`)도.
2. 그림 한 장만 못 받았다 / 팩의 글꼴 하나를 우리가 못 읽는다 → 밀린 그림을 그리지 않고 목록, 까닭 한 줄.
3. 창이 열린 채 다른 창(진짜 상자·모루·자식 창)으로 바뀌거나, 닫았더니 부모 창이 다시 열린다 → 그림과 목록이 같은 창을 가리킨다. 부모 창의 누르는 곳이 살아 있다.
4. 화면을 두 곳(폰·컴퓨터)에서 보고 있거나 중간에 끊겼다 다시 붙는다 → 바뀐 줄만 받은 화면이 낡은 그림으로 남지 않는다.
5. 폰에서 작은 단추를 누르거나 두 손가락으로 키운 채 창이 0.45초마다 다시 온다 → 키운 자리가 풀리지 않고, 누른 것은 누른 그때의 그림 기준.

---

### Task 1: 글자 폭 표와 글꼴
**Files:** Create `core/src/main/resources/web/windowfont.json`(폭 표 2,413자 + 직접 찍은 95자), `core/src/main/resources/web/unifont.bin`(한자 뺀 Unifont, gzip), `core/src/main/resources/web/unifont-license.txt`, `tools/window-font/make.py`(만드는 법), `core/src/main/kotlin/kr/jamsuham/core/window/WindowFont.kt`; Modify `cloud/.../Http.kt`(`static` 의 종류 `json`·`bin`·`txt`); Test `tools/corebuild/harness/src/main/kotlin/WindowTests.kt`(모드 `window`)
**Interfaces — Produces:** `class Letter(val w: Int, val h: Int, val rows: IntArray, val scale: Float, val advance: Float, val bold: Float)`(rows = 줄마다 비트, 맨 왼쪽이 높은 비트; 위 = 줄의 위), `object WindowFont { fun letter(cp: Int): Letter?; val MISSING: Letter }` — null = 폭을 모름. 파일은 core 의 자원 하나를 웹(`/windowfont.json`)과 앱이 같이 쓴다.
- [ ] 시험: 폭 `A`6 `i`2 `l`3 `t`4 `f`5 `@`7 ` `4, `가` 8(굵게 +0.5), `ㄱ`·`漢`·`あ` 9, 표 2,413자가 모두 폭을 갖고 95자의 그림 폭 = 이동 폭−1, `\u200c` 0.
- [ ] 실패 → 만듦 → 통과. Unifont 는 공식 배포본에서(게임과 같은 버전), 한자(U+3400–4DBF·4E00–9FFF·F900–FAFF·20000–)는 모양 없이 폭 9. 커밋.

### Task 2: 창 읽기와 누르기 판단
**Files:** Create `core/.../window/ServerWindow.kt`, `core/.../window/WindowReader.kt`, `core/.../window/WindowDesk.kt`; Modify `core/.../via/DialogClicks.kt`(누르는 글자 묶기를 함께 쓰게 `specs(...)` 로 꺼냄 — 결과는 그대로); Test `WindowTests.kt`, `DialogTests.kt`(`dialogclicks` 그대로)
**Produces:**
- `data class WindowPiece(text, style)`, `WindowStyle(font: String?, color: Int?, bold, italic, underline, strike: Boolean, shadow: Int?, press: Int, hover: Int)`(-1 = 없음), `WindowBody(width: Int, lines: List<List<WindowPiece>>)`, `WindowButton(label: ChatText, width: Int, press: Int, hover: Int)`, `data class ServerWindow(id, rev, title: ChatText, body, styles, hovers: List<List<List<WindowPiece>>>, buttons, columns, exit: WindowButton?, canClose: Boolean, why: String?)` — `why` = `"input"`·`"big"` 이면 그리지 못함(내용은 비움).
- `WindowReader.read(dialog: Dialog): Reading(window, targets: List<WindowTarget>)`, `WindowTarget(widget: Widget, tag: CompoundTag?, label: String)`.
- `class WindowDesk { fun open(r: Reading): ServerWindow; fun refresh(r: Reading): ServerWindow?(달라진 것이 없으면 null); fun close(); fun find(id, rev, k, now): Found }`, `Found.result` = `"sent"|"changed"|"closed"`, `Found.target`.
- [ ] 시험(읽기): `[a,b,c]` 물려받기, `extra`, `§` 코드(색은 꾸밈을 풀고 `r` 은 그 조각의 모양으로), 예전 이름(`clickEvent`·`hoverEvent`), `\n` 줄, 같은 모양은 한 번, 색 이름·`#rrggbb`, `shadow_color` 정수·네 실수, 설명(글·아이템), 아이템 본문은 이름과 설명 글, 단추·예/아니오·목록(자식 창)·닫기, 입력칸 → `input`, 한도마다 → `big`, 5만 조각·깊이 100 이 1초 안.
- [ ] 시험(누르기, Review Focus 1): 번호만 오름 → 가장 새 태그로 `sent`, 상품이 빠져 밀림 → 남은 같은 상품, 없으면 `changed`, `…|101`→`…|102` → `changed`, 창 안의 앞 번호가 서로 다르면(`1|buy`·`2|buy`) 번호를 떼지 않고 견줌, 3초 지난 rev → `changed`, 다른 id → `closed`, 누르는 값만 바뀌어도 rev 가 오름.
- [ ] 실패 → 만듦 → 통과 → 규칙을 한 줄씩 망가뜨려 시험이 잡는지. 커밋.

### Task 3: 엔진에 잇기
**Files:** Modify `AppDialogViewProvider.kt`, `ViaSetup.kt`(`interface DialogHooks { fun action(action, value); fun window(w: ServerWindow?) }`), `McConnection.kt`, `AfkSession.kt`, `Models.kt`(`SessionListener.onWindow(window: ServerWindow?)`); Create `tools/test-server/window.js`(장면 `window`, 1.21.8·26.1 로 `show_dialog`·`custom_click_action`); Modify `server.js`, `pack/make.py`(`window.zip`); Test harness `windowline <포트>`, `goback`, `dialog`
**Produces:** `McConnection.pressWindow(id, rev, k, done: (String) -> Unit): Boolean`·`AfkSession.pressWindow(...)`(같은 모양, `userActed(canMove = true)`), 같은 `onMenu` 는 다시 안 부름.
- 창은 목록이 보이는 동안(DIALOG_VIEW)만 있다: 답 기다리기·모루·진짜 상자·닫힘·끊김 → `onWindow(null)` (그때는 지금의 목록이 보인다). 부모 창으로 돌아가면 처음 읽어 둔 것을 다시 낸다(`Dialog` 마다 기억 — `prepare` 가 누르기를 빼 버리므로).
- [ ] 시험: 장면의 상점 창이 그림 정보로 오고 누르면 서버에 그 값(가장 새 번호)이 닿음, 0.45초마다 다시 보내도 바뀐 줄이 있을 때만 rev 가 오르고 `onMenu` 는 안 늘어남, 닫기 → 부모 창의 누르기가 됨(Review Focus 3), 진짜 상자가 열리면 `null`, 누른 뒤 다른 곳으로 옮겨져도 `goback` 이 되돌리지 않음.
- [ ] 실패 → 만듦 → 통과, `dialogclicks`·`dialognote`·`lobby`·바닐라 26.4.1 `dialog` 그대로. 커밋.

### Task 4: 못 읽은 글꼴 표시
**Files:** Modify `core/.../pack/PackFonts.kt`(`FontSet.plain: Set<String>` = 바닐라 기본 글꼴로 이어지는 글꼴, `FontSet.holes: Set<String>` = 못 읽은 것이 있는 글꼴, `"*"` = 한도에 걸린 팩; 합치기·저장·`CACHE_VERSION` 8), `cloud/.../Packs.kt`(`fonts.json` 에 `plain`·`holes`, `pack3`), 웹 `glyphrules.js`(`mergeTables`); Test `packfix`·`packweb`·`glyphs-test.mjs`
- [ ] 시험: `reference minecraft:default` → plain(참조의 참조도), `ttf`·`unihex`·없는 그림·없는 참조 → hole, 한도 → `*`. 실패 → 만듦 → 통과. 커밋.

### Task 5: 놓는 규칙 (`WindowLayout`)
**Files:** Create `core/.../window/WindowLayout.kt`; Test `WindowTests.kt`
**Produces:** `interface WindowGlyphs { fun find(font: String, cp: Int): PackFonts.Glyph?; fun space(font: String, cp: Int): Float?; fun plain(font: String): Boolean; fun hole(font: String): Boolean; fun measure(g: PackFonts.Glyph): Cell? }`, `class Cell(w: Int, h: Int, trim: Int)`, `WindowLayout.place(w: ServerWindow, g: WindowGlyphs): Placed`, `Placed(width, height, marks: List<Mark>, hits: List<Hit>, box: Box, unknown: String?, pending: List<PackFonts.Glyph>)`, `placeLines(lines, styles, width, g)`(설명 상자), `hitAt(p, x, y): Hit?`, `target(p, hit): Box`(같은 누름이 붙어 있는 덩이).
- [ ] 시험(값을 글자로 적은 표): 가운데 맞춤(홀수 폭·소수 폭), 뒤로 가는 빈칸, 굵게(그림 1칸·Unifont 0.5칸), 음수 높이 그림의 이동 폭, ascent 로 위아래, 겹친 것은 나중 것이 눌림, 접기(마지막 띄어쓰기·띄어쓰기 없음·빈 줄·끝의 `\n`), 그림자 색, 본문 둘, 모르는 글자 → `unknown`, 그림 없음 → `pending`, 글꼴이 아예 없으면 네모, 줄 200·글자 2만이 1초 안.
- [ ] 실패 → 만듦 → 통과 → 이 PC 의 실제 창 46개를 `sim.py`(사용자가 게임과 같다고 한 그림)와 견줌: 줄 폭·보이는 범위·누르는 네모가 모두 같은지(결과만 적고 자료는 커밋하지 않음). 커밋.

### Task 6: 클라우드
**Files:** Modify `Wire.kt`(`window`·`parseWindow`·`windowPatch(prev, next): JsonObject?`·`patchWindow(prev, patch): ServerWindow?`), `Runner.kt`(`pressWindow(id, rev, k, done): Boolean`), `link/Worker.kt`·`link/MasterLink.kt`(소식 `window`, 명령 `pressWindow` → `pressR`), `Sessions.kt`, `Http.kt`, `HttpLink.kt`, `CloudClient.kt`(`pressWindow(id, windowId, rev, k): String`); Test harness `wire`, `linknet`/`nodeunit`, `webapi`, `phonelink`, `cloud`
**Produces:** SSE `window {sid, window}` 또는 `{sid, id, rev, from, lines: {"0": […]}}`(본문을 이어서 센 줄 번호), 세션 JSON 의 `window`, `POST servers/{id}/window/press {id, rev, k}` → `{ok, result}`(`sent|changed|closed|no_answer`, 회원마다 분당 120).
- [ ] 시험: 오가도 그대로, 바뀐 줄만, 모양·줄 수가 다르면 통째로, `from` 이 다르면 `null`, 모르는 열쇠 무시, 1초에 20번 바뀌어도 소식은 4번까지·마지막 것이 옴, 나중에 붙은 화면의 첫 소식 다음 조각이 이어짐(Review Focus 4), 앱은 되고 게임은 403, 로그에 창 글 없음, 예전 접속용 서버(모르는 명령) → `no_answer`.
- [ ] 실패 → 만듦 → 통과. 커밋.

### Task 7: 웹
**Files:** Create `web/windowrules.js`(`WindowLayout`·`patchWindow`·`windowfont` 읽기를 옮긴 순수 함수 + `fitScale`), `web/window.js`(그리기·키우기·누르기), `tools/test-server/cloud/window-test.mjs`, `tools/test-server/cloud/web-window-test.js`; Modify `session.js`(메뉴 창), `glyphs.js`(그림 받기를 함께 씀, 429 는 0.5초 뒤), `style.css`, `.github/workflows/cloud.yml`(`harness window window.json` → `window-test.mjs`), `.superpowers/helpers/whole.sh`
- [ ] `harness window <파일>` 이 표와 무작위 창 수만 개의 입력·답을 적고 `window-test.mjs` 가 웹 쪽의 답과 견준다 → 실패 → 만듦 → 통과.
- [ ] 화면 시험(`web-window-test.js`, 1.21.8 장면 `window`): 컴퓨터(정수 배, 마우스 올리면 설명·손 모양, 누르면 서버에 닿음, 테두리), 360 폭 폰·가로 폰(작은 단추는 먼저 2.5배, 두 손가락·끌기·두 번, 길게 누르면 설명), 0.45초마다 다시 와도 키운 자리 그대로(Review Focus 5), [버튼 목록으로]↔[그림으로] 기억, 그림 글자 끔·그림 하나 404·모르는 글꼴 → 목록과 까닭(Review Focus 2), 5초 넘게 늦으면 목록이었다가 그림, 뒤로 가기·ESC, 사파리 엔진.
- [ ] 실패 → 만듦 → 통과 → 실제 상점 창을 이 PC 에서 띄워 그림으로 견줌(커밋 안 함). 커밋.

### Task 8: 클라우드 마무리
**Files:** `cloud/version.properties` 3.16.0, `web/patchnotes.js`, `docs/notes/engine.md`·`cloud.md`·`build-and-tests.md`, `docs/CLOUD.md`(정보 화면의 글꼴 라이선스 포함), `cloud/guide/README.txt`(바뀐 문구가 있으면)
- [ ] 통째 시험. 커밋·푸시(브랜치만).

### Task 9: 앱
**Files:** Create `app/.../WindowView.kt`(그리기·손가락), Modify `ChatPanel.kt`(메뉴 창), `SessionHub.kt`, `CloudHub.kt`, `Glyphs.kt`(칸의 투명 열 재기), `AppSettings.kt`(목록/그림 기억), 정보 화면(글꼴 라이선스); Test 두 판 컴파일, `smoke.yml -f only=link`(클라우드 잠수의 창)·`smoke`(체험 서버 또는 시험 서버의 창)
- [ ] 웹과 같은 규칙: 폭에 맞춤, 28dp 보다 낮은 단추는 먼저 2.5배, 두 손가락·끌기·두 번, 길게 누르면 설명, 누른 자리 테두리 0.3초, 목록/그림 바꾸기. 웹과 연결하지 않은 폰도 폰 잠수의 창은 그림으로 보인다.
- [ ] 에뮬레이터에서 눌러 보고(Play 판, R8) 그림을 본다. 커밋.

### Task 10: 안 보는 창 닫기 (폰 잠수만)
**Files:** Modify `AfkSession.kt`(`closeUnseenWindow()`, 내가 연 창 표시), `SessionHub.kt`(채팅 화면이 2분 동안 앞에 없음); Test harness `windowline`
- [ ] 시험: 두 겹 `back` 창 → 모두 닫힘(3초 안에 또 열리면 다시, 여섯 번까지), ESC 로 안 닫히는 창·서버가 스스로 띄운 창은 그대로. 실패 → 만듦 → 통과. 커밋.

### Task 11: 앱 마무리와 검토
**Files:** `gradle.properties` 2.14.0, `app/src/main/assets/patchnotes.json`, `docs/notes/app.md`·`releases.md`, `docs/HANDOFF.md`, `CLAUDE.md` 다음 할 일, 설계 문서의 상태
- [ ] 새 눈의 검토 한 번(Review Focus 를 그대로 줌) → 큰 것만 시험부터 고침 → 통째 시험·에뮬레이터 다시. 사용자에게 보고: 도스온라인에서 볼 것, `main` 푸시 물음.
