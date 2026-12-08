# 웹 3단계 채팅 — 검색·1만 줄·채팅 기록 30일·차단·신고·줄 메뉴 (cloud 3.3.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹 채팅을 앱 수준으로: 채팅 검색(▲▼·개수), 브라우저가 서버마다 1만 줄, 서버에 채팅 기록 30일(날짜별 보기·내려받기), 회원 단위 차단(서버에서 거름)·신고(메일 창)·줄 메뉴, 누르는 채팅(S1)·비밀번호 명령어(S4) 규칙.

**Architecture:** 서버(Kotlin)는 엔진의 `ChatAuthor`·`CommandPrivacy` 를 그대로 쓴다(엔진은 안 바꿈): `addLine` 에서 차단한 사람의 채팅 줄을 버리고, 켠 서버의 줄을 새 `ChatLogs`(파일, 전용 스레드)에 적고, 보낸 채팅을 "나: …" 줄로 남긴다. 웹은 엔진 규칙 두 개(`ChatSearch`·`SearchHits`, `ChatAuthor`)를 JS 로 옮겨 같은 시험 예시로 맞추고(`search.js`·`author.js`), 화면은 `chat.js`(줄·검색 줄·1만 줄·읽던 자리), 새 모듈 `linemenu.js`·`report.js`·`blocks.js`·`chatlog.js`.

**Tech Stack:** Kotlin/JVM `com.sun.net.httpserver` 서버(`cloud/`), 빌드 도구 없는 ES 모듈 웹, 시험 = harness(서버 없이 `chatlog`·`nodeunit`·`webapi`), node 단위 시험(`chatsearch-test.mjs`·`author-test.mjs`), Playwright `web-test.js`·`web-touch-test.js`.

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — 7절 "3단계 — 채팅 (v3.3.0)", 9절(채팅 기록 30일·하루 10MB·회원 300MB, 신고는 메일 창), 부록 A(채팅 검색·채팅 기록·차단·신고·누르는 채팅 줄).

**사용자 결정 (exact quote):**
- 2026-12-08 밤: "그리고 3.6.0 설정까지 그냥 한번에 진행해봐. 이거 지금 보니까 변동사항이 많긴해도 용량이 그렇게 안커서 한번에 바꿔도 문제 없을것같은데?" → 릴리스를 물음에 "끝에 한 번만 릴리스 (추천)" (이 계획은 `main` 푸시·릴리스를 하지 않는다).
- 설계 9절(2026-12-05 승인 "그거 외에는 다 맞아"): "채팅 기록은 서버에 30일(사용자가 "서버 전용"이라고 한 뒤로 바꿈), 하루 10MB·회원 300MB 상한", "신고는 메일 창".

## Global Constraints

- 1단계 전역 제약 그대로: "하지 않는 것: 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 회원·노드별로 나누기, `data/` 를 암호화 없이 내보내기, 토큰·인증 코드·PKCE 값·비밀값을 로그에 찍기, 앱(`app/`)·엔진(`core/`) 동작 바꾸기." — `core/` 의 `ChatAuthor`·`CommandPrivacy`·`ChatText` 는 읽어서 쓰기만 한다. `Wire.API` 1·`LINK_VERSION` 2·`CloudEntry` 그대로(서버별 채팅 기록 켜기는 `CloudEntry` 밖).
- 서버 로그(`Log`)에 채팅 내용·차단한 닉네임을 찍지 않는다.
- 날짜는 한국 시간(`Asia/Seoul`) — 노트북 시간대와 상관없이.
- 웹은 빌드 도구·새 라이브러리 없음. 문구는 `t(ko, en)`·`data-t="ko|en"`. 서버가 만드는 글(“나: …”, 기록 파일의 안내)은 엔진 글처럼 한국어 하나.
- 개인정보처리방침을 고치면 `TERMS_VERSION`(Members.kt)을 올린다(방침 html 머리말 규칙) — 이 릴리스에서 한 번만(1 → 2).
- `cloud/version.properties` = `jamsucloud.version=3.3.0`.

## Rulings (계획에서 정한 것 — 틀리면 드는 값)

- **R1 채팅 기록은 서버마다 켜서 쓴다(기본 꺼짐)** — 이미 낸 개인정보처리방침 1판이 "채팅 기록 30일 (… 이용자가 켠 서버에 한해, 30일 뒤 지움)" 이라고 약속했다. 켜고 끄기는 💾 창의 스위치(`POST servers/{id}/chatlogs {on}`), 저장은 `ServerFile.chatLog`(서버 id 모음). 끄면 새 줄을 안 적을 뿐 있던 파일은 30일까지 두고, [이 서버 기록 모두 지우기]를 따로 둔다. 틀리면: 기본값 한 줄 + 방침 문구.
- **R2 기록 파일** — `data/chatlogs/<회원 id>/<서버 id>/<yyyy-MM-dd>.txt`(한국 날짜). 한 줄 = 앱 `ChatLog.format` 과 같음: `[HH:mm:ss] ` + (안내 `* ` / 오류 `! ` / 채팅은 없음) + 글(줄바꿈 → 빈칸). 하루 파일 10MB(10×1024×1024 바이트): 넘게 되는 줄 대신 `! 하루 10MB 를 넘어 오늘 기록은 여기서 멈춥니다` 한 줄을 적고 그날은 그만. 30일 = 오늘을 넣어 30개 날짜, 그보다 오래된 파일은 지움. 회원 합계 300MB 를 넘으면 그 회원의 가장 오래된 날짜 파일부터(오늘 파일까지 포함해 엄격히). 정리는 켤 때와 그 뒤 1시간마다(설계의 "하루 한 번"보다 자주 — 300MB 를 1시간 안에 지키려고). 쓰기는 모아서 1초마다(전용 스레드 하나). 틀리면: 상수 몇 개.
- **R3 지우는 때** — 서버 삭제(`deleteEntry`, 기간 끝 7일 정리 `wipeServers` 도 이것을 부름) = 그 서버의 기록, 탈퇴·사라진 회원(`dropMember`) = 회원의 기록 전부. 지울 때 아직 안 적은 그 서버·회원의 줄은 버린다(지운 뒤 파일이 다시 생기지 않게, 같은 잠금 안에서).
- **R4 차단 목록** — 회원 단위, `ServerFile.blocks`(`servers/<회원>.json` 의 `"blocks": [{name, uuid, at}]`). 이름 = 앞뒤 빈칸을 뺀 1~32자, 제어 글자 없음, 대소문자 무시로 하나만. 회원당 500개. 탈퇴 때 지움(서버 목록 파일째), 기간 끝 7일 정리(`wipeServers` = 서버 항목만 지움)에서는 남김. REST: `GET blocks` → `{blocks: [{name, uuid}]}`, `POST blocks {name, uuid?}`, `POST blocks/remove {name}`(없는 이름도 ok). 바뀌면 그 회원의 모든 화면에 SSE `blocks {blocks}`, `hello` 에도 `blocks`.
- **R5 거르는 자리** — `addLine`: 채팅 줄(`Kind.CHAT`)이고 차단한 이름 가운데 하나라도 `ChatAuthor.isFrom(plain, 이름)` 이면 버퍼·전송·기록을 모두 하지 않는다. 안내·오류 줄은 거르지 않는다(앱 `BlockList.blocks` 와 같음). 차단이 바뀌면 각 서버의 1,500줄 버퍼에서도 그 줄을 뺀다 → 버퍼 항목은 `BufLine(seq, json, chat: String?)`(채팅 줄의 글).
- **R6 "나: …" 줄** — 보내기에 성공하면 서버가 안내 줄 `나: ` + `CommandPrivacy.mask(보낸 글)` 을 더한다(앱 `ChatPanel.send` 와 같음 — 그 회원의 모든 화면과 채팅 기록에 같은 줄). `POST servers/{id}/chat` 의 답에 `sensitive`(= `CommandPrivacy.isSensitive`) → 웹은 `true` 면 입력 기록(↑)에 넣지 않는다. 서버에 보내는 글은 그대로.
- **R7 검색 — 만들지 않음 (2026-12-08 사용자 결정: "근데 웹 채팅검색은 CTRL + F로도 되는거 아니야? 그러면 만들 필요 없을것같은데?" → 물음에 "검색 칸 빼기 (추천)"). 찾기는 브라우저의 Ctrl+F(폰은 브라우저 메뉴의 페이지에서 찾기). Task 3 은 search.js·검색 줄·검색 시험 없이 1만 줄·읽던 자리·S1·S4 만. 아래는 원래 계획(기록용):** `search.js` = 엔진 `ChatSearch`(normalize·find·within·label)·`SearchHits` 를 그대로 옮김(자리는 `[시작, 끝)` 배열, 대소문자 비교는 글자마다 — 원래 글의 자리가 바뀌지 않게). 채팅 칸 맨 위 줄 [🔍][💾](오른쪽), 🔍 → 검색 줄 [입력][개수][▲ 더 예전][▼ 더 최근][✕]. 치면 0.15초 뒤 찾고 가장 최근 찾은 줄로, Enter = ▲, Shift+Enter = ▼, Esc·✕ = 닫고 맨 아래로. 찾은 줄은 채팅 칸 위에서 1/3 자리로, 찾은 글자 `mark.hit`, 고른 줄 `.line.cur`. 열려 있는 동안 새 줄을 따라 내려가지 않는다. 브라우저의 Ctrl+F 는 가로채지 않는다.
- **R8 1만 줄과 읽던 자리** — 웹 `MAX_LINES = 10000`(서버 버퍼 1,500 그대로). 줄을 지울 때(1만 줄 넘음·차단·숨기기) 맨 아래에 있지 않으면 보던 줄이 제자리에: `#chat` 에 `overflow-anchor: none` + 지우기 전후 기준 줄(화면 맨 위에 걸친 줄, 지워지면 그 다음 남은 줄)의 위치 차이만큼 `scrollTop` 보정 (앱 `ReadingAnchor` 계산은 옮기지 않음 — 웹은 DOM 위치로 바로 잴 수 있다). SSE 가 다시 붙어 `hello` 가 와도 고른 서버가 그대로면 채팅 목록을 다시 만들지 않는다(지금은 다시 그리고 맨 아래로 감). 화면 모양이 바뀔 때(760px 경계)도 맨 아래로 보내지 않는다 — 맨 아래에 있었으면 맨 아래, 아니면 보던 줄 (3.2.0 검토에서 미룬 것).
- **R9 쓴 사람** — `author.js` = 엔진 `ChatAuthor`(area·isFrom·namesIn)를 그대로 옮김(시험 = `harness blockmatch` 의 예시 26+2). 쓰는 곳: 줄 메뉴의 "쓴 사람"(= 접속자 이름 가운데 이 줄을 쓴 것으로 보이는 사람, 이 서버에서 쓰는 내 계정 이름은 뺌 — 앱 `senders`), `blocks` 소식을 받은 화면이 이미 받은 줄을 지울 때(서버 버퍼 1,500 밖의 줄도). 두 벌이 되는 값: 규칙을 바꾸면 Kotlin·JS 를 같이 고치고 같은 예시로 시험.
- **R10 줄 메뉴** — 컴퓨터 = 줄 오른쪽 클릭, 터치 = 0.5초 길게 누르기(10px 넘게 움직이면 취소, 메뉴를 띄운 뒤의 click 은 무시). 채팅 줄: [복사][이 채팅 신고][이 채팅 숨기기][쓴 사람 차단], 안내·오류 줄: [복사][이 채팅 숨기기]. 숨기기 = 이 화면에서만(새로고침하면 서버가 다시 보내는 1,500줄에 있으면 다시 보임 — 앱의 숨기기도 화면 목록에서만). 쓴 사람 차단: 1명 = 확인, 여럿 = 고르기, 없음 = 닉네임 입력(앱과 같음).
- **R11 신고** — 앱 `Reports.show` 와 같은 창(사유 4개·설명·이름을 알면 "이 사용자도 차단" 기본 켜짐·안내 두 줄). [신고 보내기] = `mailto:` 를 연다: 주소 = `GET site` 의 `business.email`, 비었으면 `jamsucraft@naver.com`; 제목 `[잠수크래프트 신고] ` + (이름 또는 줄 앞 40자); 본문 = 앱 `Reports.body` 순서(신고 대상 닉네임·UUID(접속자 목록의 `u`)·서버(주소)·사유·설명·채팅 내용(1,000자까지)·시각(한국 시간 `yyyy-MM-dd HH:mm +0900`)·`웹 버전: v<버전>`). 브라우저는 메일 앱이 열렸는지 알 수 없어서, 열고 나면 늘 "메일 창이 열리지 않았으면 [복사] 해서 <주소> 로 보내 주세요" 창.
- **R12 차단을 거는 곳·푸는 곳** — 줄 메뉴, 접속자 줄(내 줄 빼고 [차단]·[신고], 이미 차단했으면 [해제]), 계정 창의 "차단한 사용자" 목록([해제]). 접속자 칸은 버튼이 생기므로 인벤토리처럼 바뀐 것이 있을 때만 다시 그린다(고른 서버·언어·테마·접속자 목록·차단 목록 — 3.2.0 검토가 미룬 것).
- **R13 누르는 채팅(S1)** — `RUN_COMMAND` 값(앞뒤 빈칸 뺀 것)이 `/` 로 시작하면 지금처럼 확인 뒤 보내기, 아니면 보내지 않고 입력칸에 넣는다(엔진 `ClickRules.commandToRun` 과 같은 판단, 1.21.5+ 의 슬래시 없는 명령은 엔진이 읽을 때 `/` 를 붙여 온다).
- **R14 접속자 순서** — 엔진이 이미 정렬해 보낸다(순서 값 큰 것 → 관전자는 뒤 → 이름). 클라우드의 500명 자르기는 다시 정렬하지 않고 앞에서 500명, 웹은 받은 순서 그대로(지금은 둘 다 순서 값 작은 것부터 = 앱과 반대). 웹 화면의 순서는 시험 장면이 순서 값을 보내지 못해(시험 서버 자료의 1.21.4 깃발 순서가 의심스러움) 서버 쪽만 시험한다.
- **R15 개인정보처리방침 2판** — 채팅 기록(켠 서버만·30일·비밀번호 명령어 가림·하루 10MB·회원 300MB·서버 삭제·탈퇴·기간 끝 7일에 지움), 차단 목록(탈퇴 때 지움), 신고는 이용자의 메일로 보내 서비스가 따로 모으지 않음을 적고 `TERMS_VERSION` 2(다음 접속 때 모두 다시 동의). 이 릴리스(3.6.0)까지 방침을 더 고쳐도 다시 올리지 않는다. 시행일은 릴리스하는 날로 맞춘다(릴리스 단계에서).

## Review Focus

1. 바쁜 서버(초당 수십 줄)에서 검색 줄을 열고 위로 올려 읽는 동안 → 보던 줄이 움직이지 않고 개수만 늘며, 1만 줄을 넘어 앞에서 빠진 찾은 줄은 개수에서 빠짐 (Task 3 시험).
2. 한국 시간 자정을 넘으며 기록 → 다음 날 파일로, 노트북 시간대가 한국이 아니어도 한국 날짜, 30일 정리가 오늘·어제 파일을 지우지 않음 (Task 1 시험).
3. 기록 중에 서버 삭제·탈퇴·기간 끝 정리 → 지운 뒤 밀린 줄이 파일을 다시 만들지 않고, 다른 서버·회원의 기록은 그대로 (Task 1·2 시험).
4. 이상한 줄과 이름: 줄바꿈·제어 글자·아주 긴 줄, `.`·`*`·`(` 가 든 닉네임, 흔한 낱말 닉네임 → 오류 없이 파일은 한 줄씩, 차단은 앱과 같은 규칙(알고 둔 한계 그대로) (Task 1·2·4 시험).
5. 실시간 연결이 다시 붙음(와이파이 끊김) / 새로고침 → 다시 붙으면 1만 줄·검색·읽던 자리 그대로, 새로고침이면 서버의 1,500줄부터(차단한 사람 줄 없음) (Task 3·4 시험).

---

### Task 1: 채팅 기록 저장소 (`ChatLogs`)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/ChatLogs.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/ChatLogTests.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (모드 `chatlog`), `.github/workflows/cloud.yml` (시험 목록에 `chatlog`)

**Interfaces:**
- Produces:
  - `class ChatLogs(root: File, zone: ZoneId = SEOUL, dayCap: Long = DAY_CAP, memberCap: Long = MEMBER_CAP, keepDays: Int = KEEP_DAYS)`
  - `fun append(memberId: String, serverId: String, timeMs: Long, kind: LogLine.Kind, plain: String)` — 모아 두기만(잘못된 id 는 무시: 둘 다 `^[A-Za-z0-9_-]{1,64}$`)
  - `fun flush()` · `fun sweep(nowMs: Long)` · `fun start()`(전용 데몬 스레드: 1초마다 flush, 켤 때와 1시간마다 sweep) · `fun close()`(멈추고 flush)
  - `fun days(memberId: String, serverId: String): List<ChatLogDay>`(최근 날짜부터) · `data class ChatLogDay(val date: String, val bytes: Long)`
  - `fun read(memberId: String, serverId: String, date: String): String?`(밀린 줄까지, 없거나 잘못된 날짜면 null)
  - `fun deleteServer(memberId: String, serverId: String)` · `fun deleteMember(memberId: String)`
  - companion: `KEEP_DAYS = 30`, `DAY_CAP = 10L * 1024 * 1024`, `MEMBER_CAP = 300L * 1024 * 1024`, `SEOUL = ZoneId.of("Asia/Seoul")`, `DATE_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")`, `STOP_NOTE = "하루 10MB 를 넘어 오늘 기록은 여기서 멈춥니다"`
  - 모든 공개 함수는 잠금 하나 안에서(쓰기·지우기·정리가 서로 끼어들지 않게).

- [ ] **Step 1: 실패하는 시험** — `ChatLogTests.kt` 의 `chatLogTest()`(임시 폴더, 시각은 고정 값). 항목:
  - "한 줄 형식": 2026-12-08 14:32:05 KST 의 CHAT `<Steve> 안녕` → `m1/s1/2026-12-08.txt` = `[14:32:05] <Steve> 안녕\n`
  - "안내는 * , 오류는 !": SYSTEM `나: hi` → `[…] * 나: hi`, ERROR `끊김` → `[…] ! 끊김`
  - "줄바꿈은 빈칸": `a\nb\rc` → `a b c`
  - "날짜는 한국 시간": 2026-12-08T15:00:00Z → `2026-12-09.txt` (JVM 기본 시간대를 UTC 로 둔 채 확인)
  - "하루 상한": `dayCap = 200` 으로 60바이트 줄을 5번 → 파일 마지막 줄이 `[…] ! 하루 10MB 를 넘어 오늘 기록은 여기서 멈춥니다`, 그 뒤 같은 날 줄은 늘지 않음, 다음 날 파일은 새로 씀
  - "기본 상한 값": `DAY_CAP == 10485760`, `MEMBER_CAP == 314572800`, `KEEP_DAYS == 30`
  - "30일": 오늘·29일 전 파일은 남고 30일 전 파일은 `sweep` 이 지움
  - "회원 상한": `memberCap = 300`, 서버 둘에 날짜가 다른 파일 넷(각 100바이트) → 가장 오래된 날짜 파일부터 지워 300 이하, 다른 회원 파일은 그대로
  - "날짜 목록": `days` = 최근 날짜부터 + 바이트 수
  - "읽기는 밀린 줄까지": `append` 뒤 `flush` 없이 `read` 에 그 줄이 있음 / 없는 날짜·`../x`·`2026-1-1` = null
  - "잘못된 id 는 무시": `append(m1, "../evil", …)` 뒤 `flush` → `root` 밖·안 어디에도 파일 없음
  - "서버 지우기": `append` → `deleteServer` → `flush` → 그 서버 폴더 없음(밀린 줄이 다시 만들지 않음), 같은 회원의 다른 서버는 그대로
  - "회원 지우기": `deleteMember(m1)` → `m1` 폴더 없음, `m2` 그대로
  - "빈 폴더 정리": 정리로 파일이 모두 지워진 서버·회원 폴더는 남지 않음
- [ ] **Step 2: 실행해서 실패 확인** — `./gradlew -q -p tools/corebuild :harness:installDist` → 컴파일 실패(ChatLogs 없음)가 실패 확인. Expected: `ChatLogs` unresolved.
- [ ] **Step 3: 구현** — R2·R3. 쓰기는 파일마다 모아서 `Files.write(…, CREATE, APPEND)`, 하루 상한은 쓰기 전 `Files.size` 로.
- [ ] **Step 4: 통과 확인** — `harness chatlog` (+ `harness webapi`·`nodeunit` 그대로). Expected: `RESULT chatlog N/N`.
- [ ] **Step 5: 커밋** — `클라우드(3.3.0): 채팅 기록 저장소 — 회원·서버·날짜별 파일, 30일·하루 10MB·회원 300MB, 지우면 밀린 줄도 버림`

### Task 2: 서버 — 차단·채팅 기록 REST·거르기·"나: …" 줄·접속자 순서

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt` (`ServerFile.chatLog`·`blocks`, `BlockRec`, 읽기·쓰기), `Sessions.kt` (`SessionBox.chatLog`·`BufLine`, `MemberHub.blocked`, `addLine`·`chat`·`deleteEntry`·`dropMember`·`playersJson`·`helloJson`, 새 함수), `Http.kt` (경로·`ROUTE_WORDS`), `CloudApp.kt` (`ChatLogs` 만들기·`start`·`close`)
- Test: `tools/corebuild/harness/src/main/kotlin/CloudNodeUnitTest.kt`, `WebApiTest.kt`

**Interfaces:**
- Consumes: Task 1 `ChatLogs`.
- Produces:
  - `data class BlockRec(val name: String, val uuid: String?, val at: Long)`, `const val MAX_BLOCKS = 500`, `const val MAX_BLOCK_NAME = 32`
  - `SessionManager`: 생성자에 `chatLogs: ChatLogs`; `fun blocks(memberId: String): List<BlockRec>`; `fun addBlock(memberId: String, name: String, uuid: String?): String?`(거절 코드 `"bad_name"`·`"limit"`, 성공 null); `fun removeBlock(memberId: String, name: String)`; `fun chatLogOn(memberId: String, id: String): Boolean?`(서버 없음 null); `fun setChatLog(memberId: String, id: String, on: Boolean): Boolean`(서버 없음 false)
  - REST: `GET blocks` → `{blocks: [{name, uuid}]}` · `POST blocks {name, uuid?}` → `{ok, blocks}`(400 `bad_name`, 409 `limit`) · `POST blocks/remove {name}` → `{ok, blocks}` · `GET servers/{id}/chatlogs` → `{on, days: [{date, bytes}]}` · `POST servers/{id}/chatlogs {on}` → `{ok, on}` · `DELETE servers/{id}/chatlogs` → `{ok}` · `GET servers/{id}/chatlogs/{date}` → `{date, text}`(잘못된 날짜 400 `bad_request`, 없는 날짜·서버 404 `not_found`) · `POST servers/{id}/chat` 의 답에 `sensitive`
  - SSE: `blocks {blocks}`(차단이 바뀌면 그 회원의 모든 화면), `hello` 에 `blocks`
  - 웹이 쓰는 JSON 키: `blocks[].name`·`blocks[].uuid`, `on`, `days[].date`·`days[].bytes`, `text`, `sensitive`

- [ ] **Step 1: 실패하는 시험** —
  `CloudNodeUnitTest.kt` (가짜 실행기 `FakeRunner`, 채팅 기록은 임시 폴더):
  - "차단한 사람의 채팅 줄은 보내지도 남기지도 않음": `addBlock(m, "Steve")` 뒤 가짜 실행기가 CHAT `<Steve> 안녕`·`<Alex> 안녕` → 구독자가 받은 줄·버퍼·기록(켠 서버) 모두 Alex 줄 하나
  - "안내 줄은 거르지 않음": SYSTEM `Steve 님이 접속했습니다` 는 그대로
  - "차단하면 버퍼에서도 빠지고 blocks 소식": Steve 줄을 받아 둔 뒤 차단 → 버퍼에 없음, 구독자가 `blocks` 를 받음(`blocks[0].name == "Steve"`)
  - "대소문자 무시로 하나만, 500개 한도, 잘못된 이름": `steve` 다시 → 1개; `""`·`"  "`·33자·제어 글자 → `"bad_name"`; 501번째 → `"limit"`; `removeBlock(m, "STEVE")` → 0개
  - "채팅 기록은 켠 서버만": 끈 서버의 줄은 기록 없음, `setChatLog(m, id, true)` 뒤 줄은 기록됨
  - "보낸 채팅은 '나: …' 줄로, 비밀번호는 가려서": `chat(m, id, "/login secret pw")` → 버퍼·기록에 SYSTEM `나: /login ****`(`secret` 이 어디에도 없음), `chat(m, id, "hello")` → `나: hello`, 보내기 실패(접속 중 아님)면 줄 없음
  - "접속자 500명 자르기는 엔진 순서 그대로": 순서 값 600→1 로 정렬된 600명 → 스냅샷의 `players` 500명, 첫 `o == 600`, 마지막 `o == 101`
  - "서버를 지우면 그 서버의 기록, 회원이 사라지면 회원의 기록": `deleteEntry` → `chatLogs.days(m, id)` 비어 있음, `dropMember` → 회원 폴더 없음
  - "hello 에 blocks": 구독하면 첫 `hello` 의 `blocks` 가 차단 목록
  - "다시 켜도 차단·기록 켜기 그대로": 같은 데이터 폴더로 `DataStore`·`SessionManager` 를 다시 만들면 `blocks`·`chatLogOn` 이 같음
  `WebApiTest.kt` (REST):
  - `GET blocks` 빈 목록 → `POST blocks {name:"Steve"}` → `{blocks:[{name:"Steve"}]}` → `POST blocks {name:"steve"}` 그대로 1개 → `POST blocks {name:""}` 400 `bad_name` → `POST blocks/remove {name:"STEVE"}` 빈 목록 → 없는 이름 remove 도 200
  - `GET servers/{id}/chatlogs` → `{on:false, days:[]}` → `POST … {on:true}` → `{on:true}` → (가짜 실행기로 접속 중) `POST chat {text:"hello"}` → `GET chatlogs` 에 오늘 날짜 → `GET chatlogs/<오늘>` 의 `text` 에 `* 나: hello` → `GET chatlogs/2026-13-99`(모양은 맞음) 404 · `GET chatlogs/..%2Fx` 400 → `DELETE chatlogs` → `days:[]` → 없는 서버 404
  - `POST chat {text:"/login a b"}` → `sensitive:true`, `{text:"hi"}` → `sensitive:false`
  - `routeForLog("/api/servers/x/chatlogs/2026-12-08") == "/api/servers/{…}/chatlogs/{…}"`, `routeForLog("/api/blocks/remove") == "/api/blocks/remove"`
- [ ] **Step 2: 실행해서 실패 확인** — `harness nodeunit`, `harness webapi`. Expected: 새 항목 실패(또는 컴파일 실패).
- [ ] **Step 3: 구현** — R1·R3·R4·R5·R6·R14. 서버 파일의 `"chatLog"`(있는 서버 id 만)·`"blocks"`(500개·32자 넘는 것은 읽을 때 버림). 요청 한도: `blocks` 쓰기 60회/분, `chatlogs` 120회/분(회원별).
- [ ] **Step 4: 통과 확인** — CI 9종 + `chatlog`: `for m in wire chatlimit sched linkcrypto linknet nodeunit members license webapi chatlog; do harness $m | grep RESULT; done`. Expected: 모두 `N/N`.
- [ ] **Step 5: 커밋** — `클라우드(3.3.0): 서버 쪽 차단(회원 단위)·채팅 기록 켜기와 보기·'나: …' 줄(비밀번호 가림)·접속자 500명은 엔진 순서대로`

### Task 3: 웹 — 검색·1만 줄·읽던 자리·누르는 채팅(S1)·입력 기록(S4)

**Files:**
- Create: `cloud/src/main/resources/web/search.js`, `tools/test-server/cloud/chatsearch-test.mjs`
- Modify: `cloud/src/main/resources/web/chat.js`, `session.js`(`renderSession`·`hello`), `index.html`(채팅 칸 위 줄·검색 줄), `style.css`, `tools/test-server/server.js`(`stay` 장면의 채팅 명령), `tools/test-server/cloud/web-test.js`
- Test: `chatsearch-test.mjs`, `web-test.js`

**Interfaces:**
- Consumes: Task 2 `sensitive`, "나: …" 줄.
- Produces:
  - `search.js`: `normalize(input) → string|null`, `find(text, query) → [[s, e], …]`, `within(occ, pieceStart, pieceLength) → [[s, e], …]`, `label(query, position, count) → string`, `class SearchHits { constructor(textOf); query; position; count; current; canOlder; canNewer; search(input, items); clear(); appended(item); dropped(items); refill(items); older(); newer() }`
  - `chat.js`: `MAX_LINES = 10000`, `lineText(d) → string`(줄의 글, 시간 빼고 — `ui.plain(d.spans)`), `removeLines(sid, pred)`(가운데 줄 지우기 + 읽던 자리 + 검색 다시 채우기 — Task 4 가 씀), `searchOpen() → boolean`
  - 시험 서버 `stay` 장면의 채팅 명령: `flood N`(N ≤ 5000, 줄 `물고기 1`…`물고기 N`, 50ms 에 100줄씩 — 한꺼번에 보내면 클라우드의 실시간 연결 대기열(4,000개)이 넘쳐 연결이 끊기고 줄이 빠진다), `say 이름 글`(줄 `<이름> 글`), `click2`(줄 `[실행]`(run_command `/tpaccept`)·`[넣기]`(run_command `hello there`))

- [ ] **Step 1: 실패하는 시험** —
  `chatsearch-test.mjs` = `harness chatsearch` 의 `ChatSearch`·`SearchHits` 예시를 그대로(Kotlin 의 `a..b` = JS `[a, b+1]`, ReadingAnchor 예시는 뺌): normalize 4 · find 5 · within 5 · label 5(영어 `No results` 포함) · SearchHits 19 · "1만 줄에서 광산 찾기가 100ms 안"·"흔한 글자 찾기가 100ms 안". 마지막 줄 `RESULT chatsearch n/n`.
  `web-test.js` (데스크톱, `stay` 장면):
  - "보낸 채팅은 '나: …' 줄": `안녕하세요` → 줄 `나: 안녕하세요`
  - "비밀번호 명령어는 가려 보이고 입력 기록에 안 남음": `/login secret123` → 줄 `나: /login ****`, `secret123` 이 채팅 칸 어디에도 없음, 입력칸에서 ↑ → 값이 `/login secret123` 이 아님
  - "검색": `flood 30` → 🔍 → `고기 2` 입력 → 개수 `11/11`(물고기 2·20~29), 고른 줄 `.line.cur` 의 `mark.hit` 글자 `고기 2`, 그 줄의 위가 채팅 칸 높이의 1/3 ± 24px; ▲ → `10/11`; ▼ → `11/11`; `없는말` → `없음`
  - "검색 중에는 새 줄을 따라가지 않음": `고기 2` 의 오래된 줄로 간 뒤 `flood 5` → `scrollTop` 그대로
  - "닫으면 강조가 사라지고 맨 아래": ✕ → `mark.hit` 0개, 맨 아래; 다시 열어 Esc 로도 닫힘
  - "1,500줄 넘게 남김·1만 줄까지": `flood 5000` 두 번 + `flood 100` → `#chat .line` 이 정확히 10000개, 맨 끝이 `물고기 100`
  - "1만 줄이 차서 앞이 빠져도 보던 줄은 제자리": 가운데로 올려 둔 뒤 `flood 200` → 화면 맨 위에 걸친 줄의 위치가 ±2px
  - "다시 연결돼도 채팅을 다시 그리지 않음": 검색을 연 채 `context.setOffline(true)` → 3초 → `false` → 다시 연결된 뒤 검색 줄·개수·`scrollTop` 그대로
  - "누르는 채팅: 슬래시 없는 명령은 입력칸으로": `click2` → [넣기] → 확인 창 없이 입력칸 `hello there`; [실행] → 확인 창에 `/tpaccept`
- [ ] **Step 2: 실행해서 실패 확인** — `node tools/test-server/cloud/chatsearch-test.mjs`(모듈 없음), 시험 서버(`server.js` 를 고쳤으니 다시 띄움)·클라우드 서버를 띄우고 `node web-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R6(웹 쪽)·R7·R8·R13. 줄 그리기는 `lineNode(d)` 하나(찾은 글자 칠하기는 `within` 으로 조각마다), 검색어가 바뀌면 전에 찾은 줄과 새로 찾은 줄만 다시 그림.
- [ ] **Step 4: 통과 확인** — `chatsearch-test.mjs`, `complete-test.mjs`, 브라우저 시험 넷(`web-test.js`·`web-touch-test.js`·`web-admin-test.js`·`web-login-test.js` — 3.2.0 검토: 웹 단계마다 넷 다). Expected: 모두 `n/n`.
- [ ] **Step 5: 커밋** — `웹(3.3.0): 채팅 검색(▲▼·개수)·브라우저 1만 줄·읽던 자리 고정·다시 연결돼도 그대로, 누르는 채팅과 비밀번호 명령어 규칙`

### Task 4: 웹 — 줄 메뉴·쓴 사람 차단·신고·접속자 줄·계정 창

**Files:**
- Create: `cloud/src/main/resources/web/author.js`, `linemenu.js`, `report.js`, `blocks.js`, `tools/test-server/cloud/author-test.mjs`
- Modify: `chat.js`(줄 메뉴 걸기), `session.js`(`hello`·`blocks` 소식, `renderPlayers` 순서·버튼), `account.js`(차단한 사용자), `state.js`(`blocks: []`), `style.css`, `web-test.js`, `web-touch-test.js`

**Interfaces:**
- Consumes: Task 2 REST·SSE `blocks`, Task 3 `removeLines(sid, pred)`·`lineText(d)`.
- Produces:
  - `author.js`: `area(plain)`, `isFrom(plain, name)`, `namesIn(plain, candidates)`
  - `blocks.js`: `applyBlocks(list)`(state.blocks 를 바꾸고 모든 서버의 받은 줄에서 차단한 사람 줄을 지움·접속자 다시 그림), `isBlocked(name)`, `confirmBlock(name, uuid)`, `unblock(name)`
  - `report.js`: `openReport({ sid, name, uuid, line })`, `reportBody({ server, name, uuid, reason, details, line, version, timeMs }) → string`
  - `linemenu.js`: `wireLineMenu(box)`(오른쪽 클릭·길게 누르기), `senders(sid, d) → [{name, uuid}]`

- [ ] **Step 1: 실패하는 시험** —
  `author-test.mjs` = `harness blockmatch` 의 26가지 줄과 `namesIn` 둘을 그대로. 마지막 줄 `RESULT author n/n`.
  `web-test.js` (`stay` 장면의 접속자는 `Notch`·`Jamsu_Kim`):
  - "줄 메뉴": `say Notch 안녕` → 그 줄을 오른쪽 클릭 → 메뉴 글자 [복사][이 채팅 신고][이 채팅 숨기기][쓴 사람 차단]; `나: …` 줄은 [복사][이 채팅 숨기기]만
  - "숨기기는 그 줄만": 숨기기 → 그 줄이 사라지고 다른 줄은 그대로
  - "신고 메일": 신고 → 사유 4개, "이 사용자도 차단" 켜짐 → 끄고 [신고 보내기] → 잡아 둔 `mailto:` 주소가 `mailto:jamsucraft@naver.com?subject=` 로 시작, 제목에 `[잠수크래프트 신고] Notch`, 본문에 `신고 대상 닉네임: Notch`·`UUID: 069a79f4-44e9-4726-a5be-fca90e38aaf5`·`채팅 내용: <Notch> 안녕`·`웹 버전: v` → "메일 창이 열리지 않았으면" 창과 [복사] (주소를 잡는 법: `addInitScript` 로 `mailto:` 를 여는 함수를 가로챔)
  - "쓴 사람 차단": `say Notch 또` → 메뉴 → 쓴 사람 차단 → 확인 → Notch 줄 모두 사라짐, `say Notch 또또` → 줄이 안 생김(서버가 거름), 접속자 줄 Notch 에 [해제]
  - "계정 창에서 해제": 계정 창 "차단한 사용자" 에 Notch → [해제] → `say Notch 다시` 가 보임
  - "쓴 사람을 못 찾으면 닉네임 입력": `say Ghost 하이`(접속자에 없음) → 쓴 사람 차단 → 닉네임 입력 창 → `Ghost` 차단 → `say Ghost 하이2` 안 보임
  - "접속자 줄의 차단·신고": 내 줄을 뺀 줄마다 [차단]·[신고]
  - "새로고침하면 차단한 사람 줄 없음": 차단 뒤 새로고침 → 서버가 다시 보낸 줄에 그 사람 줄 없음
  `web-touch-test.js` (폰):
  - "길게 누르면 줄 메뉴, 짧게 누르면 안 뜸": 0.6초 누르기 → 메뉴, 짧은 탭 → 메뉴 없음
- [ ] **Step 2: 실행해서 실패 확인** — `node tools/test-server/cloud/author-test.mjs`, `node web-test.js <ws> 25572`, `node web-touch-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R9·R10·R11·R12·R14(웹: 정렬을 뺌). 내 이름 = 이 서버의 `s.account` 에 해당하는 `state.accounts` 의 `name`.
- [ ] **Step 4: 통과 확인** — `author-test.mjs`, `chatsearch-test.mjs`, `complete-test.mjs`, 브라우저 시험 넷. Expected: 모두 `n/n`.
- [ ] **Step 5: 커밋** — `웹(3.3.0): 줄 메뉴(복사·신고·숨기기·쓴 사람 차단), 신고 메일 창, 접속자 줄과 계정 창의 차단·해제`

### Task 5: 웹 — 채팅 기록 창(💾)

**Files:**
- Create: `cloud/src/main/resources/web/chatlog.js`
- Modify: `chat.js`(💾 버튼), `style.css`, `web-test.js`

**Interfaces:**
- Consumes: Task 2 `GET/POST/DELETE servers/{id}/chatlogs`, `GET servers/{id}/chatlogs/{date}`.
- Produces: `openChatLog(sid)`.

- [ ] **Step 1: 실패하는 시험** — `web-test.js`:
  - "처음에는 꺼져 있음": 💾 → 스위치 꺼짐 + 안내 `켜면 이 서버의 채팅을 서버에 30일 동안 저장합니다`
  - "켜면 적히고 날짜별로 보임": 켬 → `기록 시험` 보냄 → 💾 → 오늘 날짜(한국) 줄 → 누르면 보기 칸에 `* 나: 기록 시험`
  - "내려받기": [.txt 내려받기] → 받은 파일 이름 `jamsucraft-<서버 이름>-<날짜>.txt`, 내용 첫 줄 `잠수크래프트 채팅 기록 · <서버 이름>`, `나: 기록 시험` 포함
  - "모두 지우기": 확인 → 날짜 목록 비어 있음
  - "끄면 안 적힘": 끔 → `안 적힘` 보냄 → 날짜 목록 그대로 비어 있음
- [ ] **Step 2: 실행해서 실패 확인** — `node web-test.js <ws> 25572`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현** — R1·R2(보기). 보기 칸은 앞 2MB 까지만(넘으면 "전체는 내려받기로" 안내), 내려받기는 머리 세 줄(`잠수크래프트 채팅 기록 · <서버 이름>`·`날짜: <날짜>`·`(* = 안내, ! = 오류)`) + 빈 줄 + 파일 전체, `Blob` + `a[download]`.
- [ ] **Step 4: 통과 확인** — 브라우저 시험 넷. Expected: 모두 `n/n`.
- [ ] **Step 5: 커밋** — `웹(3.3.0): 채팅 기록 창 — 서버마다 켜고 끄기, 날짜별 보기·.txt 내려받기·모두 지우기`

### Task 6: 개인정보처리방침 2판 · 문서 · 버전 3.3.0 · 확인

**Files:**
- Modify: `cloud/src/main/resources/web/privacy-ko.html`·`privacy-en.html`, `cloud/src/main/kotlin/kr/jamsuham/cloud/Members.kt`(`TERMS_VERSION = 2`), `cloud/version.properties`, `CLAUDE.md`(3.3.0 줄), `docs/CLOUD.md`(채팅 기록 폴더·크기·백업에 들어감, 차단, 3.2.0 검토의 웅크리기·문 줄 "이동 탭" → 넓은 화면은 오른쪽 칸), 설계 7절 3단계(한 줄: 계획·결정 문서 위치)
- Create: `docs/superpowers/plans/2026-12-08-web-phase3-chat-decisions.md`

- [ ] **Step 1: 실패하는 시험** — `WebApiTest.kt`: "약관 버전 2" — `GET info` 의 `termsVersion == 2`, 버전 1 로 동의하면 `terms_outdated`. `web-test.js` 의 로그인 동의 흐름은 그대로 통과해야 함.
- [ ] **Step 2: 실행해서 실패 확인** — `harness webapi`. Expected: 새 항목 실패.
- [ ] **Step 3: 고치기** — R15. 방침 1번(모으는 것)·2번(보관 기간)·5번(지우는 방법)에 채팅 기록·차단 목록, 신고는 이용자의 메일로(서비스가 모으지 않음). 영어판도 같게. `버전 2`(시행일은 릴리스 때). 문서·버전.
- [ ] **Step 4: 전체 확인** — harness CI 9종 + `chatlog`, `chatsearch-test.mjs`·`author-test.mjs`·`complete-test.mjs`, 브라우저 시험 넷(`web-test.js`·`web-touch-test.js`·`web-admin-test.js`·`web-login-test.js`), `harness cloud http://127.0.0.1:18787 25570 25571 25572 25573`(시험 서버 4개 — 앱 쪽 통신 코드가 "나: …" 줄과 차단 소식에 깨지지 않는지), 서버 로그 첫 줄 `v3.3.0`. Expected: 모두 `n/n`.
- [ ] **Step 5: 커밋** — `클라우드 3.3.0: 개인정보처리방침 2판(채팅 기록·차단·신고)·약관 버전 2, 문서·버전, 결정 문서`
