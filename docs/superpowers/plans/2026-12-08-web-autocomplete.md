# 웹 채팅 자동완성 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹 채팅에서 명령어 추천이 저절로 뜨고, Tab 으로 완성되고, 접속자 닉네임도 자동완성된다.

**Architecture:** 판단(마지막 단어·닉네임 맞추기·바꿔 넣기)은 DOM 없는 ES 모듈 `web/complete.js`. `chat.js` 의 `suggest(mode)` 가 서버 추천과 닉네임 추천을 고르고 버튼을 그린다. `main.js` 가 입력 0.25초 뒤 `suggest('auto')`, Tab 에 첫 버튼 적용 또는 `suggest('tab')`.

**Tech Stack:** 빌드 도구 없는 순수 JS(ES 모듈), node(단위 시험), Playwright(끝에서 끝), GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-08-web-autocomplete-design.md`

## Global Constraints
- 웹(`cloud/src/main/resources/web/`)·시험·`cloud.yml`·버전·문서만 바꾼다. 서버 Kotlin·`Wire.API`(1)·`LINK_VERSION`·`CloudEntry`·`core/`·`app/` 는 그대로.
- 일반 채팅 저절로 = 마지막 단어 2글자 이상, 명령어 인자 저절로 = 1글자 이상, Tab = 0글자부터. 버튼 20개까지. 기다림 250ms.
- 바꿔 넣기 = 엔진 `CommandSuggestions.apply` 규칙(시작·끝을 글 길이 안으로 자르고, 뒤에 공백 없음).
- 저절로 묻는 요청은 오류 알림 없음. Tab 으로 묻는 요청은 지금처럼 `act()`(오류 알림).
- `jamsucloud.version=3.0.1`.

## Review Focus
- 늦게 온 답: 서버 추천을 기다리는 사이 글을 더 치면 옛 글의 버튼이 뜨면 안 된다 → `suggest` 가 요청마다 번호를 올리고, 답이 왔을 때 번호와 입력값이 그대로일 때만 그린다 (Task 2 코드 검토 항목, Playwright 로는 경쟁을 재현하기 어려움).
- 횟수 제한(1분 120번)에 걸린 저절로 요청이 오류 알림을 띄우지 않아야 한다 (Task 2, 코드 검토).
- 버튼을 적용한 직후 같은 버튼이 다시 뜨면 안 된다 → 같은 이름 제외 (Task 1 시험 `exact name excluded`).
- 한글 조합 중 Tab (Task 2, `ev.isComposing` 이면 무시).
- 접속 중이 아닐 때·접속자 0명일 때 아무것도 뜨지 않고 오류 없음 (Task 1 시험 `empty names`, Task 2 Playwright 콘솔 오류 0).

---

### Task 1: 판단 모듈 `complete.js`

**Files:**
- Create: `cloud/src/main/resources/web/complete.js`
- Test: `tools/test-server/cloud/complete-test.mjs`

**Interfaces:**
- Produces:
  - `playerCompletion(text: string, names: string[], minLen: number) → { start: number, length: number, matches: string[] } | null` — 마지막 공백 뒤 단어로 맞춤. 맞는 것이 없거나 단어가 `minLen` 보다 짧으면 `null`.
  - `applyCompletion(text: string, r: { start, length }, match: string) → string`
  - `MAX_CHIPS = 20`

- [ ] **Step 1: 시험 작성** — `complete-test.mjs` 는 `../../../cloud/src/main/resources/web/complete.js` 를 import 하고 마지막 줄에 `RESULT complete <통과>/<전체>` 를 찍는다(하나라도 실패면 exit 1). 항목:
  - `chat prefix`: `playerCompletion('안녕 ste', ['Steve','Alex','stella'], 2)` → `{start:3, length:3, matches:['stella','Steve']}`
  - `case-insensitive`: `('STE', ['Steve'], 2).matches` → `['Steve']`
  - `min length`: `('안녕 s', ['Steve'], 2)` → `null`, `('안녕 s', ['Steve'], 0).matches` → `['Steve']`
  - `empty word`: `('안녕 ', ['b','A'], 0)` → `{start:3, length:0, matches:['A','b']}`, `('안녕 ', ['A'], 2)` → `null`
  - `exact name excluded`: `('hi Steve', ['Steve','Steven'], 2).matches` → `['Steven']`, `('hi Steve', ['Steve'], 2)` → `null`
  - `empty names`: `('ste', [], 0)` → `null`; `('ste', ['', null, 'Steve', 'Steve'], 0).matches` → `['Steve']`
  - `limit`: 이름 30개(`p00`…`p29`)에 `('p', names, 0).matches.length` → `20`
  - `command arg`: `('/msg no', ['Notch'], 1)` → `{start:5, length:2, matches:['Notch']}`
  - `apply`: `applyCompletion('안녕 ste', {start:3,length:3}, 'Steve')` → `'안녕 Steve'`; `applyCompletion('/s', {start:1,length:1}, 'spawn')` → `'/spawn'`; `applyCompletion('ab', {start:9,length:5}, 'X')` → `'abX'`; `applyCompletion('ab', {start:-3,length:1}, 'X')` → `'Xb'`
- [ ] **Step 2: 실행해 실패 확인** — `node tools/test-server/cloud/complete-test.mjs` → 모듈이 없어 실패
- [ ] **Step 3: `complete.js` 구현** — 단어 시작 = `text.lastIndexOf(' ') + 1`. 이름은 빈 값·중복 제거, `toLowerCase().startsWith`, 단어와 글자까지 같은 이름 제외, `localeCompare(…, undefined, {sensitivity:'base'})` 로 정렬, 20개.
- [ ] **Step 4: 실행해 통과 확인** — `RESULT complete n/n` (실패 0)
- [ ] **Step 5: 커밋** — `웹(3.0.1): 자동완성 판단 모듈 complete.js + node 시험`

### Task 2: 화면 연결 (저절로 추천·Tab·닉네임)

**Files:**
- Modify: `cloud/src/main/resources/web/chat.js` (`suggest`)
- Modify: `cloud/src/main/resources/web/main.js` (입력·Tab 처리)
- Modify: `tools/test-server/cloud/web-test.js` (자동완성 항목)

**Interfaces:**
- Consumes: Task 1 의 `playerCompletion`, `applyCompletion`, `MAX_CHIPS`
- Produces: `export async function suggest(mode: 'auto' | 'tab')` (chat.js)

- [ ] **Step 1: Playwright 항목 고치기** — 지금의 `명령어 자동완성`(Tab → 버튼) 자리를 아래로 바꾼다:
  - `명령어 추천이 저절로`: `fill('#input','/s')` → Tab 없이 `#suggest button` 이 `spawn,server`
  - `Tab = 첫 추천`: 이어서 `press Tab` → `#input` 값 `/spawn`, 버튼 숨김
  - `닉네임 저절로`: `fill('#input','안녕 ja')` → 버튼 `Jamsu_Kim` → 버튼 클릭 → 값 `안녕 Jamsu_Kim`
  - `한 글자는 저절로 안 뜸`: `fill('#input','안녕 n')` → 600ms 뒤 버튼 숨김, `press Tab` → 버튼 `Notch`
  - `명령어 인자에 닉네임`: `fill('#input','/tell no')` (시험 서버는 첫 단어만 추천) → 버튼 `Notch`
  - 끝에 `fill('#input','')`
- [ ] **Step 2: 시험 환경을 띄우고 실패 확인** — `web-test.js` 머리말대로 시험 MC 서버(`node tools/test-server/server.js 1.21.4 25570 stay`)와 클라우드 서버(18787, `-Djamsu.devLogin=true`, `premiumMode=open`, `allowPrivateTargets=true`)를 띄우고 `node tools/test-server/cloud/web-test.js <폴더>` → 새 항목 실패
- [ ] **Step 3: 구현**
  - `chat.js`: `suggest(mode)` — 요청 번호(`seq`)를 올리고 지금 글을 잡는다. `/` 로 시작하면 서버에 묻는다(`auto` 는 `api` 를 직접 부르고 오류를 삼킴, `tab` 은 `act`). 서버 추천이 비었고 글에 공백이 있으면 `playerCompletion(text, 이름들, auto ? 1 : 0)`. `/` 가 아니면 `playerCompletion(text, 이름들, auto ? 2 : 0)`. 답이 왔을 때 `seq`·입력값이 그대로일 때만 버튼을 그림(`MAX_CHIPS`), 버튼은 `applyCompletion`. 이름들 = 선택한 세션의 `players.players[].n`.
  - `main.js`: `input` 이벤트에서 버튼을 숨기고 250ms 타이머로 `suggest('auto')`(빈 글이면 묻지 않음). Tab: `ev.isComposing` 이면 그대로 두고, 버튼이 떠 있으면 첫 버튼 클릭, 아니면 `suggest('tab')`.
- [ ] **Step 4: 다시 실행해 통과 확인** — `web-test.js` 전 항목 통과, 콘솔 오류 0. `node tools/test-server/cloud/complete-test.mjs` 도 통과
- [ ] **Step 5: 커밋** — `웹(3.0.1): 명령어 추천 저절로 표시·Tab 적용·접속자 닉네임 자동완성`

### Task 3: 버전·워크플로·문서

**Files:**
- Modify: `cloud/version.properties` (`jamsucloud.version=3.0.1`)
- Modify: `.github/workflows/cloud.yml` (`actions/checkout@v7`, `actions/setup-java@v6`, `gradle/actions/setup-gradle@v6`, `actions/upload-artifact@v7`)
- Modify: `CLAUDE.md` (클라우드 v3 절에 자동완성 한 줄 + 시험 `complete-test.mjs`, "앱과 웹의 연동은 하지 않는다" → 2026-12-08 사용자가 다시 하기로 함)
- Modify: `docs/superpowers/specs/2026-12-05-web-version-design.md` (3절 '안 하는 것'의 앱 연동 줄을 같은 내용으로)

- [ ] **Step 1: 고치기** — 위 세 파일. 액션의 입력(`distribution: temurin`, `java-version: 17`, 업로드 `name`·`path`)은 그대로.
- [ ] **Step 2: 서버 빌드·서버 없는 시험** — `./gradlew -p tools/corebuild :harness:installDist :cloud:distZip` 후 `wire chatlimit sched linkcrypto linknet nodeunit members license webapi` 모두 n/n (웹 파일이 jar 에 들어가는지와 기존 시험이 그대로인지)
- [ ] **Step 3: 커밋** — `클라우드 v3.0.1: 버전, cloud.yml 액션 최신 주 버전, 문서`
- [ ] **Step 4: (사용자 승인 뒤) main 푸시** → `cloud.yml` 이 통과해 `cloud-2` 를 내는지, 경고(Node 20·setup-java v4)가 사라졌는지 확인. 앱 빌드(`build.yml`)가 돌지 않았는지 확인.
