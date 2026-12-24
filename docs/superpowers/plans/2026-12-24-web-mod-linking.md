# 웹 · 마인크래프트 모드 연동 구현 계획

> **For agentic workers:** 아래 Task 를 맡은 사람은 자기 Task 와 "서버 약속"·"모드 약속" 만 보면 된다. 사용자 결정(2026-12-24)으로 단계마다 하는 검토는 없다. 끝에 따로 둔 검토자가 한 번 본다. 커밋은 조율하는 쪽이 한다.

**Goal:** 게임에서 접속하면 잠수가 먼저 비켜 주고, 게임 안에서 잠수를 켜고 끄고 운영을 보는 Fabric 모드와, 그것이 쓰는 웹 서버 기능.

**Architecture:** 웹 서버에 게임용 토큰(적어 둔 경로만), 한 번 쓰는 코드, 채팅 없는 가벼운 실시간 소식, "게임에서 플레이 중" 표시와 이어받기를 더한다. 모드는 마인크래프트를 모르는 자바 17 `mod/core` 가 판단과 통신을 다 하고, 다섯 버전의 얇은 층이 화면과 붙잡기만 맡는다.

**Tech Stack:** Kotlin/JVM(서버), 순수 JS 모듈(웹), Java 17/21/25 + Fabric Loader 0.20.1 + Loom(모드), JUnit 5, Playwright.

**Spec:** `docs/superpowers/specs/2026-12-24-web-mod-linking-design.md`

## Global Constraints

- `Wire.API` 1, `CloudEntry`, `LinkCrypto.LINK_VERSION` 4, `TERMS_VERSION` 2 는 그대로. 앱(`app/`)과 접속용 서버(`cloud/link/`)는 손대지 않는다.
- 게임 안 글자는 단색 BMP 기호만(`●` `○` `▶` `★`). 컬러 이모지 금지. 색은 늘 `0xAARRGGBB`.
- 토큰·코드·게임 접근 토큰은 어떤 기록에도 찍지 않는다. 게임 접근 토큰은 읽지도 않는다.
- 글은 한국어·영어 둘 다. 사용자에게 보이는 한국어는 존댓말.
- 게임 스레드에서 통신하지 않는다. 모드 안 오류는 잡아서 기록만 하고 게임은 그대로 간다.
- 목록에 없는 서버의 주소는 우리 서버로 보내지 않는다.
- 버전: 클라우드 3.10.0, 모드 1.0.0. 마인크래프트 1.20.1 · 1.21.4 · 26.3 · 26.4 · 26.4.1.
- 게임을 켜는 시험은 이 PC 에서 하지 않는다(CI 에서만).
- `main` 에 합치기·릴리스는 사용자에게 묻는다.

## Review Focus

1. 우리 서버가 느리거나 꺼진 채로 서버에 들어갈 때 → 2초 안에 그냥 들어간다 (Task 2 `JoinTest.offlineGoesAfterTwoSeconds`, Task 1 해당 없음).
2. 잠수를 끊은 뒤 못 들어갔다가 10초 안에 다시 시도할 때 → 잠수가 끼어들지 않고, 나중에 나오면 되돌린다 (Task 2 `JoinTest.retryKeepsTook`).
3. 같은 방어 서비스 IP 뒤의 남의 서버 → 잠수를 끊지 않는다 (Task 2 `AddressTest.sameIpOtherDomain`).
4. 답을 못 받은 요청을 다시 보낼 때 `took` → 같은 답 (Task 1 `gamelink`).
5. 기간·한도에 걸리는 이어받기 → 게임을 내보내지 않고 이유만 (Task 1 `gamelink`).

---

## 서버 약속 (Task 1 이 만들고 2·3·4 가 쓴다)

모든 요청은 `/api/` 아래. 게임은 `Authorization: Bearer <토큰>` 과 `X-Jamsu: 1`. 실패는 `{error, message, …}` + HTTP 상태. 글(`message`)은 한국어.

| 요청 | 답 |
|---|---|
| `POST link/code` (웹 로그인·약관 동의, 회원마다 10분에 10번) | `{ok, code: "K7PM-4XQD", expiresAt: ms}` |
| `POST link/claim {code, client: "game", version: "26.4.1", os: "Windows"}` (로그인 없음) | `{ok, token, member: {name}}` · 400 `bad_code` · 429 `rate_limited` (한 IP 가 10분에 10번 틀림) |
| `GET events?only=control&run=<run>` | SSE (아래). 401 `login_required` · 403 `terms_required` · 429 `too_many` (회원마다 8개) · 503 `busy` |
| `POST presence {run, playing: "<서버 id>" 또는 null}` (토큰 종류 `game` 만) | `{ok, took, leave}` · 404 `not_found` (없는 서버) |
| `POST servers/{id}/start {take?, force?}` | `{ok}` · 409 `in_use {holder: "game"\|"app"\|"cloud"\|"other", label, canForce, canTake}` · 402 `no_license` · 409 `limit` · 400 `bad_request` · 404 |
| `POST servers/{id}/stop {take?, run?}` | `{ok}` |
| `PUT servers/{id} {name, address, account}` (`game` 은 없던 id 만) | `{ok}` · 403 `not_allowed` · 409 `limit` · 400 `bad_account` |
| `POST logout` | `{ok}` |
| `POST devices/{id}/ops {on}` (웹 로그인, 주인·관리자, `game` 기기만) | `{ok}` |
| `GET me` 의 `devices[]` | `{id, label, kind: "web"\|"app"\|"game", lastSeenAt, current, ops}` |
| `GET admin/summary` · `GET admin/deposits?status=pending` · `GET admin/members?q=&filter=` · `POST admin/deposits/{id}/confirm` · `POST admin/deposits/{id}/reject {reason}` · `POST admin/members/{id}/extend {days, ref}` · `POST admin/members/{id}/set {until\|forever, sessions, ref}` | 지금 그대로. `game` 은 `ops` 일 때만 (아니면 403 `not_allowed`) |

- `run` = `[A-Za-z0-9_-]{8,40}`, 게임을 켤 때마다 새로 만든 값.
- `game` 토큰으로 위에 없는 경로를 부르면 403 `not_allowed`.
- 코드: `ABCDEFGHJKMNPQRSTVWXYZ23456789` 30글자에서 8자, 가운데 `-`. 5분, 한 번, 회원마다 하나. 받을 때 빈칸·`-`·소문자는 정리한다.
- `took` = 이 게임 때문에 잠수를 끊었다. 같은 run 이 같은 서버로 다시 물어도 같은 답. `leave` = 이 서버는 잠수가 이어 가기로 했다 → `takeover` 를 받은 것처럼 나간다.

**가벼운 소식** (`event:` 이름 + `data:` JSON. 15초마다 `: ping`)

```
hello        {api, version, serverTime, member:{id,name}, admin, owner, ops,
              accounts:[{uuid,name,needsLogin}], license:{active,source,until|null,forever,sessions,reason|null,limit},
              servers:[SERVER], presence:[HOLD], pendingDeposits?(ops 일 때)}
status       {sid, status:STATUS, on}
entry        {server: SERVER}            entryRemoved {id}
presence     {presence:[HOLD]}           takeover     {sid}
role         {admin, owner, ops, accounts}
license      {…hello.license 와 같음}     deposit      {pending, deposit:{id,status,depositor,amount}}  (ops 일 때만)
bye          {reason}
SERVER = {id, name, address, account?(uuid), on, status:STATUS}
STATUS = {state: IDLE|PREPARING|CONNECTING|ONLINE|WAITING_RECONNECT|STOPPED, message, onlineSinceMs?, nextAttemptAtMs?, reconnectCount, totalOnlineMs, serverVersion?, serverMenu?}
HOLD   = {key, address, holder: cloud|app|other|game, label, state?, since, sid?, account}
```

`on` = 클라우드가 켜 두었거나 켜려는 것(접속 중·재접속 대기·자리 대기·서버가 다시 켜져 이어 가려는 것). `license.limit` = 동시에 잠수할 수 있는 수. 시각은 서버 시계(ms)라 `serverTime` 과의 차이로 고쳐 쓴다. 채팅·자동 명령어·자동 클릭 규칙은 어디에도 싣지 않는다.

## 모드 약속

`mod/core/src/main/java/kr/jamsuham/mod/core/` 의 `State`·`Reply`·`Joining`·`LeaveReason`·`GameHooks`·`Notice`·`Operator`·`Jamsu` 가 약속이다(글까지 적어 두었다). Task 2 가 속을 채우고 Task 3 이 부른다. 모양을 바꿔야 하면 조율하는 쪽에 알린다.

---

### Task 1: 웹 서버 (3.10.0)

**Files:** Create `cloud/…/HttpLink.kt`, `cloud/…/Games.kt`, `tools/corebuild/harness/…/GameLinkTests.kt`. Modify `DataStore.kt`(`TokenRec.ops`), `Http.kt`(`who` 의 문, `events` 의 가벼운 소식, `presence`, `start`/`stop`/`PUT`, `devices/{id}/ops`, `me`, `ROUTE_WORDS`), `Sessions.kt`(가벼운 구독자, 플레이 중 표시, 이어받기, 끊는 중 켜기, 40초), `HttpAdmin.kt`("(게임)"), `HttpLicense.kt`(가벼운 `deposit`), `WebSettings.kt`(`takeNoAsk`), `Harness.kt`, `.github/workflows/cloud.yml`, `cloud/version.properties`.

- [ ] `harness gamelink` 를 먼저 쓴다. 항목: 코드(맞음·틀림·지남·두 번·새로 만들면 앞의 것 무효·횟수), `game` 토큰으로 모든 경로 → 적어 둔 것만, 가벼운 소식에 채팅·자동 명령어 없음, 플레이 중 → 잠수가 물러남(접속 중·재접속 대기·자리 대기·이어 가려던 것)과 `duplicateAt` 지움, `took` 되풀이, 이어받기(답함·답 없음 → 8초·연결 없음 → 바로)와 1분 `leave`, 기간·한도·계정·실행기에 걸리면 `takeover` 없음, 로그인한 계정과 다른 계정, 끊는 중 켜기, 40초, 로그아웃·기기 정리·밀려난 기기, `ops` 켜기·끄기·관리자에서 빠짐, 넣기는 이름·주소·계정만, `nowOf` 에 안 셈, 8개 제한.
- [ ] 구현 → `harness gamelink` 와 있던 `webapi nodeunit members license wire sched` 가 모두 통과.

### Task 2: `mod/core` (자바 17, 마인크래프트 없음)

**Files:** Create `mod/core/**` (Gradle 빌드 하나 — `java` + Gson 2.10.1 `compileOnly`/`testImplementation` + JUnit 5.13.4), `mod/gradlew`·`mod/gradle/wrapper` 는 Task 3 이 만든 것을 같이 쓴다(없으면 저장소 맨 위 `gradlew` 로).

- [ ] JUnit 을 먼저: `AddressTest`(열쇠·기본 도메인·숫자 IP·`co.kr`/`kro.kr`·`sameIpOtherDomain`), `JoinTest`(가짜 시계: 연결 전·다른 계정·잠수 없음은 바로, `offlineGoesAfterTwoSeconds`, 끊김 보고 0.5초, 8초, 건너뛰기·취소, `retryKeepsTook`, 옮겨 가기), `RestoreTest`(까닭마다, 스위치, 10초 안 다시 들어감, 창 닫기), `LeaveReasonTest`, `SseTest`(나뉘어 온 줄·한글·주석·여러 data), `TokenFileTest`, `StateTest`(소식마다 바뀌는 값, 시계 차이), `ApiTest`(가짜 HTTP 서버: 연결·401 이면 토큰 지움·403 약관·429 1분·재연결 1·2·5·10·30초·40초 무소식·`presence` 다시 보내기·운영 요청).
- [ ] 구현 → `gradlew -p mod/core test` 통과.

### Task 3: 게임 쪽 (다섯 버전)

**Files:** Create `mod/gradlew*`, `mod/gradle/wrapper/*`(9.8.2), `mod/.gitignore`, `mod/CHANGES.md`, `mod/README.md`, `mod/shared/**`, `mod/shared-1x/**`, `mod/shared-26/**`, `mod/mc-1.20.1/**`, `mod/mc-1.21.4/**`, `mod/mc-26.3/**`, `mod/mc-26.4/**`(26.4.1 은 `-Pminecraft_version=26.4.1`).

- [ ] 빌드 뼈대 → 다섯 jar 가 `jamsucraft-<마인크래프트>-1.0.0.jar` 로 나온다 (core 소스는 `../core/src/main/java` 를 srcDir 로).
- [ ] 붙잡기: `ConnectScreen.startConnecting` HEAD(취소 가능, 되돌아 부를 때 지나가는 표시), 기다리는 화면, 들어감·나옴은 클라이언트 틱에서 `Connection` 객체로 본다, 게임 끝낼 때 `Jamsu.close()`.
- [ ] 화면: 연결 전 코드 화면, [내 잠수] [계정] [운영] 탭, 서버 추가, 묻는 창. 여는 단추(멀티플레이·ESC 오른쪽 위, 자리가 차 있으면 아래로), 비워 둔 단축키, 알림.
- [ ] `ko_kr.json`·`en_us.json` (두 파일의 열쇠가 같은지 빌드에서 확인).

### Task 4: 웹 화면

**Files:** Modify `cloud/src/main/resources/web/`: `account.js`, `session.js`, `settings.js`, `state.js`, `main.js`, `style.css`, `patchnotes.js`, `privacy-ko.html`, `privacy-en.html`. Create `link.js`, `tools/test-server/cloud/web-link-test.js`.

- [ ] 계정 창의 [게임 연결] 칸과 코드 창(남은 시간, `newDevice` 의 `kind: "game"` 이 오면 닫힘), [모드 받기](마인크래프트 버전 고르기 + 넣는 법), 기기 줄의 '운영 허용'(주인·관리자에게만, 켤 때 묻기), 목록의 "🖥 게임에서 플레이 중", 이어받기 묻는 창 + 다음부터 묻지 않기(`takeNoAsk`), ⚙ 설정의 스위치, 방침 두 줄, 패치노트 3.10.0.
- [ ] `web-link-test.js`: 가짜 게임(node)이 코드로 연결 → 창 닫힘 → 플레이 중 표시 → 묻는 창 → 이어받기 → 묻지 않기 → 운영 허용. 있던 `web-test.js`·`web-ui-test.js`·`web-admin-test.js` 통과.

### Task 5: CI 와 게임 안 시험

**Files:** Create `mod/selftest/**`(배포하지 않는 시험용 모드 `jamsucraft-selftest`), `.github/workflows/jamsu-mod.yml`. Modify `.github/workflows/build.yml`(`paths-ignore` += `mod/**`, `.github/workflows/**`).

- [ ] 버전마다 xvfb 로 한 번: 코드로 연결 → 화면 사진 → 잠수 중인 바닐라 서버에 들어가기(잠수가 먼저 꺼지고 들어감) → 웹 쪽에서 `start {take:true}` → 게임이 나옴 → 다시 들어가 직접 나옴 → 10초 뒤 잠수가 켜짐.
- [ ] `mod-N` 릴리스(`--latest=false`)와 늘 같은 `mod` 릴리스의 다섯 파일(`jamsucraft-<마인크래프트>.jar`)은 `main` 에서만.

### Task 6: 문서 · 마지막 검토

- [ ] `CLAUDE.md`, `docs/CLOUD.md`, `cloud/guide/README.txt`(필요하면), `README.md`, 메모리.
- [ ] 따로 둔 검토자 한 번 → 고치기 → 사용자에게 시험 목록과 함께 `main` 에 합칠지 묻기.
