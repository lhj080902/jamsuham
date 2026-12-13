# 웹 3.9.0 (자잘한 불편 고치기 · 운영 화면 · 관리자) — 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans (Native — 사용자가 앞 계획에서 고른 방식, 마지막에 새 검토자 하나). Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 틀은 그대로 두고 승인된 18가지(폰·공통·운영·디자인)를 클라우드 3.9.0 하나로 낸다.

**Architecture:** 서버는 권한을 정하는 곳 하나(`Roles.kt`)와 운영 자료(거르기·남은 날·지금 사용 중·실시간 소식)를 더한다. 웹은 지금 모듈을 고치고 셋을 새로 둔다 — 뒤로 가기 `nav.js`, 접힌 줄 `fold.js`, 운영의 회원·관리자 `members.js`. 움직임은 CSS 만으로(나타날 때 한 번) 하고 JS 는 사람이 누른 때에만 클래스를 붙인다.

**Tech Stack:** Kotlin/JVM `cloud/`, 빌드 도구 없는 ES 모듈 `cloud/src/main/resources/web/`, PC 하네스 `harness webapi`, Playwright `tools/test-server/cloud/*.js`.

**Spec:** `docs/superpowers/specs/2026-12-13-web-small-fixes-design.md` (모든 글·숫자·표는 여기가 기준). 승인된 그림의 스타일 값: `.superpowers/brainstorm/2026-12-13-web-small-fixes/src/mock.css` (이 PC 에만).

## Global Constraints
- 색표 3종·글꼴·칸 배치·막대·위 탭·경계(900·1200px) 그대로. 빌드 도구·라이브러리 없음. 남이 쓴 글은 `textContent` 로만.
- `Wire.API` 1, `CloudEntry`, `LinkCrypto.LINK_VERSION` 4, `TERMS_VERSION` 2 그대로. `app/`·`core/` 는 건드리지 않는다.
- 3.8.0 화면이 쓰던 경로와 답은 그대로 두고 더하기만 한다.
- 새 글은 모두 `t(한국어, 영어)`. 새 기호는 ▼ ▲ › 만. 이용자에게 보이는 글의 "운영자"는 그대로, 운영 화면의 사람은 "주인"·"관리자".
- 서버 기록에 입력·좌표·비밀 값을 찍지 않는다. 다른 회원의 `MemberHub` 잠금을 잡은 채로 또 다른 회원의 잠금을 잡지 않는다.
- 움직임: 창 8px 0.15초, 탭·펼친 줄 0.12초, 알림 6px 0.15초, 폰 목록↔서버 16px 0.16초, 처리한 입금 줄 0.18초. 닫을 때는 없음. `motion` 설정을 끄거나 기기의 동작 줄이기면 0개.
- 시험: 서버 `h webapi`, 새 브라우저 시험 `web-ui-test.js`(폰·컴퓨터 화면을 스스로 연다. 클라우드 18787 + `stay` 25570), 운영 `web-admin-test.js`(클라우드 18788). 도우미 `.superpowers/helpers/t.sh`.

## Review Focus
1. 뒤로 가기를 아주 빠르게 두 번, 또는 창이 다른 창으로 바뀌는 사이에 누름 → 한 번에 한 겹씩만 닫히고 사이트 밖으로 나가지 않는다. (Task 4)
2. 기억해 둔 서버가 다른 기기에서 지워졌거나, 같은 브라우저에서 다른 회원이 로그인함 → 있는 서버(없으면 빈 안내)로 열리고 오류가 없다. (Task 4)
3. 같은 입금을 두 사람이 거의 동시에 확인함 → 기간은 한 번만 늘고, 늦은 쪽은 "이미 처리한 입금입니다"를 보고 그 줄이 사라진다. (Task 7)
4. 회원 창을 열어 둔 채 관리자에서 빠짐 → 창과 운영 화면이 닫히고 까닭이 보인다. 그 뒤의 요청은 403. (Task 8)
5. 이름이 아주 긴 서버를 여러 개 켜 둔 회원이 "지금 사용 중"에 나옴 → 360px 폰에서도 옆으로 넘치지 않는다. (Task 8)

---

### Task 1: 주인·관리자 (서버)

**Files:** Create `cloud/…/Roles.kt` · Modify `DataStore.kt`(MemberRec), `Sessions.kt`(memberJson·소식), `HttpAdmin.kt`, `HttpLicense.kt`(isAdmin), `Http.kt`(연결 해제·`ROUTE_WORDS` 에 `staff`), `HttpLogin.kt`·`Http.kt`(연결), `CloudApp.kt` · Test `tools/corebuild/harness/…/WebApiTest.kt`

**Interfaces — Produces:**
```kotlin
enum class Role { NONE, STAFF, OWNER }
class Roles(config: Config, store: DataStore) {
    fun of(m: MemberRec): Role        // 지금 할 수 있는 일: 주인 = 계정 하나라도 admins= / 관리자 = staffSince != null && !suspended && 계정 1개 이상
    fun marked(m: MemberRec): Role    // 표시·보호: 정지돼 있어도 관리자는 STAFF
    fun grant(id: String, by: String, now: Long): Grant   // Done(MemberRec) | NoMember | Already | Suspended | NoAccount
    fun remove(id: String): MemberRec?                    // 관리자가 아니면 null
}
// MemberRec 끝에: val staffSince: Long? = null, val staffBy: String? = null   (staffBy = "admin:<uuid>")
fun SessionManager.roleChanged(memberId: String)          // 그 회원의 열린 화면에 SSE role {admin, owner} (지금 권한 — 바뀌지 않았어도 보내도 됨)
fun nameOfBy(store: DataStore, by: String?): String?      // admin:<uuid> → 그 계정의 닉네임(없으면 uuid 앞 8자), member:<id> → 회원 이름, system → null
```
- `memberJson` = `admin`(of != NONE) + `owner`(of == OWNER). `me`·hello 가 같이 쓴다.
- `GET admin/staff` → `{staff:[{id,name,accounts,role:"owner"|"staff",since,byName,suspended}]}` 주인 먼저, 그다음 추가한 차례. `POST admin/staff {member}`, `DELETE admin/staff/{id}`. 모두 주인만.
- 거절: 주인 일 → 403 `owner_only` "주인만 할 수 있습니다". 관리자가 주인·관리자(`marked != NONE`, 자기 포함)의 extend·set·suspend·unsuspend·입금 confirm·reject → 403 `staff_target` "주인과 관리자의 이용권은 주인만 바꿀 수 있습니다". 추가: 이미 주인·관리자 409 `already_staff`, 정지 409 `suspended`, 계정 없음 409 `no_account`, 없는 회원 404. 보통 회원은 지금처럼 403 `forbidden`.
- `by` 는 주인이면 `admins=` 계정, 관리자면 로그인한 계정(없으면 첫 계정).
- `roleChanged` 를 부르는 곳: 추가·빼기, 정지·풀기, 계정 연결(새 회원과 옛 회원 둘 다), 연결 해제. 로그 `[운영] 이름: 관리자 추가 — 대상`, `… 관리자 뺌 — 대상`.

- [ ] **Step 1: 실패하는 시험** (`webapi`, 주인 `ApiAdmin` · 관리자 `ApiStaff` · 보통 `ApiPlain` · 정지된 관리자)
  - `관리자: 추가하면 me.member.admin=true·owner=false, 주인은 둘 다 true`, `관리자: 열린 화면에 role 소식 (추가·빼기·정지·풀기)`
  - `관리자: 할 수 있는 일 표` — 경로마다 (주인, 관리자, 보통, 정지된 관리자) 상태 코드를 한 표로: `GET summary/keys/members/deposits/site` 200·200·403·403, `POST keys` 같음, `PUT site`·`GET|POST|DELETE staff` 200·403 `owner_only`·403·403, 보통 회원의 extend·set·suspend·unsuspend·입금 확인·거절 200·200·403·403, 주인·관리자·자기에게 그것들 → 관리자는 403 `staff_target`(정지된 관리자가 대상이어도)
  - `관리자: 뺀 바로 다음 요청부터 403`, `관리자: 추가할 수 없는 회원 (이미·주인·정지·없는 회원·계정 없음)`, `관리자: 계정이 다른 회원에게 옮겨 가 하나도 없으면 멈추고, 옛 회원·새 회원 모두 role 소식`(주인의 계정을 옮겨 받으면 주인), `관리자: 탈퇴했다가 다시 가입하면 관리자가 아님`, `관리자: 서버를 다시 켜도 그대로`, `관리자: 이용 기간이 없으면 잠수는 못 함`(402/403 지금 코드 그대로)
- [ ] **Step 2:** `h webapi` → 새 항목이 없는 경로·키라서 실패 (RED)
- [ ] **Step 3:** 구현 — **Step 4:** `h webapi` 모두 통과, `h members`·`h license` 그대로 — **Step 5:** 커밋

### Task 2: 운영 자료와 실시간 소식 (서버)

**Files:** Modify `HttpAdmin.kt`, `HttpLicense.kt`(입금 요청·취소 뒤 소식), `Sessions.kt`(지금 사용 중·알리기) · Test `WebApiTest.kt`

**Interfaces — Consumes:** Task 1 의 `Roles`·`nameOfBy`. **Produces (JSON — 웹 Task 7·8 이 씀):**
```
GET admin/summary  + usingMembers, usingSessions, soonMembers, suspendedMembers   (있던 members·activeMembers·pendingDeposits 그대로)
GET admin/members?q=&filter=using|active|soon|suspended|none   → {members, total, sessions}   total·sessions = 자르기(200) 전의 회원 수·켜 둔 잠수 수. 모르는 filter 는 400
  줄 + role(null|staff|owner — marked), source, daysLeft(null = 무기한·기한 없음·쓸 수 없음), now(null|{servers:[{name,address,account,state,since}], screens})
GET admin/keys?unused=1     안 쓰고 취소하지 않은 것만. 줄 + createdByName, mine(요청한 사람이 만든 것)
GET admin/deposits          줄 + decidedByName, current{until,forever,sessions,suspended,role}(대기 중이고 회원이 있을 때)
GET admin/members/{id}/ledger  줄 + byName
SSE deposit {pending, deposit{id,status,depositor,amount}}   of(m) != NONE 인 회원의 열린 화면에만
```
```kotlin
fun daysLeft(until: Long, now: Long): Int          // 한국 날짜의 차이 (0 = 오늘 끝남)
fun SessionManager.nowOf(memberId: String): JsonObject?     // 그 회원 잠금 하나만. 잠수 = status.state.isActive(), screens = 열린 실시간 연결 수
fun SessionManager.notifyStaff(type: String, data: JsonObject)  // 잠금 밖에서, 허브가 있는 회원 가운데 권한이 있는 사람에게
```
- `soon` = `source=="license"` && !forever && daysLeft ≤ 7. `active` = allowance.active. `none` = !active && !suspended. `using` = now != null — 잠수를 켜 둔 회원 먼저, 그다음 최근 로그인. `soon` 은 끝나는 때 순.
- `now` 에는 이름·주소·계정 이름·상태 이름·접속한 때만 (상태 글·채팅·좌표 없음).
- 소식은 요청·취소(이미 반영돼 있던 것 포함)·확인·거절 뒤에.

- [ ] **Step 1: 실패하는 시험** — `남은 날: 오늘 23:59 끝남 0, 내일 00:00 1, 30일 뒤 30`(고정 시각으로 `daysLeft` 직접), `거르기마다 나오는 회원`(무기한·무료 명단·3일 남음·40일 남음·정지·없음 여섯 사람), `곧 끝남은 끝나는 순`, `지금 사용 중: 사이트만·잠수만·둘 다, 끄면 빠짐`, `지금 사용 중의 줄에 이름·주소·계정·상태·때만`, `요약의 수 = 거르기의 total`, `안 쓴 키만`, `처리한 사람 이름 (키·입금·기록)`, `입금 줄의 지금 기간`, `입금 소식: 요청·취소·확인·거절마다 주인·관리자에게만`(보통 회원·정지된 관리자에게 안 감)
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** `h webapi` 통과, 경로 가리기 시험 그대로 — **Step 5:** 커밋

### Task 3: 움직임 설정과 창·알림·단추의 바탕

**Files:** Modify `WebSettings.kt`(FLAGS 에 `motion`), `web/look.js`·`settings.js`·`ui.js`·`style.css`·`account.js`·`chatlog.js`·`index.html` · Create `tools/test-server/cloud/web-ui-test.js` · Test 그것 + `WebApiTest.kt`

**Interfaces — Produces (`ui.js`):**
```js
export const dialogHooks = { changed: () => {} };      // 창이 열리거나 닫힐 때마다 (Task 4 가 씀)
export const windowOpen = () => boolean;               // 닫을 수 있는 창이 떠 있는가 (약관 동의 창은 false)
export function placeToast();                          // 알림 자리를 다시 맞춘다 (창·탭이 바뀔 때)
export const loading = () => HTMLElement;              // 거품 세 개 — 0.2초 뒤부터 보임 (CSS 지연)
export function loadingDialog(title);                  // 거품이 든 창을 먼저 띄운다. 돌려주는 () => boolean = 아직 그 창인가 (닫았으면 false → 내용을 띄우지 않음)
```
- 알림 자리: 창이 떠 있으면 그 창의 `.actions`, 아니면 `#chat-down` → `#send` → `#p-move .pad-row` 가운데 처음 보이는 것의 위 8px, 없으면 24px. `pointer-events: none`.
- `.dialog .actions` 는 `position: sticky` 로 창 아래에. `actions()` 에서 위험한 단추를 왼쪽 끝으로 떼는 것은 클래스 `apart` 를 준 단추만 (서버 설정 [삭제], 회원 창 [이용 정지]).
- 계정 창: [회원 탈퇴] 는 내용의 맨 끝(안내 글 아래)으로, 아래 줄은 [로그아웃][닫기]. 계정 창·채팅 기록 창은 답을 기다리는 동안 `loadingDialog`.
- `html.no-motion` 과 `prefers-reduced-motion: reduce` 에서 `animation`·`transition` 모두 끔. `motion` 은 `look.js` 가 그리기 전에 붙인다.

- [ ] **Step 1: 실패하는 시험** — `webapi`: `motion 저장·틀린 값 400`. `web-ui-test.js`: `서버 설정 창(360×640)을 열자마자 [저장] 이 보임`, `내용을 스크롤해도 그대로, 마지막 내용이 단추에 안 가림`, `[삭제] 는 왼쪽 끝`, `[회원 탈퇴] 는 내용 끝 — 열었을 때 화면 아래 줄에는 [로그아웃][닫기]만`, `알림이 채팅 입력칸과 안 겹침 · 창 단추와 안 겹침 · 폰 지도의 점프 단추와 안 겹침`, `알림 자리를 눌러도 그 아래 [전송] 이 눌림`, `창이 뜰 때 움직임 하나, 0.4초 뒤 도는 움직임 0개`(`document.getAnimations()`), `화면 움직임을 끄면 창을 열어도 0개 · 동작 줄이기도 0개`, `답을 1초 늦추면 계정 창에 거품이 먼저, 닫으면 다시 안 뜸`, `답이 바로 오면 거품이 안 보임`
- 폰의 목록 ↔ 서버: 사람이 고르거나 돌아갈 때만 (`select()` 가 처음 불린 뒤 `body.slide`) — 사이트를 열 때 목록이 밀려 들어오지 않게.
- [ ] **Step 2:** RED — **Step 3:** 구현 (단추의 마우스 올림·누름 반응, 탭·창·알림·폰 목록↔서버 움직임 CSS 포함) — **Step 4:** GREEN, 디자인 3종 × 밝게/어둡게의 창 하나씩 그림으로 봄 — **Step 5:** 커밋

### Task 4: 뒤로 가기와 보던 서버

**Files:** Create `web/nav.js` · Modify `session.js`(select·onHello), `main.js`, `admin.js`(열고 닫기), `layout.js`(모양이 바뀔 때) · Test `web-ui-test.js`

**Interfaces — Consumes:** `dialogHooks`·`windowOpen`·`closeDialog`. **Produces (`nav.js`):**
```js
export function wireBack({ window, admin, server });  // 겹마다 닫는 함수 (main.js 가 준다)
export function startBack();      // 첫 실시간 소식 뒤(또는 로그인 화면)에 한 번 — 그때부터 방문 기록을 맞춘다
export function syncBack();       // 겹이 바뀌었을 때 (한 차례에 여러 번 불러도 한 번만 맞춘다)
export const wasViewing;          // 새로고침하기 전에 서버를 보고 있었나 (불러올 때 history.state 로 한 번 정함)
```
- 방문 기록의 값 `history.state = { back: ['server','admin','window'] 가운데 지금 겹 }`. 겹이 늘면 겹마다 `pushState` 하나, 줄면 `history.go(-n)` 하나.
- 우리가 부른 `go` 를 기다리는 동안은 새로 맞추지 않고 `popstate` 뒤에 다시 맞춘다. `popstate` 의 깊이가 우리가 부른 것과 같으면 우리 것, 더 얕으면 사람이 더 누른 것 → 위에서부터 그 깊이까지 닫는다. 깊이가 겹보다 깊으면(앞으로 가기) 되돌린다. 1초 안에 `popstate` 가 없으면 지금 자리의 값을 겹으로 바꿔 적고 만다.
- `session.js`: `select(id)` 가 `localStorage jamsu_last_server` 에 적는다. `enter()` 뒤 첫 hello 에서 한 번 `openFirst()` — 넓은 화면: 적어 둔 것 → 잠수 중인 첫 서버 → 첫 서버. 한 칸: `wasViewing` 이고 적어 둔 서버가 있을 때만.

- [ ] **Step 1: 실패하는 시험** (폰 360×740 터치, 컴퓨터 1280×800)
  - 폰: `서버 → 설정 창 → 뒤로 = 창만 닫힘 → 뒤로 = 목록 → 뒤로 = 사이트 밖`, `← 로 닫은 뒤 뒤로 = 사이트 밖(한 번에)`, `창을 다섯 번 여닫아도 뒤로 한 번에 한 겹`, `운영 화면 위의 창 → 뒤로 세 번`, `앞으로 가기는 아무 일도 안 함`, `서버를 보다 새로고침 → 그 서버, 뒤로 = 목록`, `창을 열어 둔 채 새로고침 → 창은 없고 뒤로 = 목록`, `목록에서 새로고침 → 목록`
  - 컴퓨터: `창만 뒤로 가기로 닫힘, 서버는 그대로`, `새로고침하면 보던 서버`, `처음 열면 잠수 중인 서버`, `[취소] 로 창이 다른 창으로 바뀌는 확인 창도 한 겹`
  - Review Focus 1: `빠르게 두 번 = 두 겹, 사이트 안` (`history.back()` 을 잇따라), `창을 닫자마자 다른 창을 여는 사이 뒤로`. Review Focus 2: `적어 둔 서버가 지워졌으면 첫 서버 · 다른 회원으로 로그인해도 오류 없음`
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** GREEN — **Step 5:** 커밋

### Task 5: 맨 아래로 단추 · 서버 목록 · 시작/끊기

**Files:** Modify `chat.js`·`session.js`·`index.html`·`style.css` · Test `web-ui-test.js`, `web-test.js`(바뀐 목록)

- `#chat-down`(`.down-slot` 안, `#suggest` 앞): `reading.bottom` 이 아니면 보임. 글 `▼ 맨 아래로` / `▼ 새 채팅 N`(999 넘으면 `999+`). N = 위를 읽는 동안 온 줄 수, 맨 아래로 가거나 서버를 바꾸면 0.
- 서버 줄: `.name` → `.st`(접속 중이면 `.on`, 두 줄까지) → `.addr` → `.acct-need`·`.where`(app·other 만) → `.tags`(`.tag.menu` 메뉴 열림, `.tag.death` 사망). `menu`·`death` 소식에도 목록을 다시 그린다.
- `busy: Map<sid, {want, answered, timer}>`: 누르는 순간 `#btn-toggle` 이 잠기고 "시작하는 중"·"끊는 중" + 거품. 답이 왔고 상태가 원하던 쪽이면 풀림, 늦어도 답 뒤 2초. 거절이면 바로 풀고 지금의 까닭 창. 끊기의 확인 창은 그대로(누른 뒤부터 잠김).

- [ ] **Step 1: 실패하는 시험** — `위로 올리면 ▼ 맨 아래로, 새 줄 12개면 ▼ 새 채팅 12, 누르면 맨 아래로 가고 사라짐`(`flood`), `다른 서버로 옮기면 수는 처음부터`, `▼ 단추가 채팅 글 위에 있어도 입력칸·추천을 안 가림`, `목록: 상태가 주소보다 앞, 190px 에서 "재접속 대기 (24초)" 가 안 잘림`, `메뉴가 열리면 "메뉴 열림", 죽으면 "사망", ✕ 로 닫으면 사라짐`, `"클라우드에서 실행 중" 줄 없음`, `답을 1초 늦춰도 [시작] 이 0.1초 안에 "시작하는 중", 두 번 눌러도 요청 하나`, `거절되면 바로 [시작] 으로`, `누른 뒤 다른 서버로 가면 그 서버의 단추는 안 잠김`
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** `web-ui-test.js`·`web-test.js` GREEN — **Step 5:** 커밋

### Task 6: 접힌 줄 (인벤토리·접속자) · 3단의 탭

**Files:** Create `web/fold.js` · Modify `inventory.js`·`session.js`·`layout.js`·`state.js`·`index.html`·`style.css` · Test `web-ui-test.js`, `web-test.js`, `web-touch-test.js`

**Interfaces — Produces:**
```js
/** 접힌 줄 묶음: 한 번에 하나만, 다시 그려도 열쇠가 같은 줄은 펼친 채로. body = null 이면 누를 수 없는 줄 */
export function folds() → { row(key, cls, headNodes, body: (() => Node[]) | null): HTMLElement, drawn(): void }  // drawn = 다 그린 뒤: 펼친 열쇠가 이번에 없었으면 접은 것으로
// layout.js: export const isFour;   state.js: lowTab: 'status'
```
- 열쇠: 인벤토리 `서버|칸 묶음|칸 번호|아이템 id`, 접속자 `서버|닉네임`. 사람이 눌렀을 때만 `.in`(나타나는 움직임), 다시 그릴 때는 없음.
- 3단(901~1199): `#p-status` 를 `.side-box` 의 탭 줄 아래로 옮기고 `[data-side=status]` 탭을 보인다. `shown()`: 4칸은 지금 그대로, 3단은 `state.lowTab` 하나만. 지도 아래 남기는 높이 `LOW_MIN` = 3단이고 마우스 기기면 250, 아니면 190. `.keys-only.hint` 는 3단이고 높이 800px 이하면 숨김.

- [ ] **Step 1: 실패하는 시험** — `1440×860 에서 인벤토리 9줄 이상 보임`, `누르면 펼침 · 다른 줄을 누르면 앞 줄은 접힘 · Enter 로도`, `개수가 바뀌어 다시 그려도 펼친 채, 그 칸의 아이템이 바뀌면 접힘, 서버를 바꾸면 접힘`, `펼친 채 다시 그릴 때 움직임 0개`, `접속자 8명의 이름이 안 잘림, 누르면 [차단][신고], 차단하면 줄에 "차단함" + [해제], 내 줄은 못 누름`, `1180×720 에서 접속자 4명 이상`, `3단: 상태·접속자·인벤토리 탭 하나로, 처음은 상태`, `4칸 ↔ 3단 ↔ 한 칸을 오가도 보이던 것이 남음`, `1138×712 터치의 지도 크기 = 3.8.0 과 같음`(고치기 전에 잰 값으로)
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** 세 시험 GREEN (버튼을 바로 누르던 기존 항목은 먼저 펼치게) — **Step 5:** 커밋

### Task 7: 운영 화면 — 숫자·입금·키·판매 설정

**Files:** Modify `web/admin.js`(껍데기·숫자·입금·키·판매 설정), `index.html`, `style.css`, `state.js`(owner), `main.js`, `session.js`(`deposit`·`role` 소식) · Test `web-admin-test.js`

**Interfaces — Consumes:** Task 2 의 JSON. **Produces:**
```js
export function showAdminTab(name, { filter });   // 숫자·탭이 부른다
export function onDeposit(d); export function onRole(d);   // session.js 의 실시간 소식
export { field, btn, num, text, guard, newRef, untilText };  // members.js 가 씀
```
- `#admin-sum` 다섯 단추(`data-go` = deposits·using·active·soon·suspended): 입금 대기 · 지금 사용 중 · 이용권 있음 · 곧 끝남 · 정지. 지금 보는 것에 `.sel`.
- 탭 다섯, 판매 설정·관리자는 `state.owner` 일 때만. 제목 "운영". 내용 최대 900px 가운데.
- 입금 줄·묻는 창·처리한 줄은 스펙 12번 그대로. 미리 보기 = `무기한이면 무기한, 아니면 max(지금, 지금 기한) + 일수`. 관리자가 볼 때 대상이 주인·관리자면 단추 대신 "주인만 확인할 수 있습니다".
- 확인·거절이 끝나면 그 줄이 0.18초에 사라지고 목록을 새로 받는다. 409 면 까닭을 띄우고 바로 새로 받는다. `deposit` 소식은 숫자·목록을 새로 받되, 내 처리가 끝나기 전이면 그 뒤로 미룬다.
- `role` 소식: `state.admin`·`owner` 를 바꾸고 단추·탭을 다시. 권한이 없어졌고 운영 화면이 열려 있으면 창까지 닫고 "관리자에서 빠져 운영 화면을 닫았습니다".

- [ ] **Step 1: 실패하는 시험** (주인·회원 두 브라우저, 폰 하나) — `숫자 다섯 개와 누르면 그 목록`, `입금 줄: 입금자·금액이 첫 줄`, `[입금 확인] → 묻는 창의 끝나는 날 = 실제로 늘어난 날`, `묻는 창의 단추를 두 번 눌러도 요청 하나`, `정지된 회원이면 그 글`, `새 입금이 1초 안에 줄·숫자·알림으로`, `회원이 취소하면 줄이 사라짐`, `키: 안 쓴 것만 → 켜면 모두, 남이 만든 키에는 이름`, `판매 설정의 [저장] 이 늘 보임`, `360px·아주 크게·영어에서 탭 글과 머리 줄 제목이 안 잘림`. Review Focus 3: `두 브라우저가 같은 입금을 확인 → 하나는 409 글, 기간은 한 번`
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** GREEN — **Step 5:** 커밋

### Task 8: 운영 화면 — 회원·지금 사용 중·관리자

**Files:** Create `web/members.js` · Modify `admin.js`(탭 연결, 회원 부분을 옮김), `style.css` · Test `web-admin-test.js`

**Interfaces — Consumes:** Task 7 의 도우미. **Produces:** `export function tabMembers(body, filter)`, `export function tabStaff(body)`, `export function tickMembers()`(10초 — 지금 사용 중을 보고 있고, 문서가 보이고, 창이 없을 때만. 다른 거르기는 한국 날짜가 바뀌었을 때만).
- 거르기 단추 여섯, 줄(`button.mem-row` 격자), 회원 창(남은 날 크게 → 지금 → 기간 늘리기 → 접어 둔 날짜 정하기 → 기록 → [이용 정지] 왼쪽·[닫기])은 스펙 13·18번과 승인된 그림 그대로.
- 기록 글: key "키를 넣음, 30일 늘림 → 날짜" · deposit "입금 D3 확인, …" · admin_extend "30일 늘림 → 날짜" · admin_set "끝나는 날을 날짜로 정함"(무기한·이용권 없앰) · suspend "이용 정지"(사유) · unsuspend "정지를 풂". 동시 수가 바뀌면 덧붙임. 처리한 사람 이름은 `byName`.
- 관리자가 주인·관리자의 창을 열면 바꾸는 칸 대신 "주인과 관리자의 이용권은 주인만 바꿀 수 있습니다."
- 관리자 탭: 있는 사람(주인은 "설정 파일에 적힌 계정 · 여기서는 뺄 수 없음"), 찾기(빈 칸이면 결과 없음, 8명까지), 추가·빼기는 한 번 더 묻고(추가하는 창에 계정 이름 모두), 아래에 믿는 사람만 추가하라는 글.

- [ ] **Step 1: 실패하는 시험** — `거르기마다 나오는 회원`, `42일 남음·오늘 끝남·무기한·정지됨 글`, `[30일] 미리 보기 = 실제로 늘어난 날`, `무기한이면 늘리는 칸이 없음`, `기록이 읽는 글로, 처리한 사람 이름`, `지금 사용 중: 다른 브라우저의 회원이 서버 이름·시간과 함께, 창을 닫으면 빠짐`, `회원 창의 "지금" 칸`, `관리자 추가 → 그 사람의 화면에 [운영] 이 바로, 판매 설정·관리자 탭은 없음`, `관리자가 주인의 창을 열면 바꾸는 칸이 없음`. Review Focus 4: `회원 창을 열어 둔 채 빠지면 창과 운영 화면이 닫히고 글`. Review Focus 5: `이름 64자 서버 셋을 켠 회원의 줄이 360px 에서 안 넘침`
- [ ] **Step 2:** RED — **Step 3:** 구현 — **Step 4:** GREEN — **Step 5:** 커밋

### Task 9: 패치노트·버전·문서·전체 시험

**Files:** Modify `cloud/version.properties`(3.9.0), `web/patchnotes.js`, `web/privacy-ko.html`·`privacy-en.html`, `docs/CLOUD.md`, `cloud/guide/README.txt`, `CLAUDE.md`

- 패치노트는 이용자 글만(뒤로 가기, 알림 자리, ▼ 단추, 보던 서버, 창 아래 단추, 인벤토리·접속자, 서버 목록, 시작 표시, 움직임과 끄는 법). 운영 화면 이야기는 릴리스 글에만.
- 방침: 누가 볼 수 있는지 한 줄 + "바뀐 점"에 날짜 한 줄 (스펙 18번). `TERMS_VERSION` 은 그대로.
- [ ] **Step 1:** `notes-test.mjs` 가 3.9.0 글이 없어 실패하는 것을 봄 → 글을 적고 GREEN
- [ ] **Step 2:** 문서 (스펙 "고칠 문서")
- [ ] **Step 3:** 전체 시험 `.superpowers/helpers/full.sh` + `web-ui-test.js`, `grep` 으로 실패 0
- [ ] **Step 4:** 그림으로 봄: 디자인 3종 × 밝게/어둡게 × (폰·3단·4칸·운영), 영어, 글자 "아주 크게"
- [ ] **Step 5:** 커밋 → 마지막 검토(새 검토자) → 고침 → 사용자에게 (main 에 합치고 내는 것은 물음)
