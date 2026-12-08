# 웹 6단계 설정 (cloud 3.6.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 회원별 화면 설정(디자인 3종·밝기·언어·글자 크기·채팅 글자 크기·시간 표시·새 서버 기본값)을 서버에 저장해 회원의 모든 기기에서 같게 보이게 하고, 웹에 앱과 같은 설정 창을 둔다.

**Architecture:** 서버는 `MemberRec.settings`(회원이 바꾼 키만 든 JsonObject)에 `POST settings`(바꾼 키만 보내면 합침)로 저장하고, `me`·hello 의 `member.settings` 와 실시간 `settings` 소식으로 내준다. 웹은 `<head>` 의 작은 일반 스크립트 `look.js` 가 이 브라우저의 마지막 설정(`localStorage['jamsu_settings']`)으로 그리기 전에 색·글자 크기를 정하고, 모듈 `settings.js` 가 서버 값을 받아 합치고·적용하고·저장한다. 색은 앱 `Palette` 의 6벌(디자인 3 × 밝게/어둡게)을 `[data-look]` CSS 변수로 옮긴다.

**Tech Stack:** Kotlin/JVM (`com.sun.net.httpserver`, Gson), 빌드 도구 없는 ES 모듈 웹 + 일반 스크립트 하나, harness(Kotlin)·Playwright 시험.

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — 7절 "6단계 — 설정 (v3.6.0)", 6.1 의 `MemberRec.settings`, 부록 A 의 "디자인·언어" 줄과 "화면 설정" 세부(theme·night·language·text_scale·chat_text_sp(10~24, 기본 14)·chat_timestamps, 색 = `Ui.kt` 의 `Palette`).

## Global Constraints

- 하지 않는 것 (1단계부터): 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 나누기, `data/` 를 암호화 없이 내보내기, 토큰·비밀값을 로그에 찍기, 앱(`app/`) 동작 바꾸기.
- `Wire.API` 1·`CloudEntry`·`LinkCrypto.LINK_VERSION` 3 그대로 (설정은 본 서버와 웹만).
- 설정 키와 값 (서버·웹 같은 이름, 기본값): `theme` = `classic`|`pixel`|`clean` (classic) · `night` = `system`|`light`|`dark` (system) · `lang` = `system`|`ko`|`en` (system) · `textScale` = `small`|`normal`|`large`|`huge` (normal, 배율 0.9·1·1.15·1.3) · `chatSize` = 정수 10~24 (14) · `timestamps` = 불리언 (true) · `newPackGlyphs` = 불리언 (true).
- 색 값 = 앱 `Ui.kt` 의 `Palette` 그대로 (bg·card·input·text·muted·accent·onAccent·ok·warn·err·info·divider, 픽셀만 stroke `#000000`/`#555555`). 모서리: 기본 12px(큰 것 16px)·픽셀 0·깔끔 ×1.5(18px·24px).
- 글은 `t('한국어', 'English')`. 앱에 있는 문구는 앱 그대로 (`SettingsActivity`), 단 "폰 설정 따라" → `기기 설정 따라`/`Follow system` (웹은 컴퓨터에서도 씀). 서버가 만드는 글은 한국어만.
- 이 단계에서 정한 것 (앱과 다르거나 설계가 말하지 않은 것 — 결정 문서에 옮긴다):
  - R1 저장은 회원이 바꾼 키만(`POST settings` = 합침). 모르는 키·틀린 값은 400, 디스크에서 읽을 때는 틀린 것을 버림.
  - R2 실제로 쓰는 값 = 기본값 ⊕ 이 브라우저의 마지막 값(`jamsu_settings`) ⊕ 서버 값(있는 키만). 예전 `jamsu_lang` 은 처음 한 번 `lang` 으로 옮긴다.
  - R3 위 줄의 언어 단추(로그인 화면에도 필요)는 그대로 두고 누르면 `lang` 을 `ko`/`en` 으로 저장.
  - R4 `night: system` = 브라우저의 `prefers-color-scheme` (창이 열린 채 바뀌어도 따라감).
  - R5 글자 크기 배율은 채팅 밖의 글자에만. 채팅은 `chatSize` px 그대로(앱과 같음), 채팅 줄의 시간은 채팅 글자의 0.86배.
  - R6 픽셀 디자인의 테두리는 칸·카드·단추·입력칸에 안쪽 2px 그림자(`box-shadow: inset`)로 — 크기가 바뀌지 않게.
  - R7 새 서버 기본값은 그림 글자 하나(앱의 "와이파이에서만"·"이어서 잠수"는 웹에 없음 — 클라우드는 늘 이어서 접속). 앱의 "지금 있는 서버에도 모두 적용"은 만들지 않음.
  - R8 배너 그림은 하나 그대로 (앱의 디자인별 배너는 장마다 약 290KB). 화면 켜 두기·데이터 절약·알림 설정은 앱 전용이라 없음.
  - R9 개인정보처리방침 2판 1번에 "화면 설정" 을 더함 — 2판은 아직 릴리스 전이라 판·`TERMS_VERSION` 2 그대로, 시행일은 릴리스하는 날로 맞춘다.
- 릴리스: 이 단계 끝에 3.2.0~3.6.0 을 한 번에 (`cloud-5` = 3.6.0, 사용자 결정 2026-12-08). `jamsucloud.version=3.6.0`.

## Review Focus

1. 두 기기가 거의 동시에 서로 다른 설정을 바꿈 → 둘 다 남고 두 기기 모두 같은 결과 (Task 1 시험: 동시에 보낸 두 POST 의 키가 모두 남음).
2. `localStorage['jamsu_settings']` 가 깨진 글(`{bad`)이거나 저장소를 못 씀 → 화면은 기본값으로 뜨고 브라우저 오류 없음 (Task 2 시험).
3. "기기 설정 따라" 인 채로 컴퓨터의 밝게/어둡게가 바뀜 → 새로고침 없이 색과 채팅의 읽기 좋은 색(`readable`)이 따라감 (Task 2 시험).
4. 채팅 칸에 글을 쓰던 중 설정 창에서 언어를 바꿈 → 쓰던 글이 그대로, 창의 글은 새 언어로 (Task 3 시험).
5. 폰(가로 412px 안팎)에서 글자 크기 "아주 크게" → 화면이 옆으로 넘치지 않고 설정 창은 화면 안에서 스크롤 (Task 3 터치 시험).

---

### Task 1: 서버 — 회원 화면 설정 저장 (`WebSettings.kt`, `POST settings`, `member.settings`, `settings` 소식)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/WebSettings.kt`
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt` (`MemberRec` 끝에 `val settings: JsonObject? = null`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Sessions.kt` (`memberJson` 에 `settings`, 새 `saveSettings`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Http.kt` (`settings` 경로, `ROUTE_WORDS` 에 `"settings"`)
- Test: `tools/corebuild/harness/src/main/kotlin/WebApiTest.kt` (새 묶음 — `launch("settings")` 로 따로 띄움)

**Interfaces:**
- Produces:
  ```kotlin
  /** 회원별 화면 설정 (3.6.0). 키·값은 계획 Global Constraints 의 표 그대로 */
  object WebSettings {
      /** [current] 에 [changes] 의 키를 덮은 새 객체 (둘 다 그대로 둠). 모르는 키·틀린 값 → IllegalArgumentException(화면에 보일 한국어 이유) */
      fun merge(current: JsonObject?, changes: JsonObject): JsonObject
      /** 디스크에서 읽은 값에서 모르는 키·틀린 값을 뺀 새 객체 (null → 빈 객체) */
      fun clean(stored: JsonObject?): JsonObject
  }
  ```
  - 이유 글: 모르는 키 `"알 수 없는 설정입니다: <키>"`, 틀린 값 `"설정 값이 올바르지 않습니다: <키>"`. 고르는 값은 JSON 문자열만, `chatSize` 는 소수 없는 JSON 숫자 10~24 만, 불리언은 JSON 불리언만 (`"14"`·`14.5`·`"yes"` 는 틀림).
  - `SessionManager.saveSettings(memberId: String, changes: JsonObject): JsonObject` — `WebSettings.merge(null, changes)` 로 먼저 확인(던지면 저장 안 함) → `store.updateMember(memberId) { it.copy(settings = WebSettings.merge(it.settings, changes)) }` (회원 잠금 안에서 합침) → 그 회원의 모든 실시간 연결에 `settings {settings}` → 합친 결과(`clean` 한 것)를 돌려줌.
  - `memberJson(m)` 에 `"settings" to WebSettings.clean(m.settings)` (→ `GET me` 와 hello 의 `member.settings`).
  - REST `POST settings` (본문 = 바꿀 키만) → `{ok, settings}`. `whoAgreed`(로그인 401·약관 403), `limit("settings:<회원 id>", 60, 60)`, `IllegalArgumentException` → 400 `bad_request`(그 글).
  - 회원 탈퇴는 회원 파일을 지우므로(`store.deleteMember`) 설정도 함께 사라진다 — 따로 할 것 없음.

- [ ] **Step 1: 실패하는 시험** — `WebApiTest.kt` 끝쪽(`finally` 앞)에 묶음 "설정". `launch("settings")`, `CloudClient` 시험 로그인 P(약관 동의)·같은 회원의 두 번째 기기 P2(`loginDev` 같은 이름 — P2 는 `CloudStream` 으로 실시간 연결)·다른 회원 O. 항목:
  - "설정: 처음엔 빈 객체 (me·hello)" — `P.me().member.settings` 가 `{}`, P2 의 hello `member.settings` 도 `{}`.
  - "설정: 바꾼 키만 덮어 합침" — `POST settings {theme:"pixel"}` 의 답 `settings == {theme:"pixel"}` → `POST {chatSize:20, timestamps:false}` 의 답 `== {theme:"pixel", chatSize:20, timestamps:false}`, `me` 도 같음.
  - "설정: 같은 회원의 다른 기기에 settings 소식" — 위 두 번째 POST 뒤 3초 안에 P2 가 `settings` 소식, `settings.chatSize == 20`.
  - "설정: 동시에 바꾼 서로 다른 키가 모두 남음" (Review Focus 1) — 스레드 두 개가 동시에 `{lang:"en"}`·`{night:"dark"}` → `me` 에 둘 다(+ 앞의 키).
  - "설정: 틀리면 400, 저장 안 됨" — `{color:"red"}`(글에 `color`)·`{theme:"neon"}`·`{chatSize:9}`·`{chatSize:25}`·`{chatSize:14.5}`·`{chatSize:"14"}`·`{timestamps:"yes"}`·`{theme:"clean", x:1}` 모두 400 `bad_request`, 마지막 것 뒤에도 `me` 의 `theme == "pixel"`.
  - "설정: 다른 회원에게는 안 보임" — `O.me().member.settings == {}`.
  - "설정: 로그인 없으면 401, 약관 전이면 403" — 로그인 안 한 `CloudClient` 의 `POST settings` → `login_required`, 약관 동의 전 회원 → `terms_required`.
  - "설정: 다시 켜도 그대로" — `relaunch("settings")` 뒤 `P.me().member.settings` 가 끄기 전과 같음.
  - "설정: 디스크의 틀린 값은 읽을 때 뺌" — `WebSettings.clean(JsonParser.parseString("""{"theme":"neon","chatSize":99,"x":1,"lang":"en","timestamps":true}""").asJsonObject) == {lang:"en", timestamps:true}`.
- [ ] **Step 2: 실패 확인** — `./gradlew -q -p tools/corebuild :harness:installDist -Pkotlin.compiler.execution.strategy=in-process` 가 `WebSettings` 가 없어 컴파일 실패.
- [ ] **Step 3: 구현** — 위 Interfaces 대로.
- [ ] **Step 4: 통과 확인** — `harness webapi` 전부(137 + 새 항목), CI 12개 모드(`wire chatlimit sched linkcrypto linknet nodeunit members license webapi chatlog mapgrid packweb`) 그대로.
- [ ] **Step 5: 커밋** — `클라우드(3.6.0): 회원별 화면 설정 — POST settings(바꾼 키만 합침)·member.settings·settings 소식, 모르는 키·틀린 값은 400`

### Task 2: 웹 — 설정 적용 (`look.js`·`settings.js`·디자인 6벌 CSS·글자 크기·시간·언어)

**Files:**
- Create: `cloud/src/main/resources/web/look.js` (일반 스크립트 — 모듈 아님), `cloud/src/main/resources/web/settings.js` (모듈)
- Modify: `index.html`·`terms-ko.html`·`terms-en.html`·`privacy-ko.html`·`privacy-en.html` (`<head>` 의 `style.css` 바로 뒤에 `<script src="look.js"></script>`)
- Modify: `style.css` (맨 위 변수 블록 → 6벌, 픽셀 테두리, `--ts`·`--chat-size`·`.no-time`, `font-size`/`font` 의 px 를 배율로)
- Modify: `chat.js`(`dark()` → `!isLight()`), `inventory.js`·`session.js`(`renderPlayers`)·`map.js` 의 `matchMedia('(prefers-color-scheme: light)')` → `isLight()`, `main.js`(언어 단추·hello/me·`settings` 소식·다시 그리기 연결), `ui.js`(처음 언어를 `settings.js` 가 정함)
- Test: `tools/test-server/cloud/web-test.js` (끝의 "끊기 → 삭제" 바로 앞에 "설정 적용" 묶음 — 앞의 그림 글자 px 시험이 기본 글자 크기로 돌게)

**Interfaces:**
- Consumes: Task 1 의 `POST settings`, `member.settings`(me·hello), 소식 `settings {settings}`.
- Produces:
  - `look.js`: `window.jamsuLook(s)` — `s` 의 키(없으면 기본값)로 `document.documentElement` 에 `data-look="<theme>-<dark|light>"`, `style.colorScheme`, CSS 변수 `--ts`(배율)·`--chat-size`(`<chatSize>px`), 클래스 `no-time`(`timestamps === false`)을 넣고 어둡게인지(불리언)를 돌려준다. 읽자마자 `localStorage['jamsu_settings']`(깨졌거나 못 읽으면 `{}`)로 한 번 부른다. 틀린 값은 기본값으로.
  - `settings.js`:
    - `export const DEFAULTS = { theme: 'classic', night: 'system', lang: 'system', textScale: 'normal', chatSize: 14, timestamps: true, newPackGlyphs: true }`
    - `export function current()` — 지금 쓰는 값 (R2).
    - `export function isLight()` — `current().night` 와 `prefers-color-scheme` 로.
    - `export function adopt(server)` — me·hello·`settings` 소식의 서버 값을 덮고 → 저장(`jamsu_settings`)·적용.
    - `export async function change(patch)` — 바로 덮고 저장·적용, 로그인해 있으면(`state.account`) `api('POST', 'settings', patch)`. 실패하면 `toast(t('설정을 저장하지 못했습니다', "Couldn't save the settings"))` (화면의 값은 둠 — 다음 hello 가 맞춤).
    - `export const lookHooks = { relang: () => {}, redraw: () => {} }` — 적용할 때 언어가 바뀌었으면 `relang()`(main.js: 지금 언어 단추가 하는 다시 그리기 전부), 색·글자가 바뀌었으면 `redraw()`(main.js: `renderSession(true)`·`renderPlayers()`·`renderInventory()`). `night: system` 이면 `prefers-color-scheme` 이 바뀔 때도 `jamsuLook` → `redraw()`.
    - 처음 읽힐 때: `jamsu_settings` 가 없고 `jamsu_lang` 이 있으면 `lang` 으로 옮겨 저장. 언어 = `lang` 이 `system` 이면 `navigator.language` 가 `ko` 로 시작하는지, 아니면 그 값 → `setEnglish`.
  - `main.js`: 언어 단추 = `change({ lang: isEnglish() ? 'ko' : 'en' })` (다시 그리기는 `relang` 훅이). hello·`me` 를 받으면 `adopt(member.settings)`, `on('settings', d => adopt(d.settings))`. 예전 `matchMedia(...).addEventListener('change', …renderSession(true))` 는 `redraw` 훅으로 옮김.
  - `style.css`: `:root, [data-look="classic-dark"] { … }` 와 나머지 5벌을 **아무 요소에나** 걸 수 있게(`[data-look="…"]` — 설정 창의 디자인 견본이 씀), 변수에 `--stroke`(픽셀만, 나머지 `transparent`)·`--radius`·`--radius-lg`(지금 16px 로 적힌 곳: `.login-card`·`.dialog`). `[data-look^="pixel"] :is(.panel, .server, .login-card, .dialog, button, .button, input, textarea, select) { box-shadow: inset 0 0 0 2px var(--stroke); }`. `:root { --ts: 1; --chat-size: 14px; }`, 모든 `font-size: Npx` → `font-size: calc(Npx * var(--ts))`, `body`·`.code`·`.log-view` 의 `font:` 줄임말도 같게, `.chat { font-size: var(--chat-size) }`, `.line .time { font-size: .86em }`, `.no-time .line .time { display: none }`. 예전 `@media (prefers-color-scheme: light)` 블록은 지운다(`look.js` 가 정함).

- [ ] **Step 1: 실패하는 시험** — `web-test.js` "설정 적용" (페이지 안 `call` 로 `POST settings`, 끝에 기본값으로 되돌림):
  - "설정: 픽셀·어둡게 → data-look·색·모서리·테두리" — `{theme:'pixel', night:'dark'}` → 3초 안에 `documentElement.dataset.look === 'pixel-dark'`, `--bg` 가 `#1D1D1D`, `--radius` 가 `0px`, `.panel` 의 `box-shadow` 에 `inset`.
  - "설정: 기기 설정 따라 — 밝게/어둡게가 바뀌면 바로 따라감, 채팅 색도" (Review Focus 3) — `{night:'system'}` + `emulateMedia({colorScheme:'light'})` → `pixel-light` 이고 채팅의 `0xFFFF55` 조각 색이 `rgb(184, 134, 11)`, `dark` → `pixel-dark` 이고 `rgb(255, 255, 85)`. (stay 장면이 접속할 때 보내는 인사 줄 `§a어서오세요 §e테스트 서버입니다` 의 `테스트 서버입니다` 조각 — 화면에서 밀려났으면 그 서버를 끊었다 다시 시작해 새 인사 줄을 받는다)
  - "설정: 글자 크게·채팅 20·시간 끄기" — `{textScale:'large', chatSize:20, timestamps:false}` → `body` 글자 `17.25px`, `#chat` 글자 `20px`(배율과 무관), 채팅 줄의 `.time` 이 `display: none`.
  - "설정: 영어 → 화면 글이 영어, 언어 단추는 서버에 ko/en 으로 저장" — `{lang:'en'}` → `#btn-account` 글 `Account`, 언어 단추를 누르면 한국어로 바뀌고 `GET me` 의 `settings.lang === 'ko'`.
  - "설정: 같은 회원의 다른 기기에도 바로" — 새 `browser.newContext` 로 같은 닉네임 로그인한 페이지가 위 변경 뒤 `data-look` 이 같음 (그 페이지에서 `POST {theme:'clean'}` 하면 첫 페이지도 `clean-…`).
  - "설정: 새로고침·약관 페이지도 그리기 전에 같은 디자인" — `page.reload()` 의 `domcontentloaded` 때 `data-look` 이 이미 `clean-…`, `terms-ko.html` 을 열어도 같음.
  - "설정: 깨진 저장값이면 기본 디자인으로 뜸, 오류 없음" (Review Focus 2) — `localStorage.setItem('jamsu_settings', '{bad')` → 새 탭(같은 문맥)으로 `terms-ko.html` → `data-look` 이 `classic-…`, 그 탭의 `pageerror` 없음.
- [ ] **Step 2: 실패 확인** — `webrun.sh` 의 web 이 위 항목에서 실패 (`data-look` 없음).
- [ ] **Step 3: 구현** — 위 Interfaces 대로. 색 값은 Global Constraints(앱 `Palette`).
- [ ] **Step 4: 통과 확인** — `web-test.js` 전부(109 + 새 항목), `web-touch-test.js` 63·`web-admin-test.js` 21·`web-login-test.js` 17 그대로.
- [ ] **Step 5: 커밋** — `웹(3.6.0): 화면 설정 적용 — 디자인 3종 × 밝게/어둡게, 글자 크기·채팅 글자·시간 표시·언어, 그리기 전에 look.js`

### Task 3: 웹 — 설정 창 (⚙ 단추, 화면·채팅·새 서버 기본값)

**Files:**
- Modify: `cloud/src/main/resources/web/settings.js` (`settingsDialog`), `index.html`(위 줄 `#btn-account` 앞에 `<button id="btn-settings" class="ghost small" title aria-label>⚙</button>` — `title`·`aria-label` 은 `applyLang` 이 `설정`/`Settings` 로), `ui.js`(`applyLang`), `main.js`(단추 연결), `session.js`(`editServer` 의 새 서버 그림 글자 기본값), `style.css`
- Test: `tools/test-server/cloud/web-test.js`, `web-touch-test.js`

**Interfaces:**
- Consumes: Task 2 의 `current`·`change`·`DEFAULTS`, `[data-look]` 견본, ui.js 의 `dialog`·`el`·`t`·`actions`.
- Produces:
  - `export function settingsDialog()` — 제목 `설정`/`Settings`, 바꾸면 바로 적용(저장 단추 없음, [닫기]만). 고른 것이 바뀔 때마다 창 안을 다시 그린다(언어가 바뀌면 창 글도). 차례와 글(앱 `SettingsActivity` 그대로, R 표시는 웹에서 바꾼 것):
    - `화면`/`Appearance` — `디자인`/`Design`: 견본 단추 3개(`.theme-card`, `data-look="<theme>-<지금 밝기>"`, 안에 작은 카드 "서버"/"Server"·"● 잠수 중"/"● AFK"·[시작]/[Start], 아래 이름 `기본 (밤하늘)`/`Classic (night sky)`·`픽셀 (마인크래프트)`/`Pixel (Minecraft)`·`깔끔 (둥근 파랑)`/`Clean (soft blue)`, 고른 것 앞에 `✓ `). `밝기`/`Brightness`: `기기 설정 따라`/`Follow system`·`밝게`/`Light`·`어둡게`/`Dark`. `언어 · Language`/`Language · 언어`: `기기 설정 따라`/`Follow system`·`한국어`·`English` + 안내 `서버가 보내는 채팅과 메뉴 글자는 서버가 정한 언어 그대로 나옵니다.`/`Chat and menu text sent by the server stays in the server's language.` `글자 크기`/`Text size`: `작게`/`Small`·`보통`/`Normal`·`크게`/`Large`·`아주 크게`/`Extra large`. 고르는 단추는 `.choice` + 고른 것 `.on`·`aria-pressed`.
    - `채팅`/`Chat` — `채팅 글자 크기`/`Chat text size`: [−] 견본 `가나다 ABC 123 · N`/`Hello ABC 123 · N`(그 크기 px) [+] (10~24 에서 멈춤), 체크 `채팅 줄 앞에 시간 표시`/`Show time before each chat line`.
    - `새 서버 기본값`/`Defaults for new servers` — 체크 `리소스팩 그림 글자(칭호·아이콘) 표시`/`Show resource pack glyphs (titles, icons)` + 안내 `서버를 새로 추가할 때 이 값으로 시작합니다. 서버마다 서버 설정에서 따로 바꿀 수 있습니다.`/`New servers start with these values. You can still change them per server.`
    - 맨 아래 안내 `설정은 이 회원으로 로그인한 모든 기기에 같이 적용됩니다.`/`Settings apply to every device signed in to this member.`
  - `editServer(null)`(새 서버)의 그림 글자 칸 처음 값 = `current().newPackGlyphs !== false`. 고칠 때는 지금처럼 그 서버의 값.

- [ ] **Step 1: 실패하는 시험** — `web-test.js` (Task 2 묶음 뒤):
  - "설정 창: 디자인 3개·밝기 3·언어 3·글자 크기 4·채팅·새 서버 기본값" — ⚙ → `.theme-card` 3개, `.choice` 10개, 체크 2개, 제목 `설정`.
  - "설정 창: 픽셀을 누르면 바로 바뀌고 서버에 저장" — 견본 픽셀 → `data-look` 이 `pixel-…`, 견본 이름에 `✓ 픽셀`, `GET me` 의 `settings.theme === 'pixel'`.
  - "설정 창: 채팅 글자 + 두 번 → 16px, 견본도" — 14 에서 + 두 번 → `#chat` 글자 `16px`, 견본 글 `· 16` 이고 글자 `16px`. 24 에서 + 는 그대로 24.
  - "설정 창: 시간 표시 끄기 → 채팅 줄의 시간이 숨음, 켜면 다시".
  - "설정 창: 언어를 바꿔도 쓰던 채팅 글이 그대로" (Review Focus 4) — 채팅 칸에 `쓰던 글` → 설정 창 English → 창 제목 `Settings`·채팅 칸 값 `쓰던 글` → 한국어로 되돌림.
  - "설정 창: 새 서버 기본값 끄기 → 서버 추가 창의 그림 글자 칸이 꺼진 채" — 끄고 닫기 → `#btn-add` → 그 체크 꺼짐 → [취소]. 다시 켜 둔다.
  - 끝에 모든 설정을 기본값으로 되돌림 (`call('POST','settings', DEFAULTS 와 같은 값)`).
  - `web-touch-test.js` (세 기기 모두): "설정 창: 아주 크게여도 화면 안·옆으로 안 넘침" (Review Focus 5) — `POST {textScale:'huge'}` → ⚙ → 창이 화면 안·`documentElement.scrollWidth <= innerWidth`·창 안 스크롤로 맨 아래 [닫기]를 누를 수 있음 → 되돌림.
- [ ] **Step 2: 실패 확인** — `webrun.sh` 의 web·touch 가 위 항목에서 실패 (`#btn-settings` 없음).
- [ ] **Step 3: 구현** — 위대로. `.theme-card` 는 견본 칸이 그 디자인의 `--bg`·`--card`·`--accent` 등을 쓰게(`data-look` 이 변수를 바꿈).
- [ ] **Step 4: 통과 확인** — `web-test.js`·`web-touch-test.js` 전부, admin 21·login 17 그대로.
- [ ] **Step 5: 커밋** — `웹(3.6.0): 설정 창 — ⚙ 단추, 디자인 견본·밝기·언어·글자 크기, 채팅 글자·시간, 새 서버 기본값`

### Task 4: 방침·문서·버전 3.6.0·결정 문서·전체 확인

**Files:**
- Modify: `cloud/src/main/resources/web/privacy-ko.html`·`privacy-en.html` (1번의 서버 설정 줄 뒤에 화면 설정 한 줄, "바뀐 점"에 한 줄 — R9), `cloud/version.properties`(`3.6.0`), `docs/CLOUD.md`(8번 표에 "설정" 줄, 12번 `members/` 설명에 "화면 설정"), `CLAUDE.md`(3.6.0 항목·시험 수), 설계 6단계에 계획·결정 문서 줄
- Create: `docs/superpowers/plans/2026-12-09-web-phase6-settings-decisions.md` (R1~R9 + 구현하며 정한 것 + 마지막 검토)

- [ ] **Step 1: 방침·문서·버전** — 위 파일들. 방침 1번 한국어 `화면 설정(디자인·밝기·언어·글자 크기·채팅 글자 크기·시간 표시·새 서버 기본값). 여러 기기에서 같은 화면을 보여 주는 데 씁니다.` / 영어 `Display settings (design, brightness, language, text size, chat text size, timestamps, defaults for new servers), used to show the same screen on all your devices.`
- [ ] **Step 2: 전체 확인** — CI 12개 모드, `author`·`complete`·`glyphs`(node), `webrun.sh all`(web·touch·admin·login), `cloud` 58, `cloudnode` 36. 서버를 켜면 `v3.6.0` 이 찍히는지.
- [ ] **Step 3: 커밋** — `클라우드 3.6.0: 설정 — 방침 2판에 화면 설정, 문서·버전, 결정 문서`
