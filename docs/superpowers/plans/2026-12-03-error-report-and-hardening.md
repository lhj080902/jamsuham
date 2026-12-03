# 오류 보내기 + 보안 강화 Implementation Plan (v2.5.0)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 앱에서 난 오류를 이용자가 메일로 보낼 수 있게 하고, 보안 점검에서 고른 다섯 가지(S1~S5)를 막는다.

**Architecture:** 판단은 모두 core 의 순수 코틀린에 두고 PC 시험(harness)으로 확인한다 — `ErrorReport`(가리기·모으기·글 만들기), `ClickRules`·`CommandPrivacy`·`SafeUrls`·`PackLimiter`, `PackFonts` 의 한도. 앱은 그것을 부르는 얇은 층(`CrashLog`, `ErrorReports`, 기존 화면 몇 줄).

**Tech Stack:** Kotlin/JVM (core), Android SDK 만(앱, 새 라이브러리 없음), harness(PC 시험), `:appcheck`(두 판 컴파일), smoke.yml(R8 을 거친 Play 판).

**Spec:** `docs/superpowers/specs/2026-12-03-error-report-design.md`, `docs/superpowers/specs/2026-12-03-security-hardening-design.md`

## Global Constraints

- 앱이 스스로 보내는 것은 없다. 오류 내용은 이용자가 보고 메일 앱으로 보낸다 (받는 주소 `AppInfo.CONTACT_EMAIL`). Play 데이터 보안 신고("수집 안 함")가 달라지면 안 된다.
- 꺼지는 오류를 잡은 뒤 **원래 처리기를 반드시 부른다** (Play Console 의 충돌 보고 유지).
- 새 권한·새 라이브러리 없음. Gson 으로 저장하는 새 클래스 없음 (R8 규칙을 건드리지 않는다).
- 로그인 흐름(주소·리디렉션·토큰 교환)은 건드리지 않는다. S5 는 화면이 닫힐 때의 정리와 창 플래그뿐.
- 서버에 보내는 것은 달라지지 않는다 (S4 는 화면·기록에 적는 글만 가린다).
- 화면 글은 `tr("한국어", "English")`, 주석은 한국어, 그림 문자 없음. 작업 사본은 CRLF.
- 버전은 2.5.0 그대로.

## Review Focus

1. 오류 처리기 안에서 다시 오류가 나도(저장 공간 없음, 메모리 부족) 원래 처리기가 불리는지 — 앱이 죽지 않고 멈춰 있으면 안 된다.
2. 가리기(`scrub`)가 놓치는 로그인 정보 — 줄바꿈으로 나뉜 토큰, `Bearer …`, 주소의 `?token=`.
3. S1: 1.21.5+ 형식(`click_event`/`command`)의 `/` 없는 명령어는 실제 게임에서 명령어다 — 입력창으로 보내면 안 되고, 옛 형식(`clickEvent`/`value`)의 `/` 없는 값은 보내면 안 된다.
4. S2: 한도 때문에 보통 팩(파일 수만 개, 한글 글꼴 1만여 자, 4096×4096 그림)의 글자가 빠지지 않는지. 보호된 팩(목록 위치를 일부러 틀리게 적음)의 바로잡기(`delta`, `rawOffset`)가 그대로인지.
5. S4: 비밀번호가 아닌 것을 가려 불편해지는 경우(`/l` 을 다른 뜻으로 쓰는 서버)와, 가려야 하는데 놓치는 경우(`/authme:login`, 대문자, 앞 빈칸).

---

### Task 1: `ErrorReport` (core) + `harness errorreport`

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/report/ErrorReport.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/ReportTests.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (`"errorreport" -> ok = errorReportTest()`)

**Interfaces — Produces:**
```kotlin
object ErrorReport {
    fun scrub(text: String): String
    fun describe(t: Throwable, framesPerCause: Int = 14, maxCauses: Int = 6): String
    fun compose(header: String, crash: String?, recent: List<String>, maxChars: Int): String
    class Ring(capacity: Int) { fun add(line: String); fun snapshot(): List<String>; fun clear() }
}
```

- [ ] **Step 1: 시험** `errorReportTest()` — `RESULT errorreport N/N`:
  - scrub: 메일 주소 → `***@***` / JWT(`eyJ….….…`) → `****` / 숫자가 섞인 40자 이상 글자열 → `****` / `Bearer abc123` → `Bearer ****` / `refresh_token=abc`·`"access_token":"abc"`·`password: abc` 의 값 → `****` /
    그대로 두는 것: UUID(36자), `at kr.jamsuham.core.net.McConnection$handler$1.channelRead(McConnection.kt:123)`, 서버 주소 `play.example.kr:25565`, 숫자 없는 긴 식별자(40자 이상).
  - describe: 원인이 세 겹인 오류 → 세 겹의 종류·메시지가 모두 있고 `Caused by:` 가 두 번, 겹마다 `at` 줄이 framesPerCause 이하이고 남은 줄 수를 적음 / 자기 자신을 원인으로 도는 오류에서 끝남.
  - Ring: 용량 3 에 5개 → 마지막 3개가 순서대로 / 한 항목 600자 초과는 잘림 / 여러 스레드에서 넣어도 개수가 용량을 넘지 않음 / clear.
  - compose: 다 들어가면 머리말 → 오류 → 최근 기록 순 / `maxChars` 를 넘으면 결과 길이 ≤ maxChars, 머리말 첫 줄·오류 첫 줄·최근 기록의 **마지막** 줄은 남고 최근 기록의 첫 줄은 빠짐 / crash 가 null 이면 그 구획 제목이 없음 / 결과에 scrub 이 적용됨 / 최근 기록이 비면 "(없음)".
- [ ] **Step 2: RED** — `./gradlew -p tools/corebuild :harness:installDist` 가 `Unresolved reference 'ErrorReport'` 로 실패.
- [ ] **Step 3: 구현.** 가리기 규칙은 위 시험이 정한다. `describe` 는 원인 사슬을 따라가며 겹마다 `toString()` + 앞쪽 줄만.
- [ ] **Step 4: GREEN** — `harness errorreport` → `RESULT errorreport N/N`.
- [ ] **Step 5: 커밋** `오류 보내기: 보낼 글을 만드는 ErrorReport 와 시험`

### Task 2: 앱 — `CrashLog`·`ErrorReports`·배너·정보 화면·글

**Files:**
- Create: `app/src/main/kotlin/kr/jamsuham/app/CrashLog.kt`, `app/src/main/kotlin/kr/jamsuham/app/ErrorReports.kt`
- Modify: `JamsuApp.kt`(가장 먼저 `CrashLog.init(this)`), `SessionHub.kt`(`log` 의 경고·오류와 `Kind.ERROR` 줄을 `CrashLog.note`), `Reports.kt`(`send` 를 같이 쓸 수 있게: `internal fun send(activity, subject, text, what)`), `MainActivity.kt`(배너), `AppInfo.kt`(버튼),
  `assets/legal/privacy-policy.md`·영어판이 있으면 그것도, `assets/legal/terms.md`·`terms-en.md`

**Interfaces — Consumes:** Task 1. **Produces:**
```kotlin
object CrashLog {
    fun init(app: Context)                       // 처리기 걸기. 여러 번 불러도 한 번만
    fun note(level: Int, message: String, error: Throwable?)   // CoreLog.WARN / ERROR
    fun noteLine(text: String)                   // 화면에 나온 오류 줄
    fun hasCrash(): Boolean
    fun clear()                                  // 꺼진 기록과 최근 기록을 지움
    fun report(context: Context, maxChars: Int): String
}
object ErrorReports { fun show(activity: Activity, ui: Ui, onChanged: () -> Unit = {}) }
```
- `files/errors/crash.txt` 한 개: `빌드 N (버전, 판)` · `시각` · `스레드` · `ErrorReport.describe(e)`. **꺼질 때의 빌드 번호를 파일에 적는다** (업데이트 뒤에 켜면 번호가 달라지므로).
- 처리기: 쓰기는 `try/catch (Throwable)` 로 감싸고, 그 뒤 원래 처리기를 부른다.
- 창: 글 전체(작은 고정폭 글씨, 스크롤) + [메일로 보내기](본문 6,000자까지) [복사](전체) [지우기]. 보내기·지우기를 누르면 꺼진 기록을 지우고 `onChanged()`.
- 배너(메인 화면, `CrashLog.hasCrash()` 이고 스크린샷 모드가 아닐 때): "지난번에 앱이 갑자기 꺼졌어요" / "오류 내용을 보내 주시면 고치는 데 도움이 됩니다" / [내용 보기].
- 정보 화면: 소스 코드 버튼 위에 `오류 보내기` / `Send error report`.
- 방침·약관: 신고 문장 옆에 "오류 보내기도 이용자가 직접 보내는 메일이고, 앱 버전·기기 모델·안드로이드 버전·오류 내용·최근 오류 기록(서버 주소가 들어갈 수 있음)이 담긴다"는 한 문단. `Terms.VERSION` 은 그대로.

- [ ] **Step 1: RED** — `MainActivity`·`AppInfo`·`JamsuApp`·`SessionHub` 를 먼저 고치고 `:appcheck:compileKotlin -Pflavor=play` 가 `Unresolved reference 'CrashLog'` 로 실패.
- [ ] **Step 2: 구현** → **Step 3: GREEN** — 두 판 컴파일 출력 없음.
- [ ] **Step 4: 커밋** `오류 보내기: 꺼진 오류를 남기고 메일로 보내는 화면`

### Task 3: 보안 S1·S3·S4 + 팩 요청 수 (core 판단 + 앱 연결) + `harness hardening`

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/text/ClickRules.kt`, `core/src/main/kotlin/kr/jamsuham/core/text/CommandPrivacy.kt`, `core/src/main/kotlin/kr/jamsuham/core/net/SafeUrls.kt`, `core/src/main/kotlin/kr/jamsuham/core/pack/PackLimiter.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/HardeningTests.kt`; Modify `Harness.kt` (`"hardening"`)
- Modify: `core/.../text/ChatText.kt`(clickOf), `core/.../AfkSession.kt`(자동 실행 줄), `core/.../net/McConnection.kt`(skinUrlFromTextures, resourcePack), `app/.../ChatPanel.kt`(send, RUN_COMMAND), `app/.../Store.kt`(history), `app/.../Images.kt`(Faces.load, download)

**Interfaces — Produces:**
```kotlin
object ClickRules { fun commandToRun(value: String): String? }      // "/…" 이면 그것, 아니면 null (입력창에 넣기만)
object CommandPrivacy { fun isSensitive(input: String): Boolean; fun mask(input: String): String }
object SafeUrls { fun skin(url: String?): String? }                 // https://textures.minecraft.net/texture/<16진수> 또는 null
class PackLimiter(max: Int = 16) { fun allow(url: String): Boolean } // 이미 본 주소는 늘 true
```
- `ChatText.clickOf`: 새 형식의 `command` 는 `/` 가 없으면 붙여서 담는다(실제 게임 1.21.5+ 는 `/` 를 붙여도 안 붙여도 명령어). 옛 형식의 `value` 는 그대로.
- `CommandPrivacy`: 명령어 이름(네임스페이스 `xxx:` 떼고, 대소문자 무시)이 `login l register reg changepassword changepass changepw unregister unreg pin 2fa totp 로그인 회원가입 가입 비밀번호 비밀번호변경 비번 비번변경` 이고 뒤에 글자가 있을 때만. `mask("/login abc 123") == "/login ****"`.
- `Store.history()` 는 가릴 명령어를 빼고 돌려준다(예전에 저장된 것 포함), `addHistory` 는 넣지 않는다.
- `Faces.load`: `SafeUrls.skin` 을 통과한 주소만 받는다. `download` 는 리디렉션을 따르지 않고 256KB 를 넘으면 버린다.
- `McConnection`: 접속마다 `PackLimiter()`. 넘친 주소는 응답(수락·완료·적용)은 그대로 보내고 `events.onResourcePack` 만 부르지 않는다.

- [ ] **Step 1: 시험** `hardeningTest()` — `RESULT hardening N/N`:
  - click: `/tpaccept` → 그대로 / `  /tpaccept ` → `/tpaccept` / `안녕` → null / 빈 글 → null / 옛 형식 JSON `{"clickEvent":{"action":"run_command","value":"say hi"}}` → 담긴 값 `say hi`(commandToRun = null) / 새 형식 `{"click_event":{"action":"run_command","command":"say hi"}}` → `/say hi` / 새 형식 `"/say hi"` → `/say hi`
  - privacy: `/login pw` `/L pw` `/authme:login pw` `/register a a` `/로그인 pw` `/비번변경 a b` → 가림 · `/login`(인자 없음) `/tpaccept` `안녕 /login pw`(채팅) `/loginx pw` `/msg Steve /login pw` → 안 가림 · mask 결과 · 앞 빈칸
  - skin: 정상 http·https → https 로 / `HTTP://192.168.0.1/x` `https://textures.minecraft.net.evil.com/texture/ab` `https://user@textures.minecraft.net/texture/ab` `https://textures.minecraft.net:8080/texture/ab` `https://textures.minecraft.net/texture/../x` `…/texture/ab?x=1` 빈 글·null → null
  - limiter: 16개까지 true, 17번째 새 주소 false, 이미 본 주소는 계속 true
- [ ] **Step 2: RED**(컴파일 실패) → **Step 3: 구현** → **Step 4: GREEN** + `harness click`·`drop`·`walk` 가 쓰는 코드라 `:appcheck` 두 판, `harness click` 그대로.
- [ ] **Step 5: 커밋** `보안: 누르는 글자·스킨 주소·비밀번호 명령어·팩 요청 수`

### Task 4: 보안 S2 — `PackFonts` 한도 + `harness packlimits`

**Files:**
- Modify: `core/src/main/kotlin/kr/jamsuham/core/pack/PackFonts.kt`, `app/src/main/kotlin/kr/jamsuham/app/Glyphs.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/PackLimitTests.kt`; Modify `Harness.kt` (`"packlimits"`)

**값:** 목록 항목 200,000개 · 그림 글자 250,000개(팩 전체) · 그림 합계 48MB(푼 크기) · 글꼴 설정 합계 8MB(푼 크기)와 읽어 두는 항목 400,000개 · 그림 한 장 16,777,216 화소(4096×4096), 한 변 16,384 · 참조 공급자 방문 20,000번(글꼴마다)과 일의 양 5,000만(팩 전체) · 메모리에 올려 두는 팩의 합계 96MB.
(구현하며 그림 합계를 64MB → 48MB 로, 글꼴 설정 합계를 더했다. 브랜치 전체 검토 뒤: 글자 수를 500,000 으로 늘렸던 것을 계획 값 250,000 으로 되돌리고, 글꼴 설정 64MB → 8MB + 항목 수, 일의 양, 팩 합계를 더했다 — 검토자가 8KB 짜리 zip 으로 55초, 109KB 짜리 zip 으로 1.4GB 를 쓰게 했다)
넘으면 **읽던 것까지만 쓰고** 상태 글(`report`)에 이유를 적는다 — 팩 전체를 버리지 않는다.

- [ ] **Step 1: 시험** `packLimitsTest()` — 시험 안에서 zip 을 손으로 만들고 Range 를 지원하는 작은 HTTP 서버(JDK `HttpServer`, 보낸 바이트 수를 셈)로 내준다. `RESULT packlimits N/N`:
  1. 보통 팩(글꼴 1, 그림 1, 글자 2) → 글자 2개 (시험 도구가 맞는지)
  2. 파일 밖 위치: 목록에 위치가 파일 크기보다 큰 그림 여럿 + 7MB 짜리 진짜 그림 7장(49MB) → 서버가 보낸 양 < 44MB (고치기 전: 49MB 넘게)
  3. 위 팩에서도 한도 안에서 받은 글자는 살아 있음 (0개가 아님)
  4. 그림 합계: 풀면 7.9MB 인 그림 10장(압축하면 작음) → `images` 합계 ≤ 48MB, report 에 이유
  5. 너무 큰 그림: IHDR 가 20000×20000 인 PNG → 그 그림의 글자 없음, report 에 이유 / 4096×4096 은 통과
  6. 글자 수: 글꼴 4개 × 150,000자 → `glyphCount` ≤ 250,000, report 에 이유
  7. 참조 폭주: 12갈래 × 8겹 → 5초 안에 끝남
  8. 목록 항목: 250,000개 → report 의 파일 수 200,000
  9. 글꼴 설정: 풀면 1.9MB 인 설정 40개 → 5개까지만 읽음, report 에 이유
  10. 큰 글꼴을 수없이 참조: 200,000자 글꼴을 20,000번 참조 → 5초 안에 끝남, report 에 이유 (검토 뒤 추가)
  11. 촘촘한 글꼴 설정: 항목 100,000개짜리 설정 10개 → 3개까지만 읽음, report 에 이유 (검토 뒤 추가)
  12. 팩 합계: `PackBudget` 이 한도를 넘는 팩을 거절, 같은 주소는 두 번 세지 않음, 내리면 다시 받음 (검토 뒤 추가)
- [ ] **Step 2: RED** — 2·4·5·6·7·8 이 실패하는 것을 본다 (1·3 은 통과).
- [ ] **Step 3: 구현** (`range` 의 범위 검사, `prefetch` 가 파일 밖 구간을 빼기, `parseDirectory` 상한, `extract` 의 세 한도, `Glyphs.cell` 이 풀기 전에 `inJustDecodeBounds` 로 크기 확인)
- [ ] **Step 4: GREEN** + 기존 `packtest`·`overlay`·`png`·`prune`·`spaces`·`report` 가 그대로, `:appcheck` 두 판.
- [ ] **Step 5: 커밋** `보안: 리소스팩 읽기의 한도`

### Task 5: S5 로그인 화면 정리 + 전체 확인 + 문서

**Files:** Modify `app/src/main/kotlin/kr/jamsuham/app/LoginActivity.kt`, `CLAUDE.md`, `docs/HANDOFF.md`, `docs/store-listing.md`(신고가 달라지지 않는다는 근거에 오류 보내기 추가)

- [ ] **Step 1:** `onCreate` 에 `window.setFlags(FLAG_SECURE, FLAG_SECURE)`, `onDestroy` 에 쿠키·웹 저장소 지우기 (`removeAllCookies(null)` → `flush()` → `WebStorage.getInstance().deleteAllData()`), 각각 `try/catch`.
- [ ] **Step 2:** 두 판 컴파일. PC 시험 전부(`errorreport hardening packlimits playupdate demo blockmatch lockkey pingpong shapes physics click packtest png prune spaces wire chatlimit`).
- [ ] **Step 3:** 브랜치에 올리고 `smoke.yml`·`build.yml` 을 돌린다 → smoke 통과, AAB DEX < 9,000,000 바이트, 권한이 빌드 #80 과 같음.
- [ ] **Step 4:** 문서. **Step 5:** 커밋 `보안: 로그인 화면 정리` / `문서: v2.5.0`
