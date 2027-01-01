# 귓말 알림 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 잠수 중에 귓말이 오면 폰에 알림이 온다(켜고 끌 수 있음). 클라우드 잠수에 온 것도, 사망 알림도.

**Architecture:** 줄의 모양으로 귓말을 알아보는 순수 함수 하나(`Whispers`)를 폰과 클라우드 서버가 같이 쓴다. 폰 잠수는 폰이 바로 알리고, 클라우드 잠수는 서버가 FCM HTTP v1 로 잠근 내용을 보내면 앱이 풀어서 같은 알림을 만든다. 구글 값은 서버가 hello 로 알려 주므로 앱 빌드에는 넣지 않는다.

**Tech Stack:** Kotlin/JVM 17, `com.sun.net.httpserver`, `java.net.http`, 순수 JS 웹, Android + `firebase-messaging` 26.0.3.

**Spec:** `docs/superpowers/specs/2027-01-02-whisper-notification-design.md`

## Global Constraints
- 사용자 화면 글은 [한국어, 영어] 둘 다, 기호는 단색 BMP 만. 코드 주석은 한국어.
- `Wire.API` 1·`LINK_VERSION` 4·`TERMS_VERSION` 2 그대로. 예전 앱·서버는 모르는 키를 무시한다.
- 웹과 연결하지 않은 폰은 화면이 예전과 같다(알림 스위치 둘만 는다). 결제 이야기 없음.
- 서버 기록(log)에 귓말 글·보낸 사람·FID·열쇠를 찍지 않는다.
- 알림 글 300자, 보낸 사람 24자, 회원마다 이어서 20개 + 3초에 하나.
- 웹·모드에는 알림을 띄우지 않는다.

## Review Focus
1. 바쁜 공개 채팅(`»`·`➜` 를 이름 뒤에 쓰는 서버)에서 "나 …"·내 닉네임으로 시작하는 말 → 알림이 오면 안 된다.
2. 한 사람이 1초에 수십 번 귓말 → 폰이 계속 울리지 않고, 서버의 네트워크 스레드가 막히지 않는다.
3. 푸시가 앱 프로세스가 죽어 있을 때 온다 → 저장해 둔 값만으로 풀어서 알린다. 연결을 끊은 뒤 늦게 온 것은 버린다.
4. 구글이 거절(404·403·401·5xx·시간 초과) → 등록을 지울 것과 다시 보낼 것을 가리고, 잠수에는 아무 영향이 없다.
5. 스위치를 끄거나 로그아웃·탈퇴·기기 내보내기 → 그 폰으로는 더 가지 않는다.

---

### Task 1: 귓말 알아보기
**Files:** Create `core/src/main/kotlin/kr/jamsuham/core/text/Whispers.kt`; Test `tools/corebuild/harness/src/main/kotlin/WhisperTests.kt`; Modify `tools/corebuild/harness/src/main/kotlin/Main.kt`(모드 `whisper`), `.github/workflows/cloud.yml`(시험 목록)
**Interfaces — Produces:** `data class Whisper(val from: String, val text: String)`, `object Whispers { fun read(plain: String, me: String?, players: Collection<String> = emptyList()): Whisper? }`
- [ ] 표로 시험을 쓴다: 설계 4절의 모든 예(귓말 → from·text, 아닌 것 → null), 색 코드·전각 괄호·칭호 여러 개, 글 300자·이름 24자 자르기, 6만 자 악의적인 줄이 50ms 안.
- [ ] 실패를 본다 (`harness whisper`) → 만든다 → 통과.
- [ ] 규칙을 한 줄씩 망가뜨려 시험이 잡는지 본다. 커밋.

### Task 2: 바닐라 귓말을 게임과 같은 글로
**Files:** Modify `core/.../net/McConnection.kt`(`readRegistry`·`playerChat`·`DISGUISED_CHAT`), `core/.../text/ChatText.kt`(번역 `commands.message.display.incoming|outgoing`); Test scene `tools/test-server/server.js`(stay 의 채팅 명령 `whisper 이름 글`·`raw 글`), harness 모드 `whisperline <포트>`
- [ ] 시험: `whisper Steve 안녕` → 줄이 `Steve에게서 받은 귓속말: 안녕`(EN=1 이면 `Steve whispers to you: …`), 보낸 것은 `Steve에게 보낸 귓속말: …`, 여느 채팅은 그대로 `<Steve> …`.
- [ ] 채팅 종류 목록은 `minecraft:chat_type` 레지스트리의 이름 차례. 바로 적어 보낸 종류(holder 0)는 그 번역 키로. 통과 → 진짜 바닐라 서버(`harness vanilla` 에 `/tell` 항목) → 커밋.

### Task 3: 푸시 내용 (`PushNote`)
**Files:** Create `core/.../cloud/PushNote.kt`; Test `WhisperTests.kt`(모드 `whisper` 안)
**Produces:** `data class PushNote(val kind: String, val sid: String?, val server: String, val from: String?, val text: String?, val death: DeathInfo?, val atMs: Long)`, `object PushBox { fun newKey(): String; fun seal(n: PushNote, key: String): String; fun open(sealed: String, key: String): PushNote? }` (AES-256-GCM, base64, 틀린 열쇠·망가진 글 → null, 가장 긴 것도 FCM 한도 4,096바이트 안)
- [ ] 시험 → 실패 → 만듦 → 통과 → 커밋.

### Task 4: 서버가 보낸다
**Files:** Create `cloud/.../Push.kt`·`cloud/.../HttpPush.kt`; Modify `DataStore.kt`(`TokenRec.push: PushRec?`), `Sessions.kt`(hello `push`, `onLine`·`onDeath` 뒤), `CloudApp.kt`, `Http.kt`, `HttpLink.kt`(`appMay`), `HttpAdmin.kt`; Test `tools/corebuild/harness/src/main/kotlin/PushTest.kt`(모드 `push`, 가짜 구글 서버)
**Produces:** REST `POST push {fid, key, whisper, death}`·`DELETE push`·`POST push/test`(앱), `GET|PUT|DELETE admin/push`(주인, `{google, service}`), hello `push {project, app, key, sender, mine: {fid, whisper, death}|null}`(앱 연결에만)
- [ ] 시험: 등록하고 귓말 → 그 fid 로 하나, 폰 열쇠로 풀면 보낸 사람·글·서버 / 차단한 사람·내가 보낸 것·꺼 둔 스위치 → 없음 / 들어온 폰이 있으면 그 폰만, 없으면 모두, 나간 폰은 아님 / 사망 / 404 → 등록 지움, 503 → 다시, 401 → 접근 열쇠를 새로 받아 다시 / 40번 이어서 → 20개 / 로그아웃·기기 내보내기·탈퇴 → 없음 / 게임·웹 토큰은 403 / 주인만 열쇠를 넣음, 틀린 파일마다 까닭, 다시 켜도 그대로, 파일에 비밀이 그대로 안 보임 / 기록에 글·fid 없음.
- [ ] 실패 → 만듦 → 통과, `nodeunit webapi applink gamelink phonelink` 그대로 → 커밋.

### Task 5: 웹 (주인의 칸·방침)
**Files:** Modify `web/admin.js`(설정 탭), `privacy-ko.html`·`privacy-en.html`·`delete-account.html`, `patchnotes.js`, `cloud/version.properties` 3.15.0, `docs/CLOUD.md`; Test `web-admin-test.js`, `webapi`(`leavePage`), `notes-test.mjs`
- [ ] 칸: 상태 한 줄, [파일 두 개 넣기], [빼기](묻고), 누를 곳 안내. 관리자(주인 아님)에게는 안 보임. 시험 → 만듦 → 통과 → 커밋.

### Task 6: 앱 — 폰 잠수의 귓말, 스위치
**Files:** Modify `JamsuApp.kt`(`WhisperNotifier`), `SessionHub.kt`, `AppSettings.kt`(`whisperAlerts`·`deathAlerts`), `SettingsActivity.kt`, `ChatPanel.kt`(보면 지움)
**Produces:** `WhisperNotifier.show(context, serverId, whisper, atMs)`·`clear(context, serverId)` — MessagingStyle, 보낸 사람마다 하나, 채널 `whisper`(중요도 높음)
- [ ] 두 판 컴파일 → 에뮬레이터는 Task 8 → 커밋.

### Task 7: 앱 — 푸시 받기
**Files:** Create `app/.../Push.kt`(`object Push`·`class PushService`), `core/.../cloud/PushDesk.kt`(언제 등록·다시 보냄·지움을 정하는 순수 판단); Modify `CloudHub.kt`, `CloudClient.kt`(`push`·`pushOff`·`pushTest`), `SettingsActivity.kt`(상태 글·[시험 알림 보내기]), `app/build.gradle.kts`, `tools/corebuild/appcheck/build.gradle.kts`·`settings.gradle.kts`, `AndroidManifest.xml`, `proguard-rules.pro`, `privacy-policy.md`, `patchnotes.json`, `gradle.properties` 2.13.0, `docs/store-listing.md`; Test harness `push`(앱의 통신 코드로 진짜 서버에) + `PushDesk` 표
- [ ] `PushDesk`: (연결됨, 서버의 hello, 스위치, 저장된 fid·열쇠) → REGISTER / UPLOAD / FORGET / NOTHING. 시험 → 만듦 → 컴파일 → 커밋.

### Task 8: 에뮬레이터
**Files:** Modify `tools/screenshots/link.sh`·`link-host.sh`, `smoke.sh`(설정의 스위치)
- [ ] 폰 잠수: 홈으로 나간 뒤 시험 서버가 `[Steve -> 나] …` → 알림의 제목·글, 둘째 것이 같은 알림에, 끄면 안 옴, 채팅을 열면 지워짐. 푸시: 서버가 보낼 것을 가짜 구글이 받아 그 내용을 `adb root` 방송으로 앱에 → 앱이 꺼져 있어도 알림. R8 을 거친 Play 판으로. 통과 → 커밋.

### Task 9: 문서·검토
- [ ] `docs/notes/engine.md`·`cloud.md`·`app.md`·`releases.md`, `CLAUDE.md` 다음 할 일, `docs/HANDOFF.md`, 사용자용 글(Firebase 만들기, Play 데이터 보안). 새 눈의 검토 하나 → 고칠 것은 시험부터. 전체 시험. `main` 은 사용자에게 묻고.
