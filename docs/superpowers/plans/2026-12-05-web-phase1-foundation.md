# 웹 버전 1단계 — 바탕 (클라우드 v3.0.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 클라우드 서버를 "마인크래프트 계정 하나 = 사용자"에서 "회원(마이크로소프트 로그인) + 계정 여러 개 + 라이센스(키·입금 확인)"로 바꾸고, 약관·운영자 화면·클라우드 전용 릴리스·백업까지 갖춰 노트북에서 돈을 받고 열 수 있는 바탕을 만든다.

**Architecture:** 지금의 `cloud/`(Kotlin, `com.sun.net.httpserver`, JSON 파일 저장)를 그대로 키운다. 회원·라이센스·입금·판매 설정은 새 파일(`Members.kt`·`Ledger.kt`·`Keys.kt`·`License.kt`·`Deposits.kt`·`Site.kt`·`LoginFlow.kt`)로 두고, 새 HTTP 경로는 `HttpApi` 의 확장 함수 파일(`HttpLogin.kt`·`HttpLicense.kt`·`HttpAdmin.kt`)로 나눈다. 이용 기간이 바뀌는 모든 일은 덧붙이는 기록 파일(`data/ledger.jsonl`)에 먼저 쓰고 회원 파일을 고치며, 켤 때 기록 파일로 맞춘다. 웹은 빌드 도구 없는 ES 모듈로 나눈 뒤 화면을 더한다.

**Tech Stack:** Kotlin/JVM 17, `com.sun.net.httpserver`, Gson, MinecraftAuth 5.0.2, `java.net.http.HttpClient`(토큰 요청), 순수 JS(ES 모듈), PC 하네스(`tools/corebuild`), Playwright, GitHub Actions, bash(systemd·openssl).

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` (6.1~6.5, 6.7~6.9, 7절 "1단계 — 바탕")

## Global Constraints
- 클라우드 버전 `jamsucloud.version=3.0.0` (앱 버전 `jamsuham.version` 과 따로). **`Wire.API` 는 1 그대로, `LinkCrypto.LINK_VERSION` 그대로, `CloudEntry` 는 바꾸지 않는다** — 서버별 계정은 `CloudEntry` 밖(서버 파일의 항목 옆 `account`, 세션 묶음의 `entry` 옆 `account`, PUT 본문의 `account`).
- 키만 더한다: `hello` 는 지금의 `account`(회원의 계정 하나, 지금 모양) 를 남기고 `member`·`accounts` 를 더한다. `me` 도 같다.
- 회원 한도: `maxAccountsPerMember=5`, `maxSessionsPerMember` 기본 2(예전 이름 `maxSessionsPerAccount` 도 읽음), `maxServersPerMember` 기본 20(예전 이름 `maxServersPerAccount` 도 읽음), `lapseDeleteDays=7`, `admins=`(마인크래프트 UUID, 쉼표).
- 키 `JAMSU-XXXX-XXXX-XXXX` (Crockford Base32 `0123456789ABCDEFGHJKMNPQRSTVWXYZ` 12자 = 60비트, `SecureRandom`). 틀린 키: 회원당 10분에 10번, IP 당 10분에 20번 → 429.
- 기간: `licenseUntil = max(지금, licenseUntil) + 일수 × 86_400_000`, 무기한 = `MemberRec.FOREVER`(`Long.MAX_VALUE`, 웹에는 `forever: true` + `until: null`). 시각은 epoch ms 로 저장, 화면은 한국 시간(`Asia/Seoul`).
- **기간을 바꾸는 일은 `License` 의 잠금 하나 안에서: 기록 파일에 한 줄 쓰고 fsync → 회원 파일 저장. 같은 근거(`ref`)는 한 번만.** 근거: `key:<키>`, `dep:<입금 번호>`, `admin:<요청 번호>`.
- 로그인: 인증 코드 + PKCE(S256) + state, 돌아올 주소 `publicUrl + "/api/login/callback"`, 범위 `XboxLive.signin offline_access`, `prompt=select_account`, 개인 계정용 `consumers`, state 10분·한 번만, state 쿠키 `SameSite=Lax`, 콜백은 302 가 아니라 200 + `<meta http-equiv="refresh">`. 비밀값 없음(공개 클라이언트). 기기 코드 로그인은 `publicUrl` 이 비어 있을 때만. `login/transfer` 는 410 `use_web`.
- 약관: `TERMS_VERSION = 1`. 동의 전에는 `info`·`site`·`login/*`·`me`·`terms`·`logout`·`DELETE account` 말고 모두 403 `terms_required`(실시간 연결 포함). 나이 선택지 글자 그대로: "만 19세 이상" / "만 14~18세 — 보호자(법정대리인)의 동의를 받았습니다" / "만 14세 미만"(→ 가입하지 않고 받은 정보를 바로 지움).
- 모든 화면 아래: "마인크래프트 공식 제품이 아니며 Mojang·Microsoft 와 관련이 없습니다" + 이용 약관·개인정보처리방침 링크 + 사업자 정보(빈 칸은 숨김).
- 릴리스: 클라우드는 `cloud.yml` 이 `cloud-N` 으로 `--latest=false` + SHA-256 파일. `build.yml` 은 `paths-ignore`(`cloud/**`, `docs/**`, `tools/test-server/cloud/**`, `**.md`)를 두고 `jamsu-cloud.zip` 을 더 만들지 않는다.
- 하지 않는 것: 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 회원·노드별로 나누기, `data/` 를 암호화 없이 내보내기, 토큰·인증 코드·PKCE 값·비밀값을 로그에 찍기, 앱(`app/`)·엔진(`core/`) 동작 바꾸기.
- 웹: ES 모듈, 평평한 파일 이름(`[A-Za-z0-9_.-]+`), CSP 는 지금 그대로. 화면 글은 한국어 존댓말 + `t(ko, en)`. 저장 파일은 `writeAtomic`.
- 시험은 Windows 의 Git Bash 에서 돈다. 하네스 = `tools/corebuild/harness/build/install/harness/bin/harness <모드>` (`RESULT <모드> n/n` 이 나오면 통과).
- 커밋은 `web-version` 브랜치에만, 끝줄 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. **푸시·main 합치기는 사용자가 정한다.**

### 공통 절차
- **A. 서버 없이 도는 시험**: `./gradlew -p tools/corebuild :harness:installDist` 뒤 `harness wire`·`chatlimit`·`sched`·`linkcrypto`·`linknet`·`nodeunit` (+ 이 계획에서 생기는 `members`·`webapi`·`license`).
- **B. 시험 MC 서버 + 클라우드 서버**: `./gradlew -p tools/corebuild :cloud:installDist :harness:installDist` → `tools/test-server` 에서 `node server.js 1.21.4 25570 stay` · `25571 dupe` · `25572 walk` → 빈 폴더 `$HARNESS_TMP/cloudtest/` 에 `cloud.properties` = `port=18787` `premiumMode=open` `allowPrivateTargets=true` `maxAccountsPerTarget=2` → `JAVA_OPTS=-Djamsu.devLogin=true cloud/build/install/jamsu-cloud/bin/jamsu-cloud $HARNESS_TMP/cloudtest/cloud.properties` → `harness cloud http://127.0.0.1:18787 25570 25571 25572`, `node tools/test-server/cloud/web-test.js <스크린샷 폴더> 25572`, `node tools/test-server/cloud/web-touch-test.js <스크린샷 폴더> 25572`. **돌릴 때마다 `cloudtest/data` 를 지운다.** 서버가 켜진 채 `installDist` 하지 않는다(jar 가 바뀌어 응답이 깨짐).
- **C. 여러 대**: `./gradlew -p tools/corebuild :cloud:installDist` → `harness cloudnode cloud/build/install/jamsu-cloud 25570 25572`.

## Review Focus
1. **다른 회원이 잠수 중인 계정을 연결해 가져갈 때** — 옛 회원 쪽 잠수는 그 자리에서 끝나고 다시 로그인 정보를 받아 가지 못해야 한다(남의 계정으로 잠수가 이어지면 안 됨). → Task 4 의 `nodeunit` 항목 "잠수 중인 계정을 다른 회원이 가져감".
2. **콜백 주소를 다시 열거나, 10분이 지났거나, 다른 브라우저에서 열 때** — 로그인되지 않고 `login_error=state` 로 돌아가야 하며, 진짜 브라우저의 로그인은 그대로 끝낼 수 있어야 한다. → Task 5 의 `webapi` 항목 "쿠키 없음·다른 쿠키·다시 열기·만료".
3. **기록 파일에 쓴 직후 서버가 꺼질 때** — 다시 켜면 회원의 기간·키·입금 상태가 기록 파일과 같아지고, 같은 키·입금이 두 번 반영되지 않아야 한다. → Task 7 의 `license` 항목 "기록 뒤 꺼짐", Task 8 의 `webapi` 항목 "입금 확인 뒤 꺼짐".
4. **두 회원이 같은 키를 동시에 넣을 때** — 한 명만 성공하고 기록 파일에 그 키 줄이 하나만 있어야 한다. → Task 7 의 `license` 항목 "동시에 같은 키".
5. **잠수·자리 대기·멈춰 둠 상태에서 이용 기간이 끝날 때** — 모두 멈추고 "잠수 중" 표시가 지워져 다시 켜도 이어 접속하지 않으며, 7일 뒤 로그인 정보·서버 목록만 지우고 회원·기록·키·입금은 남아야 한다. → Task 7 의 `license` 항목 "기간 끝 — 잠수·대기·멈춤".

## 이 계획에서 정한 것 (설계에 없던 것 — 사용자 확인용)
1. **설계 6.1 과 다름**: 설계는 옛 데이터를 옮길 때 "이용 기간은 `premium.txt` 의 기간으로" 라고 적었지만, 이 계획은 그 기간을 `licenseUntil` 에 복사하지 않는다. 그 명단은 v3 에서도 "무료 이용권"으로 그대로 통하므로 쓸 수 있는 기간은 같고, 두 군데에 적어 두면 명단에서 지워도 이용권이 남는다.
2. 계정을 다른 회원이 가져가서 계정이 0개가 된 회원도 남는다. 그 회원의 로그인된 기기는 그대로라 다른 계정을 추가해 남은 기간을 쓸 수 있고, 운영자 회원 목록에 "계정 0개"로 보인다.
3. 정지는 잠수만 막는다 — 정지 중에는 7일 삭제 시계가 돌지 않는다(남은 기간이 있는 사람의 서버 목록을 지우지 않게).
4. 이용권과 무료 명단을 둘 다 가진 회원의 동시 잠수 수는 큰 쪽.
5. 입금 요청 번호는 `D1`, `D2`… (은행 앱과 맞춰 보기 쉽게). 대기 중인 요청은 사용자가 취소할 수 있다.
6. 운영자의 연장·기간 지정·정지는 화면이 만든 요청 번호(`ref`)를 붙여 두 번 눌러도 한 번만 반영된다.
7. 기간이 바뀌면 그 회원의 화면에 실시간 소식(`license`)을 보낸다 — 입금을 확인하면 새로고침 없이 기한이 바뀐다.
8. 콜백의 결과는 `/#login_error=<코드>`·`/#linked=<닉네임>[&moved=1]` 로 돌려보낸다(주소의 `#` 뒤는 프록시 기록에 남지 않는다).
9. 시험 모드(`-Djamsu.devLogin=true`)에서만 가짜 마이크로소프트 주소와 `dev:<닉네임>` 토큰을 받는다 → 돌아오는 방식의 로그인을 회원이 만들어지는 데까지 자동으로 시험한다.
10. 돌아오는 방식이 공개 클라이언트로 되는지는 Azure 앱에 `http://localhost:18800/api/login/callback` 도 등록해 **사용자 PC 에서 먼저** 확인한다(노트북 배포 전). 안 되면 Task 5b(비밀값 방식).
11. 업데이트 스크립트는 덮어쓰기 전에 백업부터 만든다. 백업은 `openssl` AES-256 + 비밀번호 파일, 14개 보관. 되살리기도 스크립트(`restore.sh`)로.
12. `cloud.yml` 은 서버 없이 도는 하네스 시험을 통과해야 릴리스한다.
13. 로그인 기록 줄을 `로그인: 이름 (uuid)` 로 바꾼다(운영자가 `admins=` 에 넣을 UUID 를 거기서 복사 — 설계 6.3).
14. 설계 6.3 은 "회원마다 잠금" 이라고 적었지만, 기간을 바꾸는 일은 **잠금 하나**(`License`)로 묶는다 — 회원마다 잠그면 서로 다른 두 회원이 같은 키를 동시에 넣는 것을 막지 못한다(Review Focus 4). 수백 명 규모라 느려지지 않는다.
15. 설계 6.8 은 새 항목을 `harness cloud` 에 더한다고 적었지만, 회원·로그인·약관·키·입금·운영자 항목은 **서버 없이 도는 새 모드 `webapi`** 에 넣는다(시험 MC 서버가 필요 없어 `cloud.yml` 에서 릴리스 전에 돌릴 수 있다). `harness cloud` 에는 회원 키·약관 동의만 더한다.

## 파일 구조
| 파일 | 맡는 일 | 작업 |
|---|---|---|
| `cloud/.../DataStore.kt` | 회원·계정·기기·서버 목록 저장 (`members/`, `accounts/`, `servers/<회원>.json`, `tokens.json`) | 2, 3 |
| `cloud/.../Migration.kt` (새) | v2 → v3 데이터 옮기기 (한 번, 다시 돌려도 그대로) | 2 |
| `cloud/.../Members.kt` (새) | 로그인(signin)·계정 연결·옮기기·해제·탈퇴·약관 동의, `TERMS_VERSION` | 3, 4, 6 |
| `cloud/.../CloudApp.kt` (새) | 모든 부품을 만들고 켜고 끄기 (`Main` 과 하네스가 같이 씀) | 3 |
| `cloud/.../Sessions.kt` | 회원 단위 허브(`MemberHub`), 서버별 계정, 시작 규칙, 기간 끝 처리 | 3, 4, 7 |
| `cloud/.../Http.kt` | 라우터·인증·약관 관문 (새 경로는 아래 확장 파일로) | 3~8 |
| `cloud/.../LoginFlow.kt` (새) | 돌아오는 방식 로그인 (state·PKCE·토큰 요청) | 5 |
| `cloud/.../HttpLogin.kt` (새) | `login/start`·`login/callback` | 5 |
| `cloud/.../Site.kt` (새) | 판매 설정 `data/site.json` (요금제·계좌 안내·사업자 정보·공지) | 6, 8 |
| `cloud/.../Ledger.kt` · `Keys.kt` · `License.kt` (새) | 기록 파일 · 키 · 이용 기간 판단과 변경 | 7 |
| `cloud/.../Deposits.kt` (새) | 입금 요청 `data/deposits.json` | 8 |
| `cloud/.../HttpLicense.kt` · `HttpAdmin.kt` (새) | 이용권·입금 API · 운영자 API | 8 |
| `cloud/src/main/resources/web/*.js` | `app.js` → `ui`·`state`·`api`·`login`·`chat`·`move`·`session`·`account`·`main` + `terms`·`license`·`admin`·`legal` | 1, 4~6, 9 |
| `web/terms-ko.html` 등 4개 (새) | 이용 약관·개인정보처리방침 (한국어·영어) | 6 |
| `tools/corebuild/harness/.../MembersTest.kt` · `WebApiTest.kt` · `LicenseTest.kt` (새) | `harness members`·`webapi`·`license` | 2, 3~8, 7 |
| `tools/test-server/cloud/web-admin-test.js` (새) | 이용권·운영자 화면 Playwright | 9 |
| `cloud/guide/update.sh`·`backup.sh`·`restore.sh` (새), `.github/workflows/cloud.yml` (새) | 노트북 업데이트·백업·되살리기, 클라우드 전용 릴리스 | 10 |

---

### Task 0: (사용자와 함께, 코드 없음) 노트북 실제 로그인 · 웹 전용 Azure 앱 · 모장 신청

Task 1~4 는 이것을 기다리지 않는다. Task 5 의 확인 지점은 0.2 가, Task 11 은 0.3 의 승인이 필요하다.

- [ ] **0.1 노트북에서 실제 마이크로소프트 로그인 (지금 릴리스 그대로, 설계 7절 0번)**
  - 사용자: 노트북에 자바 17(`java -version`), 빌드 #91 의 `jamsu-cloud.zip` 을 `/opt/jamsu-cloud` 에 풀기. `cloud.properties` 에 `msClientId=9f60141c-29ac-4d71-8fa1-f89e32a085e7`(지금 앱 ID — 0번 확인에만), `clientIpHeader` 를 쓰는 프록시에 맞춤. `bin/jamsu-cloud grant <자기 닉네임>` → 서버 켜기 → 웹에서 기기 코드 로그인 → 실제 마인크래프트 서버에 잠수 → 채팅이 보이면 통과.
  - 실패하면 로그 마지막 50줄을 받아 원인을 본다(MS → Xbox → 마인크래프트 중 어디서 막혔는지).
  - 이때 노트북 사실을 받아 메모리에 적는다: 배포판·메모리·자바, 프록시 종류, 하위 도메인, SSH 로 들어가도 되는지, 노트북에서 MC 서버도 도는지(설계 8절 1번).
- [ ] **0.2 웹 전용 Azure 앱 (사용자, 순서는 `docs/MS_LOGIN.md` ① 과 같은 디렉터리에서)**
  - 새 등록: 이름 `Jamsucraft Web`, "개인 Microsoft 계정만". 플랫폼 **"모바일 및 데스크톱 애플리케이션"** 에 리디렉션 URI 두 개: `https://<하위 도메인>/api/login/callback`, `http://localhost:18800/api/login/callback`(PC 에서 먼저 확인용).
  - 인증 → "퍼블릭 클라이언트 흐름 허용" = 예. **비밀값(클라이언트 암호)은 만들지 않는다.** 애플리케이션(클라이언트) ID 를 적어 둔다.
  - 포털이 https 주소를 그 플랫폼에 받아 주지 않으면 그 화면 문구를 받아 둔다 → Task 5b 판단에 쓴다.
- [ ] **0.3 모장 승인 신청 (사용자)**: `https://aka.ms/mce-reviewappid` 에 0.2 의 ID. 설명은 "브라우저에서 쓰는 마인크래프트 자바 에디션 채팅·잠수(AFK) 서비스, 운영자의 서버에서 이용자가 고른 서버에 정품 계정으로 접속" + 월 이용권으로 운영한다는 것도 숨기지 않고 적는다(나중에 문제가 되면 승인이 취소될 수 있음). 연락 이메일 jamsucraft@naver.com.
- [ ] **0.4 (저)** 받은 client ID·노트북 사실을 메모리(`project-web-version.md`)에 적는다(client ID 는 비밀이 아님).

---

### Task 1: 웹 화면을 ES 모듈로 나누기 (동작 그대로)

**Files:**
- Delete: `cloud/src/main/resources/web/app.js`
- Create: `cloud/src/main/resources/web/ui.js`, `state.js`, `api.js`, `login.js`, `chat.js`, `move.js`, `session.js`, `account.js`, `main.js`
- Modify: `cloud/src/main/resources/web/index.html` (`<script src="app.js">` → `<script type="module" src="main.js"></script>`)
- Test: `tools/test-server/cloud/web-test.js`, `web-touch-test.js` (고치지 않음 — 그대로 통과해야 함)

**Interfaces:**
- Produces (모듈별 export — 지금 `app.js` 의 함수를 이름 그대로 옮긴다):
  - `ui.js`: `$`, `el`, `t`, `isEnglish()`, `setEnglish(on)`, `applyLang`, `toast`, `dialog`, `closeDialog`, `actions`, `confirmBox`, `messageBox`, `copyText`, `hhmm`, `duration`, `bytes`, `plain`
  - `state.js`: `state`, `ACTIVE`, `isActive`, `addressKey`
  - `api.js`: `api(method, path, body)`, `act(fn)`, `onLoginRequired(cb)` (`act` 가 401 일 때 부르는 것 — 지금은 `showLogin` 을 직접 부름. 순환 import 를 피하려고 `main.js` 가 등록)
  - `login.js`: `showLogin(errorText)`, `loginErrorText(e)`, `wireLogin()` (안에 `startMsLogin`·`devLogin`)
  - `chat.js`: `MAX_LINES`, `addLine`, `lineNode`, `appendSpans`, `clickAction`, `readable`, `sendChat`, `suggest`
  - `move.js`: `mv`, `renderMove`, `moveStop`, `wireMove`
  - `session.js`: `startStream`, `stopStream`, `onHello`, `upsertSession`, `renderAccount`, `renderList`, `select`, `renderSession`, `renderSessionHead`, `renderTabs`, `showTab`, `renderPlayers`, `renderStatus`, `renderDeath`, `renderMenuNotice`, `openMenu`, `addRule`, `toggle`, `start`, `editServer`
  - `account.js`: `accountDialog`
  - `main.js`: `enter`, `wire`, `boot` — 파일 끝에서 `boot()` 를 부르는 것이 **유일한 최상위 실행**(다른 모듈은 선언만. 서로 부르는 함수는 실행 중에만 부르므로 순환 import 가 안전하다)

- [ ] **Step 1: 지금 상태로 시험을 돌려 기준을 잡는다**
  Run: 공통 절차 B 의 `web-test.js`
  Expected: `RESULT web 23/23`
- [ ] **Step 2: 위 표대로 옮기고 `app.js` 를 지운다.** 글자·CSS·서버 코드는 바꾸지 않는다. `index.html` 의 `<script>` 한 줄만 바꾼다.
- [ ] **Step 3: 시험** — 공통 절차 B 의 `web-test.js`, `web-touch-test.js`
  Expected: `RESULT web 23/23`, 터치 시험 실패 0, "브라우저 오류 없음" 통과
- [ ] **Step 4: Commit** — `git add cloud/src/main/resources/web && git commit -m "웹(v3): app.js 를 ES 모듈로 나눔 (동작 그대로)"`

---

### Task 2: 회원 저장소와 옛 데이터 옮기기 (`harness members`)

이 작업은 **더하기만** 한다(아직 아무도 부르지 않음 → 기존 시험에 영향 없음). 연결은 Task 3.

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt`
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Migration.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/MembersTest.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (모드 표에 `"members" -> ok = membersTest()`)

**Interfaces:**
- Produces:
  ```kotlin
  data class MemberRec(
      val id: String, val createdAt: Long, val lastLoginAt: Long, val name: String,
      val termsVersion: Int = 0, val termsAt: Long? = null,
      val ageGroup: String? = null, val ageAt: Long? = null,      // "adult" | "minor_consent"
      val licenseUntil: Long? = null, val sessions: Int = 0,
      val suspended: Boolean = false, val suspendReason: String? = null,
      val lapsedAt: Long? = null, val ledgerSeq: Long = 0,
  ) { companion object { const val FOREVER = Long.MAX_VALUE } }
  // AccountRec 끝에 + val memberId: String? = null      TokenRec 끝에 + val memberId: String? = null
  class ServerFile(..., val accounts: HashMap<String, String> = HashMap())   // 서버 id → 마인크래프트 uuid
  // DataStore (새 함수):
  fun member(id: String): MemberRec?
  fun allMembers(): List<MemberRec>
  fun saveMember(m: MemberRec)                 // members/<id>.json, writeAtomic
  fun accountsOf(memberId: String): List<AccountRec>   // createdAt 오름차순
  object Migration {
      data class Report(val members: Int, val serverFiles: Int, val tokensDropped: Int, val backupDir: java.io.File?)
      fun run(store: DataStore, dataDir: java.io.File): Report
  }
  ```
  - 회원 id = `randomId()`. `servers(key)`·`saveServers(key)` 는 항목 JSON(`Wire.entry`) 옆에 `"account"` 를 읽고 쓴다(`ServerFile.accounts`).
  - 설계 6.1 의 `settings`(6단계 화면 설정)는 이 단계에서 넣지 않는다 — Gson 은 없는 칸을 기본값으로 읽으므로 6단계에서 더해도 된다.

- [ ] **Step 1: 시험을 쓴다** — `MembersTest.kt` 의 `fun membersTest(): Boolean` (`Checks("members")`, 임시 폴더 `$TMP/members-*`). v2 데이터는 파일을 직접 써서 만든다: `accounts/A.json`(memberId 없음, lapsedAt=123)·`accounts/B.json`, `servers/<A uuid>.json`(h1·h2, running=[h1]), `tokens.json`(A 의 web 토큰, B 의 app 토큰, 없는 계정의 web 토큰), 깨진 `accounts/C.json`.
  ```kotlin
  check("회원 저장·다시 읽기", DataStore(dir).member(m.id) == m)
  check("accountsOf: 그 회원 계정만, 만든 순서", store.accountsOf(m.id).map { it.uuid } == listOf(a1, a2))
  check("서버 파일의 서버별 계정 저장·읽기", DataStore(dir).servers(k).accounts["h1"] == uuidA)
  check("서버별 계정을 적어도 항목은 그대로", Wire.parseEntry(saved.entries[0]) == entry)
  val r = Migration.run(store, dir)
  check("옮기기: 계정마다 회원 하나", r.members == 2 && accA.memberId != accB.memberId && memberA.name == "Alpha")
  check("옮기기: lapsedAt 이 회원으로", memberB.lapsedAt == 123L)
  check("옮기기: 서버 목록이 회원 파일로", sf.entries.keys == setOf("h1","h2") && sf.accounts == mapOf("h1" to uuidA, "h2" to uuidA) && sf.running == setOf("h1"))
  check("옮기기: 옛 서버 파일 없음", !File(dir, "servers/$uuidA.json").exists())
  check("옮기기: 앱 토큰·주인 없는 토큰 지움, 웹 토큰은 회원으로", tokens.size == 1 && tokens[0].memberId == memberA.id)
  check("옮기기: backup-v2-* 에 원래 파일", backup.resolve("accounts/A.json").exists() && backup.resolve("tokens.json").exists())
  check("옮기기: 깨진 계정 파일이 있어도 끝까지", r.members == 2)
  check("다시 돌려도 그대로", Migration.run(store2, dir) == Migration.Report(0, 0, 0, null) && filesBefore == filesAfter)   // 경로 → 내용 맵
  check("중간에 꺼진 뒤 다시: 중복 없이 마저", /* A 는 memberId 있음 + 회원 파일에 h1 만 + 옛 servers/A.json 에 h1·h2 */ sf.entries.keys == setOf("h1","h2") && !old.exists())
  check("premium.txt 는 건드리지 않음", premiumBefore == premiumAfter)
  ```
- [ ] **Step 2: 실패 확인** — `./gradlew -p tools/corebuild :harness:installDist` → 컴파일 오류(`MemberRec`·`Migration` 없음)
- [ ] **Step 3: 구현** — `DataStore.kt` 에 위 함수·필드, 시작할 때 `members/*.json` 을 읽어 둔다(깨진 파일은 경고 후 건너뜀). `Migration.run` 순서(다시 돌려도 같은 결과가 나오게 이 순서를 지킨다):
  1. 할 일이 없으면(`memberId` 없는 계정 없음, 계정 uuid 이름의 `servers/*.json` 없음, `memberId` 없는 토큰 없음) `Report(0,0,0,null)`.
  2. `backup-v2-*` 폴더가 아직 없으면 `data/backup-v2-<yyyyMMdd-HHmmss>/` 에 `accounts/`·`servers/`·`tokens.json` 복사.
  3. `memberId` 없는 계정마다(만든 순서): `MemberRec(id=randomId(), createdAt, lastLoginAt, name=계정 이름, lapsedAt=계정 lapsedAt)` 저장 → 계정에 `memberId` 저장. **`premium.txt` 기간은 옮기지 않는다**(이 계획에서 정한 것 1).
  4. 모든 계정에 대해 `servers/<uuid>.json` 이 있으면: 회원 파일에 없는 항목만 더하고(`accounts[id] = uuid`, running 이면 running) 회원 파일 저장 → 옛 파일 지움 → 캐시에서 옛 키 제거.
  5. `memberId` 없는 토큰: `kind == "app"` 이면 지움, 아니면 그 계정의 `memberId`, 계정이 없으면 지움 → `tokens.json` 한 번 저장.
  6. `Log.i("v3 데이터 옮기기: 회원 N명, 서버 목록 N개, 지운 기기 N개 (백업: …)")`
- [ ] **Step 4: 시험** — `harness members` → `RESULT members n/n`, 공통 절차 A 의 기존 모드 그대로 통과
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 회원 저장소와 v2 데이터 옮기기 (harness members)"`

---

### Task 3: 서버를 회원 기준으로 (로그인 = 회원, `harness webapi` 시작)

계정 하나짜리 회원으로 지금과 같은 결과가 나오게 한다. 여러 계정은 Task 4.

**Files:**
- Modify: `DataStore.kt` (기기·서버 목록을 회원 기준으로), `MsAuth.kt`, `Sessions.kt`, `Http.kt`, `Config.kt`, `Main.kt`
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Members.kt`, `CloudApp.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/WebApiTest.kt`; Modify: `Harness.kt`(모드 `webapi`, `cloud` 항목 추가), `CloudNodeUnitTest.kt`
- Modify(필요할 때만): `web/session.js`·`account.js` — `hello`·`me` 의 `account` 키를 남기므로 고칠 것이 없어야 한다

**Interfaces:**
- Consumes: Task 2 의 `MemberRec`, `DataStore.member/saveMember/accountsOf`, `Migration.run`
- Produces:
  ```kotlin
  // DataStore (바뀌는 것)
  fun issueToken(memberId: String, uuid: String, kind: String, label: String): Pair<String, List<String>>  // 회원당 최근 10개
  fun revokeDevice(memberId: String, id: String): String?
  fun tokensOf(memberId: String): List<TokenRec>
  fun deleteMember(id: String)          // members/<id>.json, servers/<id>.json, 그 회원의 기기 전부
  fun deleteAccount(uuid: String)       // 계정 파일만 (서버 목록·기기는 회원 것)
  fun runningAtBoot(): List<Pair<String, String>>   // (회원 id, 서버 id)
  // 시작할 때 토큰은 memberId 가 있는 회원의 것만, memberId 없는 것은 계정이 있으면 남김(옮기기가 처리)
  // MsAuth
  fun seal(manager: JavaAuthManager): String
  fun devProfile(name: String): Profile                       // 닉네임 검사 + 오프라인 uuid (devLogin 일 때만)
  fun <T> withAccountLock(uuid: String, block: () -> T): T    // credentials·deleteAccount 와 같은 잠금
  fun credentials(uuid: String, memberId: String, forceRefresh: Boolean): JoinCredentials  // 계정의 memberId 가 다르면 AuthException
  internal fun finish(manager: JavaAuthManager): Pair<JavaAuthManager, Profile>           // private → internal (Task 5 가 씀)
  // saveLogin·devLogin 은 지운다 (Members 로)
  // Members
  class Members(config: Config, store: DataStore, auth: MsAuth, sessions: SessionManager) {
      fun signin(profile: MsAuth.Profile, sealed: String?, dev: Boolean): MemberRec   // 붙어 있는 회원, 없으면 새 회원
      fun leave(member: MemberRec)                                                     // 회원 탈퇴
  }
  // CloudApp
  class CloudApp(val config: Config) {
      val store: DataStore; val premium: Premium; val auth: MsAuth; val scheduler: Scheduler
      val sessions: SessionManager; val members: Members; val http: HttpApi; val link: MasterLink?
      fun start()   // Migration.run → http.start → link?.start → sessions.resumeAtBoot
      fun stop()    // http.stop → sessions.shutdown → link?.stop
  }
  // SessionManager (계정 uuid → 회원 id)
  class MemberHub(val memberId: String)      // AccountHub 이름 바꿈
  // SessionBox + @Volatile var account: String?   (이 서버에서 쓸 마인크래프트 uuid, null = 계정 연결 필요)
  fun hub(memberId: String): MemberHub
  fun attach(member: MemberRec, sub: Subscriber, since: Long?)
  fun detach(memberId: String, sub: Subscriber); fun closeSubs(memberId: String, tokenHash: String?)
  fun notify(memberId: String, type: String, data: JsonObject)
  fun putEntry(memberId: String, entry: CloudEntry, account: String?): String?   // account null = 있던 값, 새 서버면 회원의 첫 계정
  fun deleteEntry(memberId: String, id: String): Boolean
  fun start(member: MemberRec, id: String, force: Boolean, note: String? = null): StartResult
  fun stop/chat/move/menuClick/menuClose/clearDeath/suggest(memberId: String, id: String, …)
  fun stopAll(memberId: String, why: String?)
  fun dropMember(memberId: String)           // dropAccount 이름 바꿈
  fun wipeServers(memberId: String)          // 서버 목록 전부 지움 (기간 끝 7일 — 이 작업에서 씀)
  fun presenceOf(memberId: String): JsonArray; fun presenceChanged(memberId: String)
  fun memberJson(m: MemberRec): JsonObject   // {id, name, createdAt}  (Task 6·8·9 가 키를 더함)
  fun accountJson(acc: AccountRec, m: MemberRec): JsonObject   // 지금 모양 {uuid, name, premium, premiumUntil, dev}
  fun accountsJson(memberId: String): JsonArray               // [{uuid, name, dev, needsLogin}]
  // Http: class HttpApi(app: CloudApp) — 부품은 app.store·app.sessions 처럼 읽는다 (작업마다 생성자를 늘리지 않으려고)
  //       data class Who(val token: TokenRec, val member: MemberRec, val account: AccountRec?, val viaCookie: Boolean)
  //       account = 토큰의 uuid 계정이 아직 이 회원 것이면 그것, 아니면 회원의 첫 계정
  // Config: maxSessionsPerMember, maxServersPerMember (예전 이름도 읽음)
  ```

동작:
- `Members.signin`: `synchronized(this)` + `auth.withAccountLock(uuid)`. 계정이 있고 그 회원이 있으면 계정(이름·`auth`·`lastLoginAt`)과 회원 `lastLoginAt` 갱신, 아니면 새 회원(`name` = 닉네임) + 계정(`memberId`). 시험 계정은 `auth = null, dev = true`. **이용 기간이 없어도 로그인된다**(402 를 없앰). `Log.i("로그인: ${profile.name} (${profile.uuid})")`.
- `Members.leave`: 계정마다 `auth.deleteAccount(uuid)` → `store.deleteMember(id)` → `sessions.dropMember(id)` → `Log.i("회원 탈퇴: 이름 (id)")`. 기록·입금·키는 남긴다(Task 7~8 에서 생김).
- `startBlock(h, member, box, force)` 순서: 이용 가능(`premiumMode=open` 이거나 회원의 계정 하나가 `premium.txt` 에 있음 — Task 7 에서 `License` 로 바뀜) → `box.account` 없음 = `Bad("이 서버에서 쓸 마인크래프트 계정을 서버 설정에서 골라 주세요")` → 그 계정이 없거나 다른 회원 것 = 같은 문구 → `auth == null && !dev` = `Bad("${이름} 계정의 로그인 정보가 없습니다. 계정 창의 [계정 추가]에서 같은 계정으로 다시 로그인해 주세요")` → 주소 없음 → `presence.holder(계정, 주소)` → **같은 계정 + 같은 주소**가 이미 잠수 중 → 다른 클라이언트 30분 → 회원의 잠수 수 ≥ `maxSessionsPerMember` → 전체 → 서버별 계정 수(전체 합계 그대로).
- `launch`: `LaunchRequest(randomId(), box.account!!, entry)`, `hooks.credentials` 는 지금의 살아 있는지 확인 뒤 `auth.credentials(box.account, h.memberId, force)`. 배정 로그는 계정 이름.
- `boxJson` 에 `"account" to box.account` (`entry` 옆). `presenceJson`: 상자마다 `box.account` 로, 앱 표시는 회원의 모든 계정의 것(`"account"` 키 더함). `presence.sweep()` 이 돌려준 계정 uuid → `store.account(uuid)?.memberId` 로 `presenceChanged`.
- `helloJson(h, member)`: `api, version, serverTime, account(첫 계정 또는 Who.account, 없으면 null), member, accounts, limits{sessions, servers}, sessions, presence`.
- `tick` 5분: 회원이 없는 허브는 `dropMember`. 회원마다: 이용 가능이면 `lapsedAt` 지움, 아니면 `stopAll(id, "프리미엄 기간이 끝나 클라우드 잠수를 멈췄습니다")` + `lapsedAt` 적기, 7일이 지났으면 계정마다 `auth = null`(잠금 안, 시험 계정 제외) + `wipeServers(id)` — 회원·프로필은 남긴다(설계 6.2). 지운 것이 있을 때만 로그 한 줄.
- `Http`: `who()` = 토큰 → 회원 → `Who` (회원 없음 = 401; 토큰 계정이 시험 계정인데 `devLogin` 이 꺼져 있으면 401). `login/dev` = `members.signin(auth.devProfile(name), null, true)` → `issue`. 기기 코드 결과 = `members.signin(profile, auth.seal(manager), false)`. **`login/transfer` = 410 `use_web` "웹에서 로그인해 주세요. 클라우드 잠수는 이제 웹(브라우저)에서 씁니다"**. `logout`·`devices/{id}/revoke`·`events`·`presence`(보고는 `w.token.uuid` 로)·`servers/*` 는 `w.member.id`. `DELETE account` = `members.leave`. `me` = `{member, account, accounts, devices, limits{sessions, servers}}`. `issue(ex, member, account, kind, device)` 는 `newDevice` 를 회원에게.
- `Main`: 로그는 그대로 두고 부품 만들기·켜기·끄기를 `CloudApp` 으로. `grant`/`revoke` 명령은 그대로.

- [ ] **Step 1: 시험을 쓴다**
  - `WebApiTest.kt` 의 `fun webApiTest(): Boolean` (`Checks("webapi")`): `System.setProperty("jamsu.devLogin","true")` 뒤, 빈 포트(`ServerSocket(0)`)·임시 폴더로 `cloud.properties`(`port`, `premiumMode=open`, `allowPrivateTargets=true`)를 쓰고 `CloudApp(Config(file)).start()`. 요청은 `CloudClient`(Bearer)와 작은 `java.net.http.HttpClient` 도우미(쿠키·`Set-Cookie`·리디렉션 안 따라감), 실시간은 `CloudStream` + 이벤트를 모으는 listener.
    ```kotlin
    check("info: api 1", app.info().get("api").asInt == 1)
    check("시험 로그인 → 회원", me.getAsJsonObject("member").get("id").asString.isNotEmpty() && me.getAsJsonObject("account").get("name").asString == "ApiUser" && me.getAsJsonArray("accounts").size() == 1)
    check("같은 닉네임 다시 로그인 → 같은 회원, 기기 2개", me2.member.id == me.member.id && me2.getAsJsonArray("devices").size() == 2)
    check("다른 닉네임 → 다른 회원", meB.member.id != me.member.id)
    check("login/transfer → 410 use_web", status == 410 && code == "use_web")
    check("hello 에 account·member·accounts", hello.has("account") && hello.has("member") && hello.getAsJsonArray("accounts").size() == 1)
    check("서버 올리기 → 세션 묶음에 account", entryEvent.getAsJsonObject("session").get("account").asString == uuidApiUser)
    check("회원 탈퇴 → 401, 회원·계정·서버 파일 없음, 다른 회원은 그대로", codeOf { a.me() } == "login_required" && !memberFile.exists() && !accountFile.exists() && !serversFile.exists() && b.me() != null)
    check("v2 데이터로 켜기 → 옮겨진 회원으로 로그인, 서버 목록 그대로", /* Task 2 처럼 v2 파일을 쓴 폴더로 CloudApp 하나 더 */ meOld.member.name == "Alpha" && helloOld.sessions[0].account == uuidA)
    ```
  - `Harness.kt` `cloudTest`: 로그인 뒤 `check("me 에 member·accounts", …)`, `check("hello 에 member", …)` 를 더한다(기존 38개는 그대로).
  - `CloudNodeUnitTest.kt` `Rig`: `members` 를 만들고 `fun user(name): MemberRec { val m = members.signin(auth.devProfile(name), null, true); sessions.putEntry(m.id, CloudEntry(id="h1", …), null); return m }`, `box(m)`·`marked(m)`·`breakSaving(m)`(`servers/${m.id}.json.tmp`)·`start(m, "h1", false)` 로 바꾼다.
- [ ] **Step 2: 실패 확인** — `./gradlew -p tools/corebuild :harness:installDist` → 컴파일 오류(`CloudApp`·`Members` 없음)
- [ ] **Step 3: 구현** — 위 Interfaces·동작대로.
- [ ] **Step 4: 시험**
  - 공통 절차 A: `webapi`·`nodeunit 19/19`·나머지 그대로
  - 공통 절차 B: `harness cloud` 전부(38 + 새 항목), `web-test.js 23/23`
  - 공통 절차 C: `cloudnode 35/35`
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 회원 기준으로 — 로그인=회원, 회원 허브, 서버별 계정, 앱 연결은 use_web"`

---

### Task 4: 회원 한 명에 계정 여러 개 (연결·옮기기·해제·서버별 계정)

**Files:**
- Modify: `Members.kt`, `Sessions.kt`, `Http.kt`, `Config.kt`
- Modify: `web/account.js`, `web/session.js`, `web/state.js`, `web/style.css`
- Test: `WebApiTest.kt`, `CloudNodeUnitTest.kt`, `web-test.js`

**Interfaces:**
- Consumes: Task 3 의 `Members`, `SessionManager.putEntry(memberId, entry, account)`, `SessionBox.account`
- Produces:
  ```kotlin
  sealed class LinkResult { class Linked(val account: AccountRec, val movedFrom: String?) : LinkResult(); object TooMany : LinkResult() }
  sealed class UnlinkResult { object Done : UnlinkResult(); object NotFound : UnlinkResult(); object LastAccount : UnlinkResult() }
  fun Members.link(member: MemberRec, profile: MsAuth.Profile, sealed: String?, dev: Boolean): LinkResult
  fun Members.unlink(member: MemberRec, uuid: String): UnlinkResult
  fun SessionManager.accountGone(memberId: String, uuid: String, why: String)
  // Config: maxAccountsPerMember (기본 5, 1..20)
  // REST: POST login/dev {name, client, device, mode:"link"}  (로그인한 상태, 시험 전용) → {ok, account, moved}
  //       DELETE accounts/{uuid} → 200 | 404 not_found | 409 last_account
  //       PUT servers/{id} 본문의 "account" (이 회원의 계정이 아니면 400 bad_account "이 회원에 연결된 계정이 아닙니다")
  ```

동작:
- `link`: `synchronized(this)` + `withAccountLock`. 이미 이 회원 것 → 로그인 정보·이름만 갱신(`movedFrom = null`). 이 회원 계정이 `maxAccountsPerMember` 개면 `TooMany`(409 `limit_accounts` "마인크래프트 계정은 회원 한 명에 N개까지 연결할 수 있습니다"). 다른 회원 것이면 `memberId` 를 바꿔 저장한 뒤 `sessions.accountGone(옛 회원, uuid, "다른 회원이 이 계정을 연결해서 이 계정의 잠수를 멈췄습니다")`. 옛 회원·그 기기는 그대로 둔다(이 계획에서 정한 것 2).
- `unlink`: 이 회원 것이 아니면 `NotFound`, 마지막 계정이면 `LastAccount`(409 "마지막 계정은 연결을 해제할 수 없습니다. 회원 탈퇴를 이용해 주세요"), 아니면 `accountGone(회원, uuid, "계정 연결을 해제해서 잠수를 멈췄습니다")` → `auth.deleteAccount(uuid)`.
- `accountGone`: 그 계정을 쓰는 상자마다 `deleteEntry` 와 같은 정리(`gen = null`, `run.shutdown()`, 대기·멈춤 풀기, 이동 목록·잠수 수에서 빼기, running 표시 지움) → 상태 STOPPED + 안내 줄 → `box.account = null` → 서버 파일 저장 → `entry` 이벤트.
- 시작은 계정 기준으로 이미 Task 3 에서 됨(같은 회원의 다른 계정 둘이 같은 서버에 들어갈 수 있음 — 계정이 다르므로).

웹:
- 계정 창 "연결한 계정": 이름, `needsLogin` 이면 "다시 로그인 필요", 계정이 둘 이상일 때만 [연결 해제](확인 창). `info.loginMode === 'redirect'` 일 때만 [계정 추가] → `location.href = '/api/login/start?mode=link'`(Task 5 에서 생김 — 그 전에는 버튼이 안 보임). 시험 모드(`state.dev`)면 닉네임 칸 + [시험 계정 추가].
- 서버 설정 창: `<select>` "마인크래프트 계정"(회원 계정, 지금 값 또는 첫 계정) → PUT 본문 `account`. `input` 이 아니므로 `web-test.js` 의 입력칸 순서는 그대로다.
- 서버 목록·세션 머리: `account == null` 이면 "계정 연결 필요" 표시, 아니면 머리에 계정 이름.

- [ ] **Step 1: 시험을 쓴다**
  - `WebApiTest.kt`:
    ```kotlin
    check("계정 연결 → 2개", link(user, "ApiAlt").moved == false && me(user).accounts.size == 2)
    check("같은 계정 다시 연결 → 그대로 2개", me(user).accounts.size == 2)
    check("6번째 계정 → 409 limit_accounts", /* 3개 더 연결해 5개 */ code == "limit_accounts")
    check("PUT 에 남의 계정 → 400 bad_account", code == "bad_account")
    check("서버별 계정 고르기 → 세션 묶음의 account", entry.account == uuidApiAlt)
    check("다른 회원이 연결 → 옮겨짐", link(user2, "ApiAlt").moved && me(user).accounts.none { it.uuid == uuidApiAlt })
    check("옮겨진 계정을 쓰던 서버 → account null", lastEntry(user, "h1").get("account").isJsonNull)
    check("옮겨진 계정으로 로그인 → 새 주인 회원", me(signin("ApiAlt")).member.id == user2Id)
    check("연결 해제 → 200, 계정 파일 없음", status == 200 && !File(data, "accounts/$uuid.json").exists())
    check("마지막 계정 해제 → 409 last_account", code == "last_account")
    ```
  - `CloudNodeUnitTest.kt` — **Review Focus 1**:
    ```kotlin
    // 회원 A 가 계정 X 로 h1 잠수 중 (FakeRunner w1, online) → 회원 B 가 X 를 연결
    check("잠수 중인 계정을 다른 회원이 가져감: 옛 잠수 끝, 표시 지움", run.shutdowns > 0 && !box(A).status.state.isActive() && box(A).account == null && !marked(A))
    check("잠수 중인 계정을 다른 회원이 가져감: 옛 실행은 로그인 정보를 못 받음", throws { run.hooks.credentials(false) })
    check("잠수 중인 계정을 다른 회원이 가져감: 계정은 B 의 것", r.store.account(X)!!.memberId == B.id)
    ```
    (`FakeRunner.Run` 에 `shutdown` 횟수를 세는 `@Volatile var shutdowns = 0` 을 더한다)
  - `web-test.js`: 서버 설정 창에 계정 고르기가 보이고 지금 계정이 골라져 있는지 1개 항목.
- [ ] **Step 2: 실패 확인** — `harness webapi` → 새 항목 실패(`mode` 무시 → 새 회원이 생김 등)
- [ ] **Step 3: 구현**
- [ ] **Step 4: 시험** — 공통 절차 A(`webapi`·`nodeunit`), B(`cloud`·`web-test.js`), C(`cloudnode`)
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 회원 한 명에 계정 여러 개 — 연결·옮기기·해제, 서버별 계정"`

---

### Task 5: 돌아오는 방식의 마이크로소프트 로그인 (+ 실제 Azure 앱 확인 지점)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/LoginFlow.kt`, `HttpLogin.kt`
- Modify: `Http.kt` (도우미 `send`·`ok`·`body`·`clientIp`·`cookie`·`isHttps`·`setCookie`·`who`·`limit`·`issue` 와 필드를 `private` → `internal`, `login/start|callback` 을 `HttpLogin.kt` 로, `info` 에 `loginMode`, `publicUrl` 이 있으면 `login/device` 404), `Config.kt`(`publicUrl`), `CloudApp.kt`
- Modify: `web/login.js`, `web/account.js`, `web/main.js`
- Modify: `docs/MS_LOGIN.md` (새 절 "웹 서비스용 Azure 앱 (돌아오는 방식)" = Task 0.2·0.3 의 순서 + `publicUrl`)
- Test: `WebApiTest.kt`

**Interfaces:**
- Consumes: `MsAuth.finish`·`seal`·`devProfile`, `Members.signin`·`link`, `HttpApi.issue`
- Produces:
  ```kotlin
  class RedirectLogin(config: Config, auth: MsAuth, ttlMs: Long = java.lang.Long.getLong("jamsu.loginStateTtlMs", 600_000L)) {
      val enabled: Boolean          // publicUrl 이 쓸 수 있는 값이고 auth.msaConfig != null
      val callbackUrl: String       // publicUrl + "/api/login/callback"
      class Started(val url: String, val nonce: String)
      fun start(mode: String, memberId: String?, tokenHash: String?, ip: String): Started            // LoginException("busy")
      class Done(val mode: String, val memberId: String?, val tokenHash: String?, val profile: MsAuth.Profile, val sealed: String?, val dev: Boolean)
      fun finish(state: String?, code: String?, error: String?, nonce: String?): Done   // LoginException: state | access_denied | ms_error | no_minecraft
      fun sweep()
      internal fun ageForTest(state: String, byMs: Long)
  }
  // Config.publicUrl: 끝의 "/" 를 뗌. https:// 이거나 http://127.0.0.1·http://localhost 만 받고, 경로가 붙어 있으면(https://도메인/jamsu — 설계 6.2 "자기 호스트의 맨 위") 안 받는다. 안 받으면 경고 후 빈 값
  // info: + "loginMode": "redirect" | "device" | "none"
  // CloudApp + val redirect: RedirectLogin
  ```

동작:
- 주소: authorize `https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize`, token `…/consumers/oauth2/v2.0/token`. **`devLogin` 일 때만** `-Djamsu.msAuthorizeUrl`·`-Djamsu.msTokenUrl` 로 바꿀 수 있다.
- `start`: state = `randomToken()`, nonce = `randomToken()`(기록에는 SHA-256 만), verifier = `randomToken()`(43자), challenge = base64url(SHA-256(verifier), 패딩 없음). 대기 중인 것: IP 당 10개, 전체 2,000개(넘으면 `busy`). 주소 매개변수: `client_id, response_type=code, redirect_uri, response_mode=query, scope=XboxLive.signin offline_access, state, code_challenge, code_challenge_method=S256, prompt=select_account`.
- `finish`: state 로 찾기 → 만료(ttl) 확인 → nonce 비교(`MessageDigest.isEqual`) — **틀리면 기록을 지우지 않고** `state` → 맞으면 `remove(state, 기록)` 이 성공할 때만 계속(한 번만) → `error == "access_denied"` 면 `access_denied`, 그 밖의 `error` 나 code 없음은 `ms_error` → 토큰 요청(폼 POST, 20초): `client_id, grant_type=authorization_code, code, redirect_uri, code_verifier, scope` (**client_secret 없음**). 응답에 `access_token`·`refresh_token`·`expires_in` 이 없으면 `ms_error` → `devLogin` 이고 access 가 `dev:` 로 시작하면 `auth.devProfile(뒤)` 로 `Done(dev = true, sealed = null)` → 아니면 `JavaAuthManager.create(http).msaApplicationConfig(cfg.withRedirectUri(callbackUrl)).login(MsaToken(지금 + expires_in*1000, access, refresh))` → `auth.finish(manager)` → `Done(sealed = auth.seal(manager))`.
- `GET /api/login/start?mode=signin|link` (`HttpLogin.kt`): IP 당 10분 20번(넘으면 `rate_limited`), `enabled` 가 아니면 `not_configured`, link 면 `who()`(실패 → `login_required`). 성공: `Set-Cookie: jamsu_oauth=<nonce>; Max-Age=600; Path=/api/login; HttpOnly; SameSite=Lax[; Secure]` + 302 `Location` + `Cache-Control: no-store`. 실패는 JSON 이 아니라 아래 안내 페이지.
- `GET /api/login/callback`: IP 당 10분 30번. `jamsu_oauth` 를 지우는 쿠키를 늘 보낸다. signin → `members.signin` → 세션 쿠키(지금 `setCookie`, Strict) → 페이지 `/`. link → `store.tokenAlive(tokenHash)` 이고 그 토큰의 회원이 기록의 회원일 때만(아니면 `login_required`) `members.link` → `TooMany` 는 `limit_accounts`, `Linked` 는 `/#linked=<닉네임>`(+ 옮겼으면 `&moved=1`). `LoginException` → `/#login_error=<코드>`.
- 안내 페이지(200, `text/html`, `no-store`): `<!DOCTYPE html><html lang="ko"><meta charset="utf-8"><meta http-equiv="refresh" content="0;url=<대상>"><title>잠수크래프트</title><p>잠시만 기다려 주세요… <a href="<대상>">계속</a></p></html>`. 대상은 위 세 모양만(코드는 `[a-z_]+`, 닉네임은 URL 인코딩 + HTML 이스케이프).
- 웹: `loginMode === 'redirect'` 면 로그인 버튼 = `location.href = '/api/login/start?mode=signin'`, `'device'` 면 지금의 기기 코드. 켤 때 `location.hash` 의 `login_error` 를 로그인 화면 문구로, `linked` 는 들어간 뒤 알림 + 계정 창, 그 뒤 `history.replaceState(null, '', '/')`. 문구: `access_denied` "로그인을 취소했습니다" / `state` "로그인 시간이 지났거나 다른 브라우저에서 시작한 로그인입니다. 처음부터 다시 해 주세요" / `no_minecraft` "이 마이크로소프트 계정에서 마인크래프트 자바 에디션을 찾지 못했습니다" / `ms_error` "마이크로소프트 로그인에 실패했습니다. 잠시 뒤 다시 시도해 주세요" / `limit_accounts` / `login_required` "로그인이 풀렸습니다. 다시 로그인한 뒤 계정을 추가해 주세요" / `not_configured` "이 서버에는 마이크로소프트 로그인이 설정되어 있지 않습니다" / `rate_limited` "로그인 시도가 너무 많습니다. 10분 뒤 다시 시도해 주세요" / `busy` "로그인 요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요".

- [ ] **Step 1: 시험을 쓴다** — `WebApiTest.kt` 에 돌아오는 방식 묶음. 묶음마다 `X-Forwarded-For` 로 다른 IP 를 보내 횟수 제한이 서로 섞이지 않게 한다(127.0.0.1 에서 온 요청은 그 헤더를 믿는다). 하네스 안에 가짜 토큰 서버(`com.sun.net.httpserver`, `/token`: 받은 폼을 기록, code `code-<닉네임>` 이면 `{"access_token":"dev:<닉네임>","refresh_token":"r1","expires_in":3600}`, `code-bad` 면 400)를 띄우고, 둘째 `CloudApp` 을 `publicUrl=http://127.0.0.1:<포트>`·`msClientId=11111111-2222-3333-4444-555555555555` 로 켠다(속성 `jamsu.msAuthorizeUrl`·`jamsu.msTokenUrl` 은 켜기 전에).
  ```kotlin
  check("loginMode redirect, 기기 코드 404", info.get("loginMode").asString == "redirect" && post("login/device").status == 404)
  check("start → 302 + 매개변수", loc.startsWith(fakeAuthorize) && q["client_id"] == cid && q["response_type"] == "code" && q["redirect_uri"] == "$publicUrl/api/login/callback" && q["scope"] == "XboxLive.signin offline_access" && q["code_challenge_method"] == "S256" && q["prompt"] == "select_account" && q["state"]!!.length >= 22 && q["code_challenge"]!!.length == 43)
  check("state 쿠키: HttpOnly·Lax·/api/login·600초", oauth.contains("HttpOnly") && oauth.contains("SameSite=Lax") && oauth.contains("Path=/api/login") && oauth.contains("Max-Age=600"))
  check("쿠키 없이 콜백 → state 오류, 로그인 안 됨", body.contains("login_error=state") && sessionCookie == null)
  check("다른 쿠키로 콜백 → state 오류, 진짜 로그인은 그대로 끝낼 수 있음", wrong.contains("login_error=state") && right.sessionCookie != null)
  check("콜백 → 세션 쿠키(Strict) + 첫 화면으로", right.body.contains("url=/\"") && right.session.contains("SameSite=Strict"))
  check("토큰 요청: grant·code·redirect_uri·client_id, 비밀값 없음", f["grant_type"] == "authorization_code" && f["code"] == "code-ApiUser" && f["redirect_uri"] == "$publicUrl/api/login/callback" && f["client_id"] == cid && "client_secret" !in f)
  check("토큰 요청: PKCE S256 이 맞음", b64url(sha256(f["code_verifier"]!!)) == challenge)
  check("세션 쿠키로 me → 그 회원", meByCookie.member.name == "ApiUser")
  check("같은 콜백 다시 → state 오류", replay.contains("login_error=state"))
  check("만료된 state → state 오류", /* app2.redirect.ageForTest(state, 601_000) */ expired.contains("login_error=state"))
  check("취소(access_denied) → access_denied", denied.contains("login_error=access_denied"))
  check("토큰 서버 오류 → ms_error", bad.contains("login_error=ms_error"))
  check("link → 계정 추가, #linked", linked.contains("#linked=ApiAlt") && me.accounts.size == 2)
  check("link 를 로그인 없이 → login_required (MS 로 안 보냄)", noLogin.status == 200 && noLogin.body.contains("login_error=login_required"))
  check("link 중 그 기기 로그아웃 → login_required", afterLogout.contains("login_error=login_required"))
  check("link 6번째 → limit_accounts", sixth.contains("login_error=limit_accounts"))
  check("start 21번째 → rate_limited", over.contains("login_error=rate_limited"))
  check("publicUrl 없음 → loginMode device, start 는 not_configured", infoDevice.get("loginMode").asString == "device" && nc.contains("login_error=not_configured"))
  check("publicUrl: 경로·http 바깥 주소는 안 받음, 끝의 / 는 뗌", cfg("https://example.com/jamsu").publicUrl == "" && cfg("http://example.com").publicUrl == "" && cfg("https://jamsu.example.com/").publicUrl == "https://jamsu.example.com")   // cfg = 그 값만 적은 cloud.properties 로 Config
  ```
- [ ] **Step 2: 실패 확인** — `harness webapi` → 새 항목 실패(404)
- [ ] **Step 3: 구현** (+ `docs/MS_LOGIN.md` 새 절)
- [ ] **Step 4: 시험** — 공통 절차 A, B(`cloud`·`web-test.js` — 시험 서버는 `publicUrl` 이 없어 기기 코드/닉네임 그대로)
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 돌아오는 방식 마이크로소프트 로그인 (인증 코드 + PKCE, 공개 클라이언트)"`
- [ ] **Step 6: 확인 지점 — 실제 Azure 앱 (사용자와 함께, Task 0.2 뒤)**
  - 이 PC 에서: `./gradlew -p tools/corebuild :cloud:installDist` → 빈 폴더에 `port=18800`, `publicUrl=http://localhost:18800`, `msClientId=<웹 전용 ID>`, `premiumMode=open` → 서버 켜기(시험 모드 아님) → 사용자가 브라우저로 `http://localhost:18800` → 로그인.
  - 판정: 마인크래프트 단계까지 가서 **403 "Invalid app registration"**(모장 승인 전) 또는 성공 → 공개 클라이언트 확인, **Task 5b 건너뜀**. `AADSTS7000218`(client_secret 필요) → Task 5b. `AADSTS50011`(주소 불일치) → Azure 등록을 고치고 다시.
  - 결과를 메모리와 `docs/MS_LOGIN.md` 진행 상황에 적는다. 이 폴더의 `data/` 는 지운다.

### Task 5b: (Step 6 에서 막혔을 때만) 비밀값 방식

**Files:** Modify `Config.kt`(`msClientSecret`), `LoginFlow.kt`, `MsAuth.kt`, `DataStore.kt`(`AccountRec.authKind: String? = null` — "public" | "confidential")

- [ ] **Step 1: 시험** — `WebApiTest.kt`: 비밀값을 설정하면 토큰 요청에 `client_secret` 이 실리고, 저장된 로그인(봉인을 연 JSON)에는 비밀값이 없으며 `authKind == "confidential"`, 기기 코드로 받은 예전 로그인(`authKind == null`)의 `credentials` 는 비밀값을 넣지 않는다(가짜 갱신 서버로 폼 확인).
- [ ] **Step 2: 실패 확인** — `harness webapi` → 새 항목 실패
- [ ] **Step 3: 구현** — 저장할 때 `JavaAuthManager.toJson` 결과의 앱 설정에서 비밀값 칸을 빼고(칸 이름은 `toJson` 출력을 보고 정함), 읽을 때 `authKind == "confidential"` 이면 `cfg.withClientSecret(설정값)` 으로 바꿔 넣는다. Azure 는 "웹" 플랫폼 + 비밀값(만료일을 사용자에게 알림, 24개월 안에 바꿔야 함).
- [ ] **Step 4: 시험** — 공통 절차 A, 그리고 Task 5 Step 6 의 확인 지점을 다시
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 비밀값 로그인 (공개 클라이언트가 안 될 때)"`

---

### Task 6: 약관 동의·나이·약관/방침 화면·로그인 화면 설명과 요금

**Files:**
- Modify: `Members.kt` (`const val TERMS_VERSION = 1`, `agree`), `Http.kt` (`POST terms`, 관문), `Sessions.kt` (`memberJson` 에 약관 키)
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Site.kt`; Modify: `CloudApp.kt`, `Http.kt` (`GET site`)
- Create: `web/terms.js`, `web/legal.js`, `web/terms-ko.html`, `web/terms-en.html`, `web/privacy-ko.html`, `web/privacy-en.html`
- Modify: `web/index.html` (로그인 화면 설명·요금·공지, 두 화면 아래 바닥글), `web/login.js`, `web/main.js`, `web/style.css`
- Test: `WebApiTest.kt`, `Harness.kt`(`cloud`), `CloudNodeTest.kt`(`NodeUser`), `web-test.js`, `web-touch-test.js`

**Interfaces:**
- Produces:
  ```kotlin
  const val TERMS_VERSION = 1
  sealed class Agree { object Saved : Agree(); object Outdated : Agree(); object Deleted : Agree() }
  fun Members.agree(member: MemberRec, version: Int, age: String): Agree   // age: adult | minor_consent | under14
  data class PlanRec(val id: String, val name: String, val days: Int, val price: Int, val sessions: Int)
  data class BusinessRec(val name: String = "", val owner: String = "", val regNo: String = "", val mailOrderNo: String = "", val address: String = "", val phone: String = "", val email: String = "")
  data class SiteRec(val plans: List<PlanRec>, val bank: String = "", val business: BusinessRec = BusinessRec(), val notice: String = "")
  class Site(file: java.io.File) { fun get(): SiteRec; fun save(s: SiteRec); fun plan(id: String): PlanRec? }   // 없으면 기본값
  // CloudApp + val site = Site(File(dataDir, "site.json"))
  // 기본 요금제: PlanRec("m30", "월 이용권", 30, 0, 2)   (가격 0 = 화면에 가격을 안 보임 — 운영자가 Task 9 화면에서 채움)
  // REST: POST terms {version, age} → {ok} | {ok, deleted:true} | 409 terms_outdated | 400 bad_request
  //       GET site (로그인 없이) → {plans, business, notice}   (계좌 안내 bank 는 빼고)
  // me.member + termsRequired, ageGroup; me + termsVersion; info + termsVersion
  internal fun HttpApi.whoAgreed(ex: HttpExchange): Who   // 약관 버전이 낮으면 403 terms_required "이용 약관에 먼저 동의해 주세요"
  ```

동작:
- `agree`: `under14` → `leave(member)` + `Log.i("만 14세 미만 선택 → 회원과 받은 정보를 지웠습니다: 이름")` → `Deleted`(응답에 세션 쿠키 지움). 버전이 `TERMS_VERSION` 이 아니면 `Outdated`. `adult`·`minor_consent` → `termsVersion`·`termsAt`·`ageGroup`·`ageAt` 저장.
- 관문: `info`·`site`·`login/*`·`me`·`terms`·`logout`·`DELETE account` 말고 모든 경로(`events` 포함, 스트림을 열기 전에)는 `whoAgreed`.
- 약관·방침 페이지(평평한 이름, `legal.js` 가 `GET /api/site` 로 `[data-biz]` 자리에 사업자 정보를 채우고 빈 칸은 숨김). **초안이며 법률 검토가 없다는 것을 사용자에게 알린다.** 담을 것(설계 6.5):
  - 약관: 서비스 설명 · 요금·이용권·환불(전자상거래법 청약철회 — 사용 시작 전 7일 안 환불 등, 사용자가 확인) · 집 서버라 끊길 수 있음(보장 없음) · **마인크래프트 서버 규칙(24시간 잠수 금지 등)은 이용자 책임** · 계정 보안 · 이용 정지·해지 · 모장·마이크로소프트와 관계없음 · **만 14세 미만은 이용할 수 없음** · **미성년자가 보호자 동의 없이 한 결제는 보호자가 요청하면 취소·환불** · 시행일·버전 1.
  - 방침: 모으는 것(마이크로소프트 프로필 uuid·닉네임, 암호화한 로그인 정보, 서버 주소·설정, 채팅 기록 30일(3단계부터), 기기 이름, 요청 횟수 제한용 IP(메모리에만), 입금자 이름·금액, 이용 기간 기록) · 보관 기간(기간 끝 7일 뒤 로그인 정보·서버 목록 삭제, 탈퇴 즉시 삭제, 결제 기록은 법정 기간 — 대금 결제 5년으로 알려져 있음, 사용자가 확인) · 거쳐 가는 곳(Microsoft·Xbox·Mojang 인증, 이용자가 고른 마인크래프트 서버, textures.minecraft.net, 운영자의 프록시) · 서버 위치(운영자의 집 서버, 대한민국) · 지우는 방법(회원 탈퇴) · **만 14세 미만의 정보는 받지 않음**.
- 동의 창(`terms.js`, 닫을 수 없음): 약관·방침 링크(새 탭, 언어에 맞는 페이지), 나이 라디오 3개(글자는 Global Constraints 그대로), [동의합니다]. "만 14세 미만" 은 확인 창("가입할 수 없습니다. 받은 정보를 모두 지웁니다") 뒤 `POST terms` → 로그인 화면 + 문구 "만 14세 미만은 가입할 수 없어 받은 정보를 모두 지웠습니다". `enter()` 가 `me.member.termsRequired` 면 이 창을 띄우고 동의한 뒤에 본 화면.
- 로그인 화면(제가 정한 글): "마인크래프트 서버에 24시간 잠수(AFK)해 주는 웹 서비스입니다. 폰을 꺼도 잠수가 이어지고, 채팅을 보고 보낼 수 있습니다." + 요금제 목록(이름·일수·동시 잠수 수, 가격은 0 보다 클 때 "9,900원") + 공지 + 로그인 버튼 + 바닥글. 바닥글은 로그인·본 화면 모두.

- [ ] **Step 1: 시험을 쓴다**
  - `WebApiTest.kt`:
    ```kotlin
    check("동의 전: me 는 되고 termsRequired", me.member.get("termsRequired").asBoolean && me.get("termsVersion").asInt == 1)
    check("동의 전: 서버 올리기·기기·presence·실시간 연결 403 terms_required", listOf(put, devices, presence, events).all { it.status == 403 && it.code == "terms_required" })
    check("동의 전에도 로그아웃·탈퇴는 됨", logoutOk && leaveOk)
    check("다른 버전 → 409 terms_outdated", code == "terms_outdated")
    check("만 19세 이상 동의 → 관문 풀림, ageGroup adult", put.status == 200 && me.member.get("ageGroup").asString == "adult")
    check("보호자 동의 → minor_consent", me2.member.get("ageGroup").asString == "minor_consent")
    check("만 14세 미만 → 회원·계정·기기 지움, 쿠키 지움, 401", r.get("deleted").asBoolean && clearCookie && !memberFile.exists() && codeOf { c.me() } == "login_required")
    check("site: 로그인 없이, 기본 요금제, 계좌 안내 없음", plans[0] == PlanRec("m30","월 이용권",30,0,2) && !site.has("bank"))
    check("약관·방침 페이지 4개 200 text/html", pages.all { it.status == 200 && it.type.startsWith("text/html") })
    ```
  - `Harness.kt`: 공통 도우미 `fun acceptTerms(c: CloudClient) { c.request("POST", "terms", JsonObject().apply { addProperty("version", c.info().get("termsVersion").asInt); addProperty("age", "adult") }) }` — `cloudTest` 의 모든 `loginDev` 뒤에 부르고, 첫 로그인 직후 `check("약관 동의 전 실시간 연결 거절(403)", …)` 를 더한다. `CloudNodeTest.NodeUser.init` 도 `loginDev` 뒤 `acceptTerms(app)`.
  - `web-test.js`·`web-touch-test.js`: 닉네임 로그인 뒤 동의 창에서 "만 19세 이상" → [동의합니다] → 본 화면. `check("약관 동의 창 → 동의하면 본 화면", …)`, 둘째 브라우저 로그인 단계에 `check("같은 회원의 다른 기기는 다시 묻지 않음", …)`. 로그인 화면에 `check("로그인 화면에 요금제와 바닥글", …)`.
- [ ] **Step 2: 실패 확인** — `harness webapi` → 새 항목 실패
- [ ] **Step 3: 구현**
- [ ] **Step 4: 시험** — 공통 절차 A, B(`cloud`·`web-test.js`·`web-touch-test.js`), C(`cloudnode`)
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 약관 동의·나이 확인, 약관/방침 화면, 로그인 화면의 설명·요금, 판매 설정 읽기"`

---

### Task 7: 라이센스 바탕 — 기록 파일·키·기간·기간 끝 처리 (`harness license`)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Ledger.kt`, `Keys.kt`, `License.kt`
- Modify: `Sessions.kt` (`premium` 대신 `license`, `sweepLicenses`), `Config.kt` (`lapseDeleteDays`), `CloudApp.kt` (켤 때 `license.recover()`), `Http.kt` (시작 거절 402 `no_license`)
- Create: `tools/corebuild/harness/src/main/kotlin/LicenseTest.kt`; Modify: `Harness.kt`(모드 `license`), `CloudNodeUnitTest.kt`(`Rig` 가 `License` 를 만들어 넘김)

**Interfaces:**
- Produces:
  ```kotlin
  data class LedgerEntry(val seq: Long, val at: Long, val member: String, val kind: String, val ref: String, val by: String,
      val plan: String? = null, val days: Int? = null, val forever: Boolean = false,
      val untilBefore: Long?, val untilAfter: Long?, val sessionsBefore: Int, val sessionsAfter: Int,
      val suspendedBefore: Boolean, val suspendedAfter: Boolean, val note: String? = null)
  // kind: key | deposit | admin_extend | admin_set | suspend | unsuspend   (payment 는 7단계용 이름으로만 남겨 둠)
  // by:   member:<id> | admin:<uuid> | system
  class Ledger(file: java.io.File) {
      fun append(make: (seq: Long) -> LedgerEntry): LedgerEntry   // 한 줄 + "\n", FileOutputStream(append).fd.sync()
      fun has(ref: String): Boolean
      fun entries(): List<LedgerEntry>
      fun of(member: String, limit: Int): List<LedgerEntry>       // 최근 것부터
  }
  object LicenseKeys {
      const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
      fun generate(random: java.security.SecureRandom): String    // "JAMSU-XXXX-XXXX-XXXX", 60비트
      fun normalize(input: String): String?                        // 아래 규칙
  }
  data class KeyRec(val key: String, val plan: String?, val days: Int?, val forever: Boolean, val sessions: Int,
      val createdAt: Long, val createdBy: String, val memo: String?, val usedBy: String? = null, val usedAt: Long? = null, val revokedAt: Long? = null)
  class Keys(file: java.io.File) {
      fun create(count: Int, plan: String?, days: Int?, forever: Boolean, sessions: Int, memo: String?, by: String, now: Long): List<KeyRec>
      fun find(key: String): KeyRec?; fun list(): List<KeyRec>
      fun markUsed(key: String, member: String, at: Long); fun markUsedIfUnused(key: String, member: String, at: Long)
      fun revoke(key: String, now: Long): Boolean                  // 이미 쓴 키면 false
  }
  data class Allowance(val active: Boolean, val source: String, val until: Long?, val forever: Boolean, val sessions: Int, val reason: String? = null)
  // source: license | free | open | suspended | none
  sealed class Credit { class Done(val member: MemberRec, val entry: LedgerEntry) : Credit(); object Duplicate : Credit(); object NoMember : Credit() }
  sealed class Redeem { class Ok(val member: MemberRec, val key: KeyRec) : Redeem(); object Invalid : Redeem(); object Used : Redeem(); object Revoked : Redeem() }
  class License(config: Config, store: DataStore, premium: Premium, val ledger: Ledger, val keys: Keys) {
      fun allowance(m: MemberRec, now: Long = System.currentTimeMillis()): Allowance
      fun credit(memberId: String, days: Int?, forever: Boolean, sessions: Int, kind: String, ref: String, by: String, plan: String? = null, note: String? = null): Credit
      fun setLicense(memberId: String, until: Long?, sessions: Int, by: String, ref: String, note: String? = null): Credit
      fun setSuspended(memberId: String, on: Boolean, reason: String?, by: String, ref: String): Credit
      fun redeem(memberId: String, input: String, now: Long = System.currentTimeMillis()): Redeem
      fun recover()                                                 // 켤 때 한 번 (아래)
      @Volatile internal var crashAfterLedgerForTest = false
  }
  fun SessionManager.sweepLicenses(now: Long)                       // tick 이 5분마다 부름, 시험이 직접 부름
  // SessionManager 생성자의 premium: Premium → license: License,  StartResult.NotPremium → NotLicensed(val reason: String?)
  // CloudApp + val ledger = Ledger(File(dataDir, "ledger.jsonl")), val keys = Keys(File(dataDir, "keys.json")), val license
  ```

규칙:
- `normalize`: 앞뒤 빈칸·가운데 빈칸·`-` 제거 → 대문자 → 앞의 `JAMSU` 떼기 → `I`·`L` → `1`, `O` → `0` → 남은 것이 ALPHABET 12자가 아니면 null(`U` 포함) → `"JAMSU-" + 4 + "-" + 4 + "-" + 4`.
- `allowance`: 정지면 `(false, "suspended", …, sessions 0, reason = suspendReason)`. licensed = `licenseUntil == FOREVER || licenseUntil > now`. free = `premiumMode == "open"` 이거나 회원의 계정 하나가 `premium.status(...).active`. sessions = max(licensed 면 `m.sessions`, free 면 `maxSessionsPerMember`). source 우선순위 license → open → free → none. until = licensed 면 `licenseUntil`, 아니고 free(명단)면 명단 만료일 중 가장 늦은 것.
- 기간 변경 셋(`credit`·`setLicense`·`setSuspended`)은 **`License` 의 잠금 하나**(`synchronized(this)`) 안에서: `ledger.has(ref)` 면 `Duplicate` → 회원 없음 `NoMember` → 새 상태 계산(`credit`: forever 면 FOREVER, 지금이 FOREVER 면 그대로, 아니면 `max(now, until ?: 0) + days × 86_400_000`, sessions = 이번 것) → `ledger.append`(전·후 값) → `crashAfterLedgerForTest` 면 예외 → `store.saveMember(새 상태.copy(ledgerSeq = entry.seq))` → `Done`.
- `redeem`(같은 잠금): 정리 실패·없는 키 `Invalid`, 취소 `Revoked`, 쓴 키 `Used`, 아니면 `credit(kind = "key", ref = "key:$key", by = "member:$id", plan = 키의 plan)` → `Done` 이면 `keys.markUsed`, `Duplicate` 면 `markUsedIfUnused` 뒤 `Used`.
- `Ledger` 를 열 때: 마지막 줄이 깨졌으면(끝 줄바꿈 없음·JSON 아님) 파일을 `ledger.jsonl.broken-<시각>` 으로 복사하고 온전한 줄만 다시 써서 끝을 정리, 가운데 깨진 줄은 경고만 하고 건너뜀. `seq` 는 마지막 seq + 1.
- `recover()`:
  ```kotlin
  for (m in store.allMembers()) {
      val missed = ledger.entries().filter { it.member == m.id && it.seq > m.ledgerSeq }
      val last = missed.lastOrNull() ?: continue
      store.saveMember(m.copy(licenseUntil = last.untilAfter, sessions = last.sessionsAfter, suspended = last.suspendedAfter,
          suspendReason = if (last.suspendedAfter) (last.note ?: m.suspendReason) else null, ledgerSeq = last.seq))
      Log.w("기록 파일에 있는데 회원 파일에 반영되지 않은 이용권 변경 ${missed.size}건을 맞췄습니다: ${m.name}")
  }
  for (e in ledger.entries()) if (e.kind == "key") keys.markUsedIfUnused(e.ref.removePrefix("key:"), e.member, e.at)
  ```
- `sweepLicenses(now)`: 회원마다 `allowance` → 쓸 수 있으면 `lapsedAt` 지움. 아니면 `stopAll(id, 정지면 "이용이 정지돼 클라우드 잠수를 멈췄습니다" 아니면 "이용 기간이 끝나 클라우드 잠수를 멈췄습니다")` — `stopAll` 은 대기·멈춤을 `halt` 하고 running 표시를 지운다(지금 코드). **정지가 아니면** `lapsedAt` 이 없을 때 `now` 로 적고, `now - lapsedAt > lapseDeleteDays × 86_400_000` 이면 계정마다 `auth = null`(시험 계정 제외, `withAccountLock`) + `wipeServers(id)` — 회원·기록·키·입금은 남긴다. Task 3 의 `tick` 기간 처리를 이것으로 바꾼다.
- 시작 거절: `StartResult.NotLicensed(reason)` → 402 `no_license` "이용권이 필요합니다. 계정 창에서 이용권을 확인해 주세요"(정지면 "이용이 정지됐습니다: 사유"). `accountJson` 의 `premium`·`premiumUntil` 은 `allowance` 로, `limits.sessions` 는 `allowance.sessions`(0 이면 `maxSessionsPerMember`).

- [ ] **Step 1: 시험을 쓴다** — `LicenseTest.kt` 의 `fun licenseTest(): Boolean` (`Checks("license")`). 저장소만 쓰는 항목은 임시 폴더의 `DataStore`·`Ledger`·`Keys`·`License`, 잠수가 걸린 항목은 `Rig("license", "premiumMode=allowlist\nlapseDeleteDays=7\n")`(FakeRunner). `D = 86_400_000L`, `now0` 은 고정 값.
  ```kotlin
  check("키 모양·겹치지 않음 (1000개)", keys.all { it.matches(Regex("^JAMSU(-[0-9A-HJKMNP-TV-Z]{4}){3}$")) } && keys.toSet().size == 1000)
  check("키 정리", normalize(" jamsu-abcd-efgh-jkmn ") == "JAMSU-ABCD-EFGH-JKMN" && normalize("ABCDEFGHJKMN") == "JAMSU-ABCD-EFGH-JKMN" && normalize("JAMSU-ABCD-EFGH-JKMO") == "JAMSU-ABCD-EFGH-JKM0" && normalize("JAMSU-ABCD-EFGH-JKMU") == null && normalize("ABCDEFGHJKM") == null)
  check("키 넣기 → 30일·동시 2", a.active && a.until == now0 + 30 * D && a.sessions == 2 && a.source == "license")
  check("이어 붙이기", until2 == now0 + 60 * D)
  check("끝난 뒤 넣으면 지금부터", until3 == later + 30 * D)
  check("무기한 → 무기한, 뒤의 30일 키는 기간 그대로·동시 수만", f.forever && afterTimed.licenseUntil == MemberRec.FOREVER && afterTimed.sessions == 3)
  check("쓴 키 다시 → used (같은 회원·다른 회원), 기록 줄 하나", r1 is Redeem.Used && r2 is Redeem.Used && ledger.entries().count { it.ref == "key:$k" } == 1)
  check("취소한 키 → revoked, 쓴 키 취소 → false", r is Redeem.Revoked && !keys.revoke(usedKey, now0))
  check("없는 키 → invalid", redeem(m, "JAMSU-0000-0000-0000") is Redeem.Invalid)
  check("기록 파일: 한 줄씩, 전·후 값", lines.size == n && e.untilBefore == null && e.untilAfter == now0 + 30 * D && e.sessionsAfter == 2)
  check("같은 근거 두 번 → Duplicate, 기간 그대로", c2 is Credit.Duplicate && store.member(id)!!.licenseUntil == until1)
  check("기록 뒤 꺼짐: 회원 파일·키는 그대로", threw && store.member(id)!!.licenseUntil == null && keys.find(k)!!.usedBy == null)          // Review Focus 3
  check("기록 뒤 꺼짐: 다시 켜면 기록대로, 키는 쓴 것으로", m2.licenseUntil == e.untilAfter && m2.ledgerSeq == e.seq && keys2.find(k)!!.usedBy == id)
  check("기록 뒤 꺼짐: 다시 넣어도 두 번 안 들어감", lic2.redeem(id, k) is Redeem.Used && ledger2.entries().count { it.ref == "key:$k" } == 1)
  check("끝이 잘린 기록 파일 → 정리하고 이어 씀", ledger3.entries().size == n && brokenCopy.exists() && appended.seq == n + 1L)
  check("동시에 같은 키 (50번): 한 명만, 기록 줄 하나", rounds.all { it.oks == 1 && it.useds == 1 && it.lines == 1 })   // Review Focus 4 — 두 스레드, CountDownLatch
  check("무료 명단 → free, 동시 수는 설정값", af.source == "free" && af.sessions == 2)
  check("open → open", ao.source == "open" && ao.active)
  check("정지 → 이용권이 있어도 못 씀", !sus.active && sus.source == "suspended" && sus.reason == "규칙 위반")
  check("운영자 기간 지정 → admin_set 기록", e.kind == "admin_set" && e.untilAfter == now0 + D)
  // Review Focus 5 — Rig: 1일 이용권, h1 잠수 중(w1 online), h2 는 w2 에서 시작 뒤 r.lose("w2", false) 로 자리 대기
  check("기간 끝 — 잠수·대기·멈춤: 모두 멈춤, 잠수 중 표시 없음", h1Run.stops == 1 && !box1.status.state.isActive() && !box2.queued && !box2.parked && store.servers(m.id).running.isEmpty())
  check("기간 끝: 6일 뒤에는 그대로", acc.auth != null && store.servers(m.id).entries.size == 2)
  check("기간 끝: 7일 뒤 로그인 정보·서버 목록만 지움", acc7.auth == null && store.servers(m.id).entries.isEmpty() && store.member(m.id) != null && ledger.of(m.id, 10).isNotEmpty() && keys.find(k) != null)
  check("다시 키를 넣으면 쓸 수 있음, 다음 정리에서 lapsedAt 지움", lic.allowance(m2).active && store.member(m.id)!!.lapsedAt == null)
  check("가입만 한 회원도 7일 뒤 로그인 정보 지움", newbie.auth == null)
  check("정지 중에는 7일 삭제 시계가 안 돎", suspended30.auth != null && store.member(s.id)!!.lapsedAt == null)
  ```
  (로그인 정보가 있는 것처럼 보이게 시험 계정에 `store.saveAccount(acc.copy(auth = "v1:x"))` 를 쓰고, 지울 때 `dev` 가 아닌 계정으로 만든다 — `AccountRec(..., dev = false, memberId = m.id)` 를 직접 저장)
- [ ] **Step 2: 실패 확인** — `./gradlew -p tools/corebuild :harness:installDist` → 컴파일 오류
- [ ] **Step 3: 구현**
- [ ] **Step 4: 시험** — `harness license` → `RESULT license n/n`; 공통 절차 A 전부(`nodeunit 19/19+`), B(`cloud`·`web-test.js` — `premiumMode=open` 이라 그대로), C
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 라이센스 — 기록 파일(먼저 쓰고 fsync)·키·이용 기간·기간 끝 처리 (harness license)"`

---

### Task 8: 이용권·입금·운영자 API

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Deposits.kt`, `HttpLicense.kt`, `HttpAdmin.kt`
- Modify: `Http.kt`(라우터), `Config.kt`(`admins`), `CloudApp.kt`(`Deposits`, 켤 때 `license.recover()` 뒤 `deposits.recover(ledger)`), `Sessions.kt`(`memberJson` 에 `admin`, `me` 에 `license`), `Site.kt`(검사)
- Test: `WebApiTest.kt`

**Interfaces:**
- Consumes: Task 7 의 `License`·`Keys`·`Ledger`·`Allowance`, Task 6 의 `Site`·`PlanRec`
- Produces:
  ```kotlin
  data class DepositRec(val id: String, val member: String, val depositor: String, val plan: String, val planName: String,
      val amount: Int, val days: Int, val sessions: Int, val createdAt: Long,
      val status: String /* pending | confirmed | rejected | cancelled */, val decidedAt: Long? = null, val decidedBy: String? = null, val reason: String? = null)
  class Deposits(file: java.io.File, license: License) {
      fun request(memberId: String, depositor: String, plan: PlanRec, now: Long): DepositRec?   // 대기 중인 것이 있으면 null
      fun cancel(memberId: String): Boolean
      fun confirm(id: String, by: String): DepositRec?     // pending 이 아니면 null. credit(kind="deposit", ref="dep:$id") 뒤 confirmed
      fun reject(id: String, by: String, reason: String): DepositRec?
      fun pendingOf(memberId: String): DepositRec?; fun listOf(memberId: String, limit: Int): List<DepositRec>; fun list(status: String?, limit: Int): List<DepositRec>
      fun recover(ledger: Ledger)                          // dep: 기록이 있는데 pending 이면 confirmed
  }
  // 입금 번호: "D" + 파일 안 nextId (1부터). 상태 바꾸기는 synchronized
  // CloudApp + val deposits = Deposits(File(dataDir, "deposits.json"), license)
  val Config.admins: Set<String>                         // admins= 의 UUID, 소문자
  internal fun HttpApi.isAdmin(m: MemberRec): Boolean    // 회원의 계정 하나가 admins 에 있음
  ```
  REST (모두 `whoAgreed`):
  - 회원: `GET license` → `{allowance{active, source, until, forever, sessions, reason}, plans, bank, notice, deposits(최근 10), pending}` · `POST license/redeem {key}` → `{ok, allowance}` | 400 `key_invalid` "올바른 키가 아닙니다" | 409 `key_used` "이미 사용한 키입니다" | 409 `key_revoked` "취소된 키입니다" | 429 "키를 너무 많이 틀렸습니다. 10분 뒤 다시 시도해 주세요" · `POST license/deposit {plan, depositor}` → `{ok, deposit}` | 409 `deposit_pending` "확인을 기다리는 입금 요청이 이미 있습니다" | 400(입금자 1~20자, 제어 문자 제거) · `DELETE license/deposit` → 200 | 404
  - 운영자(아니면 403 `forbidden` "운영자만 쓸 수 있습니다"): `GET admin/summary` `{members, activeMembers, pendingDeposits}` · `GET admin/keys` (최근 500, `usedByName` 포함) · `POST admin/keys {plan? | days?·forever?, sessions?, count 1..50, memo ≤100}` → `{keys}` (plan 이면 그 요금제의 일수·동시 수·이름) · `POST admin/keys/{key}/revoke` (쓴 키 409 `key_used`) · `GET admin/members?q=` (이름·계정 이름·uuid·회원 id 일부, 최근 200, `{id, name, accounts[{uuid,name}], createdAt, lastLoginAt, until, forever, sessions, suspended, suspendReason, lapsedAt, active}`) · `GET admin/members/{id}/ledger` (최근 200) · `POST admin/members/{id}/extend {days 1..3650, sessions? 1..10, note?, ref}` · `POST admin/members/{id}/set {until | null, forever, sessions 0..10, note?, ref}` · `POST admin/members/{id}/suspend {reason, ref}` (바로 `stopAll`) · `POST admin/members/{id}/unsuspend {ref}` · `GET admin/deposits?status=pending|all` · `POST admin/deposits/{id}/confirm` · `POST admin/deposits/{id}/reject {reason}` · `GET admin/site` (계좌 안내 포함) · `PUT admin/site`
  - `ref` 는 `[A-Za-z0-9_-]{8,64}` 필수(없으면 400), 같은 ref 다시 → 200 `{ok, duplicate:true}`.

동작:
- 틀린 키 횟수: 실패할 때만 센다 — `RateLimiter` 에 `fun blocked(key: String, max: Int, windowSec: Int): Boolean`(세지 않고 보기) 를 더하고, 넣기 전에 `blocked("redeemfail:m:$id", 10, 600) || blocked("redeemfail:ip:$ip", 20, 600)` 면 429, 실패하면 두 키에 `allow(...)`.
- 기간이 바뀌면(키·입금 확인·연장·지정·정지·풀기) `sessions.notify(memberId, "license", allowance JSON)`, 정지면 `stopAll`. `me` 에 `license`(allowance), `member.admin`.
- `Site.save` 검사: 요금제 1~10개, id `[a-z0-9_-]{1,20}`(겹치지 않음), 이름 ≤30, 일수 1..3650, 가격 0..10,000,000, 동시 1..10, 계좌 안내 ≤500, 공지 ≤200, 사업자 칸 ≤100. 어기면 400.
- 로그(비밀값 없이): `[이용권] 이름: 키 사용 (30일)`, `[입금] D3 확인 — 이름 30일 (운영자 이름)`, `[운영] 이름: 키 3개 만듦` 등.

- [ ] **Step 1: 시험을 쓴다** — `WebApiTest.kt` 에 셋째 `CloudApp`(`premiumMode=allowlist`, `admins=a4ed9fc0-9d50-3c57-ba16-6475efd7cda7` = ApiAdmin). 모두 약관 동의 뒤. 틀린 키 횟수 항목은 `X-Forwarded-For` 로 IP 를 정해 두고, 다른 항목은 다른 IP 로 보낸다.
  ```kotlin
  check("운영자가 아니면 admin API 403", get(user, "admin/summary").status == 403 && code == "forbidden")
  check("운영자 요약", s.get("members").asInt == 2 && s.get("pendingDeposits").asInt == 0)
  check("키 만들기 (요금제 m30 ×2)", ks.size == 2 && ks.all { it.days == 30 && it.sessions == 2 && LicenseKeys.normalize(it.key) == it.key })
  check("키 넣기 → 30일·동시 2, license 이벤트", al.active && abs(al.until - (now + 30 * D)) < 60_000 && seenLicense)
  check("이용권 없으면 시작 402 no_license", startNoLicense.status == 402 && startNoLicense.code == "no_license")
  check("틀린 키 10번 → 11번째는 맞는 키여도 429", (1..10).all { wrong().status == 400 } && redeem(user, goodKey).status == 429)
  check("IP 당 20번 → 셋째 회원도 429", /* 둘째 회원 10번 더 틀림 */ redeem(third, "JAMSU-0000-0000-0000").status == 429)
  check("취소한 키 409 key_revoked, 쓴 키 취소 409 key_used", redeem(user, revokedKey).code == "key_revoked" && revoke(admin, usedKey).code == "key_used")
  check("입금 요청 → 대기 목록에 요금제 그대로", d.get("days").asInt == 30 && d.get("sessions").asInt == 2 && d.get("amount").asInt == plan.price && pendingList.size == 1)
  check("대기 중 다시 요청 → 409 deposit_pending, 취소 → 없음", deposit(user, "m30", "홍길동").code == "deposit_pending" && cancelDeposit(user).status == 200 && license(user).get("pending").isJsonNull)
  check("입금 확인 → 기간 +30일, 기록 dep:D2", untilAfter == untilBefore + 30 * D && ledgerOf(user).any { it.ref == "dep:D2" && it.kind == "deposit" })
  check("이미 처리한 입금 다시 확인 → 409", confirmAgain.status == 409)
  check("거절 → 사용자 목록에 거절과 사유", mine.any { it.status == "rejected" && it.reason == "입금 확인 안 됨" })
  check("연장 7일 → +7일, 같은 ref 다시 → duplicate, 그대로", u7 == u0 + 7 * D && extendAgain.get("duplicate").asBoolean && untilOf(user) == u7)
  check("기간 지정 null → 못 씀", !allowance.active)
  check("정지 → 시작 402 (사유), 풀기 → 다시 씀", startSuspended.status == 402 && startSuspended.message.contains("시험 정지") && afterUnsuspend.get("active").asBoolean)
  check("판매 설정 저장 → site 에 가격·사업자, 계좌는 license 에만", site.plans[0].price == 9900 && site.business.name == "잠수상점" && !site.has("bank") && lic.get("bank").asString == "국민 000-00-000")
  check("판매 설정 잘못된 값 → 400", putSite(days = 0).status == 400)
  check("회원 찾기 q=ApiUser", members.any { it.name == "ApiUser" })
  check("입금 확인 뒤 꺼짐 → 다시 켜면 확인됨, 기간 한 번만", /* app3.license.crashAfterLedgerForTest = true → confirm 실패 → app3.stop() → 같은 폴더로 새 CloudApp */ dep.status == "confirmed" && until == before + 30 * D && ledger.count { it.ref == "dep:$id" } == 1)   // Review Focus 3
  ```
- [ ] **Step 2: 실패 확인** — `harness webapi` → 새 항목 실패(404)
- [ ] **Step 3: 구현**
- [ ] **Step 4: 시험** — 공통 절차 A 전부, B(`cloud`·`web-test.js`)
- [ ] **Step 5: Commit** — `git commit -m "클라우드(v3): 이용권·입금 요청·운영자 API (키·회원·입금 확인·판매 설정)"`

---

### Task 9: 이용권 화면·운영자 화면 (웹)

**Files:**
- Create: `cloud/src/main/resources/web/license.js`, `admin.js`
- Modify: `web/index.html` (머리 줄 `#lic`·`#btn-admin`(+`#admin-count`), `#license-pane`, `#admin`), `web/main.js`, `web/session.js`(`license` 이벤트, 이용권 화면 전환), `web/account.js`(이용권 칸), `web/ui.js`(`kst(ms)`), `web/style.css`
- Create: `tools/test-server/cloud/web-admin-test.js`

**Interfaces:**
- Consumes: Task 8 의 REST 와 `license` 이벤트, `me.license`·`me.member.admin`
- Produces: `license.js`: `renderLicensePane()`, `licenseSection(container)`, `renderLicenseBadge()`, `onLicense(allowance)` · `admin.js`: `openAdmin()`, `refreshAdminCount()` · `ui.js`: `kst(ms)` = `Intl.DateTimeFormat('ko-KR', {timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'})`

화면:
- 머리 줄 `#lic`: "이용권 ~ 2026. 12. 31." / "무기한" / "무료 이용" / "이용권 없음" / "정지됨" + " · 동시 n/m"(m = `allowance.sessions`). 누르면 계정 창의 이용권 칸.
- **이용 기간이 없고 운영자가 아니면 `#license-pane` 만**(서버 목록·세션 숨김, 설계 6.2): 상태(정지면 사유), 키 입력 + [넣기], 요금제 목록(가격은 0 보다 클 때), 계좌 안내, 입금 요청(요금제 고르기 + 입금자 이름 + [입금했어요]), 내 입금 요청 상태(확인 대기 [취소] / 확인됨 / 거절됨 + 사유). 계정 메뉴는 그대로 쓸 수 있다. `license` 이벤트로 쓸 수 있게 되면 바로 본 화면.
- 계정 창 이용권 칸(쓸 수 있는 회원): 기한·동시 수, 키 넣기, 입금 요청(같은 부품). 탈퇴 확인 창에 "남은 이용 기간은 사라집니다" 문구.
- 운영자 화면(`#btn-admin` — 운영자만, 대기 입금 수 `(n)`): 탭 [입금 확인] [키] [회원] [판매 설정].
  - 입금: 대기 목록(번호·회원·입금자·요금제·금액·요청 시각) [확인] [거절(사유 입력)], "처리한 것도 보기".
  - 키: 만들기(요금제 고르기 또는 일수 직접·무기한, 동시 수, 개수 1~50, 메모) → 만든 키를 보여 주고 [모두 복사], 목록(키·내용·메모·상태: 안 씀/쓴 회원·때/취소됨) [복사] [취소].
  - 회원: 찾기 칸, 목록(이름·계정 수(0 이면 "계정 0개")·기한·동시·상태), 누르면 [N일 연장] [기간 지정] [정지/정지 풀기] + 기록(최근 200, 종류·전→후·근거·누가·때). 연장·지정·정지 요청에는 `crypto.randomUUID()` 로 만든 `ref`.
  - 판매 설정: 요금제 줄(이름·일수·가격·동시 수, 추가·삭제), 계좌 안내, 사업자 정보 7칸, 공지 → [저장].
  - 시각은 모두 `kst`.

- [ ] **Step 1: 시험을 쓴다** — `web-admin-test.js`: 클라우드 서버를 포트 18788, `premiumMode=allowlist`, `admins=50776f19-f0ac-31b6-a819-3ca65b299bb5`(WebAdmin) 로 띄운다고 머리말에 적고, 브라우저 둘(WebBuyer, WebAdmin). `RESULT web-admin n/n`.
  ```js
  check('이용권 없는 회원은 이용권 화면만', await buyer.isVisible('#license-pane') && !(await buyer.isVisible('#list-pane')));
  check('운영자 버튼은 운영자에게만', !(await buyer.isVisible('#btn-admin')) && await admin.isVisible('#btn-admin'));
  check('운영자: 키 만들기 → 화면에 키', /JAMSU(-[0-9A-Z]{4}){3}/.test(keyText));
  check('틀린 키 → 오류 문구', (await buyer.textContent('#license-pane')).includes('올바른 키가 아닙니다'));
  check('키 넣기 → 서버 목록, 머리 줄에 기한', await buyer.isVisible('#list-pane') && (await buyer.textContent('#lic')).includes('이용권 ~'));
  check('입금 요청 → 확인 대기', (await buyer.textContent('.dialog')).includes('확인 대기'));
  check('운영자: 대기 1건 → 확인 → 구매자 기한이 30일 늘어남 (새로고침 없이)', countText === '(1)' && laterBadge !== firstBadge);
  check('운영자: 정지 → 구매자는 이용권 화면 + 사유', await buyer.isVisible('#license-pane') && (await buyer.textContent('#license-pane')).includes('시험 정지'));
  check('판매 설정 가격 저장 → 로그인 화면에 9,900원', (await guest.textContent('#login')).includes('9,900원'));
  check('브라우저 오류 없음', real.length === 0);
  ```
- [ ] **Step 2: 실패 확인** — 서버를 띄우고 `node tools/test-server/cloud/web-admin-test.js <스크린샷 폴더>` → 실패(요소 없음)
- [ ] **Step 3: 구현**
- [ ] **Step 4: 시험** — `web-admin-test.js` 전부, 공통 절차 B 의 `web-test.js`·`web-touch-test.js`(이용권 키가 생겨도 기존 흐름 그대로, `premiumMode=open` 이라 이용권 화면이 안 나와야 함). 폰 크기(390×844)에서 이용권 화면 스크린샷을 한 장 남긴다.
- [ ] **Step 5: Commit** — `git commit -m "웹(v3): 이용권 화면·입금 요청, 운영자 화면 (입금 확인·키·회원·판매 설정)"`

---

### Task 10: 클라우드 전용 릴리스·버전 나누기·업데이트/백업/되살리기·문서

**Files:**
- Modify: `gradle.properties` (`jamsucloud.version=3.0.0` + 설명), `cloud/build.gradle.kts` (`appVersion` ← `jamsucloud.version`, 스크립트 3개를 `bin/` 에 `filePermissions { unix("rwxr-xr-x") }` 로)
- Create: `cloud/guide/update.sh`, `cloud/guide/backup.sh`, `cloud/guide/restore.sh`, `.github/workflows/cloud.yml`
- Modify: `.github/workflows/build.yml`, `docs/CLOUD.md`, `cloud/guide/README.txt`, `CLAUDE.md`(프로젝트)

**Interfaces:**
- 스크립트 머리의 변수(사용자 환경에 맞춰 고침): `INSTALL_DIR=/opt/jamsu-cloud`, `SERVICE=jamsu-cloud`, `REPO=lhj080902/jamsuham`, `BACKUP_DIR=/mnt/backup/jamsu`, `BACKUP_PASS_FILE=$INSTALL_DIR/backup.pass`(chmod 600), `KEEP=14`. 모두 `#!/usr/bin/env bash` + `set -euo pipefail`.

동작:
- `backup.sh`: 임시 폴더에 `data/` 를 `cp -a` 한 뒤 **`ledger.jsonl` 을 맨 마지막에 다시 복사**(회원 파일보다 기록 파일이 늦게 찍히게 → 되살리면 `recover()` 가 맞춤) → `tar czf - | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass file:$BACKUP_PASS_FILE` → `$BACKUP_DIR/jamsu-backup-<yyyyMMdd-HHmm>.tar.gz.enc` + `.sha256` → 오래된 것부터 `KEEP` 개만 남김. 비밀번호 파일이 없거나 `BACKUP_DIR` 이 없으면 멈추고 이유를 말함. 하루 한 번 systemd timer(또는 cron) 예시는 문서에.
- `restore.sh <백업 파일> <되살릴 폴더>`: sha256 확인 → 복호화 → 그 폴더에 `data/` 를 푼다. 이미 `data/` 가 있으면 `--force` 없이는 멈춤. 끝나면 "같은 버전의 프로그램으로 켜고, 옛 컴퓨터는 켜지 마세요" 안내.
- `update.sh`: `https://api.github.com/repos/$REPO/releases?per_page=50` 에서 `"tag_name": "cloud-N"` 첫 번째 → `…/releases/download/$TAG/jamsu-cloud.zip` 과 `.sha256` → 확인 → `backup.sh` → `systemctl stop $SERVICE` → `bin/`·`lib/`·`README.txt`·`ASK-CLAUDE.txt`·`docs/` 만 바꿈(`cloud.properties`·`data/`·`backup.pass` 그대로) → `systemctl start` → `systemctl --no-pager status` 몇 줄.
- `cloud.yml`: `on: push: branches [main], paths [cloud/**, core/**, .github/workflows/cloud.yml]` + `workflow_dispatch`. 단계: checkout → JDK 17 → setup-gradle → `./gradlew -p tools/corebuild --no-daemon :harness:installDist :cloud:distZip` → 하네스 `wire chatlimit sched linkcrypto linknet nodeunit members license webapi` (하나라도 실패하면 멈춤) → `cp cloud/build/distributions/jamsu-cloud.zip . && sha256sum jamsu-cloud.zip > jamsu-cloud.zip.sha256` → 아티팩트 → main 에서만 `gh release create "cloud-${{ github.run_number }}" jamsu-cloud.zip jamsu-cloud.zip.sha256 --latest=false --target "${{ github.sha }}" --title "잠수크래프트 클라우드 v$CV (cloud-N)" --notes "노트북(서버 컴퓨터) 운영자용입니다. bin/update.sh 로 업데이트하세요."` (`$CV` = `jamsucloud.version`).
- `build.yml`: `on.push.paths-ignore: ['cloud/**', 'docs/**', 'tools/test-server/cloud/**', '**.md']`, 클라우드 빌드·업로드 단계 삭제, `gh release create` 의 `jamsu-cloud.zip` 과 설명 줄 삭제.
- 문서: `docs/CLOUD.md`·`cloud/guide/README.txt` — 받는 곳(`cloud-N` 릴리스), 웹 주소는 하위 도메인의 맨 위(경로 밑 안 됨, 설계 6.2), v3 설정(`publicUrl`·`admins`·`maxSessionsPerMember`·`maxServersPerMember`·`maxAccountsPerMember`·`lapseDeleteDays`, 예전 이름도 읽음), v2 에서 올릴 때 자동으로 옮기고 `data/backup-v2-*` 를 남긴다는 것, 앱의 클라우드 연결은 v3 에서 안 됨, 운영자 되기(`로그인: 이름 (uuid)` 줄에서 UUID 를 `admins=` 에), 키·입금 확인 운영, `update.sh`, 백업·되살리기, **다른 컴퓨터로 옮기기(설계 6.9 — "두 곳을 동시에 켜지 않는다" 를 굵게)**, systemd 유닛·타이머 예시. README 의 인용 문구가 로그·화면 문구와 같은지 확인. `cloud/guide/README.txt` 맨 위의 "새 버전은 … 최신 빌드" 문장도 고친다.
- `CLAUDE.md`(프로젝트): 클라우드 절에 회원·라이센스·새 파일·새 하네스 모드·`cloud-N` 릴리스, 빌드·배포 절의 "main 에 푸시하면 … 릴리스" 문장을 `paths-ignore` 와 `cloud.yml` 에 맞게.

- [ ] **Step 1: 스크립트 시험을 먼저 적는다** (`cloud/guide/` 아래가 아니라 이 작업 안의 확인 절차): Git Bash 에서 임시 폴더에 시험 데이터(Task 8 의 `webapi` 가 남긴 폴더 하나를 복사)를 두고 `bash -n` 세 개 → `backup.sh`(변수는 환경 변수로 덮어씀) → `restore.sh` 로 다른 폴더에 풀기 → `diff -r` 가 같음(ledger 포함) → 되살린 폴더로 `CloudApp` 을 켜서 운영자 `GET admin/members` 의 기한이 원래와 같음. 지금은 스크립트가 없어 실패.
- [ ] **Step 2: 구현** (스크립트·Gradle·워크플로·문서)
- [ ] **Step 3: 확인**
  - `./gradlew -p tools/corebuild :cloud:distZip` → zip 안에 `bin/update.sh`·`bin/backup.sh`·`bin/restore.sh`(실행 권한 — `unzip -Z` 로 `-rwxr-xr-x`), `lib/`, `README.txt`, `jamsu-cloud-version.txt` 가 `3.0.0`
  - Step 1 의 백업 → 되살리기 → 켜기 확인 통과 (= 다른 컴퓨터로 옮기기 연습, 설계 6.9)
  - 워크플로 문법: `python -c "import yaml,sys; yaml.safe_load(open(sys.argv[1]))" .github/workflows/cloud.yml` (+ build.yml)
  - 공통 절차 A 전부(버전 문자열이 바뀌어도 통과)
- [ ] **Step 4: Commit** — `git commit -m "클라우드(v3): 클라우드 전용 릴리스(cloud-N)·버전 3.0.0·업데이트/백업/되살리기 스크립트·문서"`

---

### Task 11: 전체 시험 → 노트북에서 사용자와 확인

- [ ] **Step 1: 전체 자동 시험** — 공통 절차 A(모든 서버 없는 모드), B(`cloud`·`web-test.js`·`web-touch-test.js`), C(`cloudnode`), `web-admin-test.js`. 결과 줄을 모두 모은다. 실패가 있으면 superpowers:systematic-debugging 으로.
- [ ] **Step 2: 브랜치 전체 검토** (subagent-driven 의 마지막 검토자 — Review Focus 다섯 가지와 Global Constraints 를 기준으로)
- [ ] **Step 3: 노트북 배포 (사용자와 함께, Task 0.3 모장 승인 뒤)**
  - 브랜치의 `jamsu-cloud.zip` 을 노트북에 (main 에 합치기 전이면 직접 복사). 0.1 의 설치 폴더를 쓰면 v2 데이터가 자동으로 옮겨지는지도 본다(`data/backup-v2-*`).
  - `cloud.properties`: `publicUrl=https://<하위 도메인>`, `msClientId=<웹 전용 ID>`, `premiumMode=allowlist`, `clientIpHeader`, 메모리에 맞춘 `maxActiveSessions`·`JAVA_OPTS=-Xmx…`. systemd 유닛 + 백업 타이머 + `backup.pass`.
  - 사용자가 웹에서 로그인 → 로그의 `로그인: 이름 (uuid)` 를 `admins=` 에 → 다시 켜기 → 운영자 화면.
- [ ] **Step 4: 사용자 시나리오 (설계 7절 7번)** — 운영자가 키를 만든다 → **다른 마이크로소프트 계정**으로 가입(약관·나이) → 키 넣기 → 서버 추가 → 실제 서버에서 잠수 → 입금 요청 → 운영자가 확인 → 기한이 30일 늘어남 → 계정 추가(같은 회원에 둘째 계정) → **1시간 넘게 지난 뒤** 잠수를 다시 시작해 토큰 갱신이 되는지 → 백업 한 번 만들고 되살리기 확인.
- [ ] **Step 5: 마무리** — 결과를 `CLAUDE.md`·메모리에 적는다(못 본 것은 못 봤다고). main 에 합치기·푸시·`cloud-N` 첫 릴리스·`update.sh` 실사용은 **사용자에게 묻고** 한다.
