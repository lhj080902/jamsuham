# 건의·문의 창 구현 계획 (클라우드 3.13.0)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. 사용자 결정(2027-01-01 "먼저 만들건 너 추천대로 진행", 2026-12-29 "질문은 맨 나중에, 웬만한 작업들은 전부 너의 추천대로")으로 묻지 않고 끝까지 만들고, 검토는 끝에 새 검토자가 브랜치 전체를 한 번 본다.

**Goal:** 회원이 웹에서 글과 사진을 보내고, 주인·관리자가 운영 화면에서 상태를 바꾸고 답하며, 기각하면서 이용을 바로 막을 수 있다.

**Architecture:** 서버는 규칙과 저장(`Feedback.kt`, `data/feedback.json` + `data/` 밖의 사진 폴더)과 주소(`HttpFeedback.kt`)를 나눈다. 이용 막기는 지금의 `License` 를 그대로 부르고, 바뀐 것은 실시간 소식으로 보낸 사람과 운영자에게 간다. 웹은 보내는 화면(`feedback.js`)과 운영 탭(`inbox.js`)을 새로 두고, 쓰던 칸을 건드리지 않는 목록 하나를 같이 쓴다.

**Tech Stack:** Kotlin/JVM(JDK `HttpServer`, Gson), 빌드 도구 없는 ES 모듈 웹, 하네스(`tools/corebuild/harness`), Playwright(크롬·webkit).

**Spec:** `docs/superpowers/specs/2026-12-29-feedback-panel-design.md` (Unresolved 는 2027-01-01 사용자가 모두 답함: 약관 재동의 안 받음, 보관 기간·300MB 그대로)

앱 2.12.0 은 노트북이 3.13.0 이 된 뒤에 따로 계획한다. 이 계획은 앱이 쓸 주소와 소식까지만 만든다.

## Global Constraints

- 그대로: `Wire.API` 1, `LinkCrypto.LINK_VERSION` 4, `CloudEntry`, `TERMS_VERSION` 2, 설정 파일(새 줄 없음), 게임 토큰의 권한(아무것도 열지 않음), 가벼운 소식(`events?only=control`).
- 한도: 하루 5개 · 열린 것 10개 · 글 2,000자 · 사진 3장(한 장 2MB, 가로세로 4,096 이하) · 한 건에 글 30개 · 사진은 보낸 지 10분 안. 보관: 끝난 지 30일 지난 사진, 1년 지난 건, 사진 합계 300MB.
- 글·사진·까닭은 서버 기록(로그)에 적지 않는다. 기록은 `[문의] F12 접수 — 닉네임 (버그)` 꼴까지만.
- 앱 토큰에는 '이용권·입금' 건이 목록·소식·주소 어디로도 보이지 않는다.
- 서버에서 온 글자는 웹에서 `textContent` 로만. 글은 `t('한국어', 'English')`. 사진 미리보기는 CSP 때문에 `blob:` 을 쓰지 않는다.
- 파일은 모두 CRLF. 시험에서 `dose.kr` 을 시작하지 않는다. `main` 푸시(= 릴리스)는 사용자에게 따로 묻는다.

## Review Focus

1. 글을 쓰는 중에 소식이 오거나(다른 사람의 새 문의·답), 창을 열었다 닫거나, 새로고침한다 → 쓰던 글·커서·한글 조합이 그대로다 → Task 4 `소식이 와도 쓰던 칸 그대로`, Task 5 `답을 쓰는 중에 새 문의가 와도`.
2. 두 운영자가 같은 건을 거의 동시에 처리하거나, 그 사이 보낸 사람이 지운다 → 늦은 쪽은 까닭을 듣고 목록이 새로워지며 이용 기간은 한 번만 바뀐다 → Task 3 `늦은 처리는 거절`.
3. 사진을 올리다 끊기거나 일부만 올라간다 → 글은 남고 그 사진만 다시 보낼 수 있으며, 반쪽 파일이 남지 않는다 → Task 1 `잘린 사진`, Task 4 `안 올라간 사진만 다시`.
4. 세로로 아주 긴 캡처·옆으로 누운 폰 사진·투명한 PNG·열 수 없는 파일(HEIC) → 글씨가 읽히는 크기로, 바로 선 채, 흰 바탕으로 줄고, 못 여는 것은 까닭이 나온다 → Task 4 `사진 줄이기`.
5. 보내는 사이 탈퇴하거나 그 건을 지운다 → 주인 없는 글과 사진이 남지 않는다 → Task 2 `탈퇴와 겹친 보내기`.

---

### Task 1: 규칙과 저장

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Feedback.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/FeedbackTests.kt` (`internal fun feedbackTest(): Boolean`), Modify: `Harness.kt` (모드 `feedback`)

**Interfaces — Produces:**

```kotlin
data class FeedbackMsg(val by: String, val at: Long, val text: String)            // by = "member" 또는 "admin:<uuid>"
data class FeedbackRec(val id: String, val member: String, val kind: String, val about: String, val createdAt: Long, val status: String,
    val closedAt: Long?, val pics: List<Int>, val picsMade: Int, val messages: List<FeedbackMsg>, val staffAt: Long?, val seenAt: Long?)
    // open: new|working · waits: 운영자가 볼 것 · unread: 보낸 사람의 새 답
class Feedback(file: File, picsDir: File, clock: () -> Long = System::currentTimeMillis, picsCap: Long = 300L * 1024 * 1024) {
    fun create(member: String, kind: String, text: String, about: String): FeedbackRec
    fun add(id: String, text: String): FeedbackRec
    fun seen(id: String): FeedbackRec
    fun delete(id: String): FeedbackRec
    fun decide(id: String, was: String, status: String, text: String, by: String, first: (FeedbackRec) -> Unit = {}): FeedbackRec
    fun addPic(id: String, raw: ByteArray): FeedbackRec
    fun pic(id: String, n: Int): File?            // 목록에 있고 파일도 있을 때만
    fun dropPics(id: String): FeedbackRec
    fun find(id: String): FeedbackRec?
    fun of(member: String): List<FeedbackRec>     // 최근 것부터
    fun all(): List<FeedbackRec>
    fun dropMember(member: String)
    fun sweep(); fun start(); fun close()
}
internal fun cleanJpeg(raw: ByteArray): ByteArray?   // 위치·기기 정보를 뗀 JPEG, 못 쓰는 것이면 null
```

규칙을 어기면 `ApiError(상태, 코드, 글)` 를 던진다: 400 `bad_request`·`bad_text`·`bad_picture`, 404 `not_found`, 409 `limit`·`closed`·`rejected`·`changed`·`late`·`full`, 413 `too_large`, 429 `rate_limited`.

- [ ] **Step 1: 실패하는 시험** — 시계를 손으로 돌리는 `Feedback` 하나로 (이름 = `c.check` 의 첫 인자):
  - `보내면 접수됨, 번호는 이어서`: `F1`·`F2`, `status == "new"`, `waits`, `!unread`; 다시 읽어도(새 `Feedback`) 같고 다음 번호는 `F3`
  - `글: 앞뒤 빈칸을 떼고 줄바꿈은 둠, 비었거나 2,001자면 거절`, `모르는 종류는 거절`, `함께 보낸 글은 100자까지·제어 문자 뺌`
  - `하루 5개 — 지워도 세고, 하루 지나면 다시`, `열린 것 10개까지, 하나 끝나면 다시`
  - `상태: 접수됨→처리중→처리완료→처리중→기각`: 그때마다 `unread`, `seen` 뒤 아님; `closedAt` 은 끝났을 때만
  - `못 바꾸는 것`: `was` 가 지금과 다르면 `changed`(그리고 `first` 를 부르지 않음), 끝난 것을 바로 다른 끝으로 `changed`, 글 없는 기각·글 없는 처리중→처리중 `bad_text`
  - `first 가 던지면 상태도 그대로`
  - `덧붙이면 볼 것으로`: 처리중에서 `add` → `waits`, 상태 그대로; 답하면 아님. 끝난 것에는 `closed`, 30개가 차면 `limit`(운영자는 그래도 처리할 수 있음)
  - `같은 순간의 답과 덧붙임도 차례가 있음`: 시계를 멈춰 두고 `decide` → `add` → `waits`; `seen` → `decide` → `unread`
  - `지우기`: 사진 파일까지, 기각된 것은 `rejected`
  - `사진 3장까지·10분까지·끝난 것에는 안 됨`, `사진만 지운 뒤 번호를 다시 쓰지 않음`(다음은 2)
  - `위치 정보가 떨어짐`: APP1(EXIF, `GPS` 글자)·COM·끝 뒤에 붙인 글이 결과에 없고, `ImageIO` 로 가로세로가 그대로
  - `잘린 사진·PNG·가로 4,097·빈 몸통은 bad_picture`, `2MB 를 넘으면 too_large`, 그때마다 사진 폴더에 파일이 없음
  - `합계를 넘으면 끝난 것의 오래된 사진부터, 그래도 넘으면 full`
  - `정리`: 끝난 지 30일 지난 사진, 1년 지난 건, 기록에 없는 파일은 30일 지난 것만
  - `파일이 깨졌으면 원본을 남기고 빈 목록으로`, `회원 지우기: 그 회원 것만 사진까지`
- [ ] **Step 2: 실패 확인** — `. .superpowers/helpers/t.sh; build` → `Feedback` 이 없어 컴파일 실패.
- [ ] **Step 3: 구현** — 저장은 `Deposits` 와 같은 방법(통째로, 못 읽으면 `.broken-`). 모든 메서드 `@Synchronized`. 한 건 안의 때는 늘 앞의 것보다 크게(`maxOf(clock(), 마지막 때 + 1)`). 하루 한도는 `RateLimiter(clock)` 로 성공한 것만 센다. 사진은 임시 파일에 쓰고 이름을 바꾼 뒤 기록에 적는다. `cleanJpeg` 는 마커를 끝(`FFD9`)까지 훑는다: SOF 의 가로세로 확인, APP1~APP13·APP15·COM 과 미리보기가 든 APP0 은 떼고, 끝 뒤는 버리고, 끝이 없으면 null. 정리는 데몬 스레드 하나로 켠 직후와 한 시간마다.
- [ ] **Step 4: 통과 확인** — `h feedback`
- [ ] **Step 5: 커밋** — `서버: 건의·문의를 담아 두는 곳과 규칙, 사진 확인`

---

### Task 2: 회원 쪽 주소와 소식

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/HttpFeedback.kt`
- Modify: `Http.kt`(부품·경로 한 줄·`ROUTE_WORDS`), `HttpLink.kt`(`appMay`), `CloudApp.kt`(`feedback`, 켜고 끄기), `Members.kt`(`leave`), `Sessions.kt`(`hello`, 보낸 사람 소식)
- Test: `FeedbackTests.kt`, `AppLinkTests.kt`·`GameLinkTests.kt`(허용 목록)

**Interfaces:**
- Consumes: Task 1
- Produces: `GET feedback` → `{items, unread}` · `POST feedback {kind, text, about}` → `{item}` · `POST feedback/{id}/pics`(몸통 JPEG) → `{item}` · `GET feedback/{id}/pics/{n}` · `POST feedback/{id}/messages {text}` → `{item}` · `POST feedback/{id}/seen` · `DELETE feedback/{id}`. `item` = `{id, kind, about, createdAt, status, pics, messages: [{staff, at, text}], unread}`.
  SSE `feedback {unread, item: {id, kind, status}}`, hello 의 `feedbackUnread`. `HttpApi.feedbackChanged(f: FeedbackRec, fresh: Boolean)`(Task 3 도 부른다), `SessionManager.feedbackChanged(f: FeedbackRec)`.

- [ ] **Step 1: 실패하는 시험** — `LinkRig` 로 회원 둘(Ann·Bob)과 Ann 의 앱·게임:
  - `이용권이 없어도 보냄`: `premiumMode=allowlist` 에서 200, `GET feedback` 에 그대로; `약관에 동의하기 전에는 terms_required`
  - `남의 것은 모두 404`: 보기·덧붙이기·봤음·지우기·사진 넣기·사진 보기
  - `사진: image/jpeg·nosniff·sandbox, 같은 것을 다시 물으면 304`
  - `정지되면 보기와 봤음만`: 보내기·덧붙이기·사진·지우기 403 `suspended`
  - `앱에는 이용권·입금이 없음`: 앱의 목록·hello·소식에 없고 `unread` 에서도 빠짐, 그 번호로 부르면 404, 앱이 `pay` 로 보내면 400; 웹에는 있음
  - `앱이 쓸 수 있는 주소`: 목록·보내기·사진 넣기·덧붙이기·봤음·지우기만 (사진 보기·`admin/feedback` 은 403), 게임은 모두 403
  - `봤음은 다른 화면의 점도 지움`: 두 화면이 `feedback {unread: 0}` 을 받음
  - `사진은 한 번에 하나`: 몸통을 반만 보낸 채 둔 요청이 있는 동안 둘째는 429 `busy`, 첫 요청을 끊으면 다시 됨
  - `탈퇴하면 글과 사진이 사라짐`, `탈퇴와 겹친 보내기`: 20번 되풀이해 보내기·사진과 탈퇴를 함께 → 그 회원의 건 0, 사진 폴더 0
  - `기록에 글이 없음`: 시험 동안의 표준 출력에 보낸 글이 없고 `[문의] F1 접수 — Ann (버그)` 가 있음, `routeForLog("/api/feedback/F1/pics/2") == "/api/feedback/{…}/pics/{…}"`
- [ ] **Step 2: 실패 확인** — `h feedback` 에서 새 항목만 404 로 실패
- [ ] **Step 3: 구현** — 찾는 도우미 하나(`mine`)가 주인·앱의 `pay` 를 모두 404 로. 만든 뒤·사진을 적은 뒤 회원이 아직 있는지 보고 없으면 `dropMember` (탈퇴는 회원을 지운 뒤 `dropMember` 를 부르므로 어느 차례든 남지 않는다). 사진 응답은 `Cache-Control: private, no-cache` + `ETag`. `SessionManager` 에는 `packs` 처럼 마지막 매개변수 `feedback: Feedback? = null`.
- [ ] **Step 4: 통과 확인** — `h feedback`·`h applink`·`h gamelink`·`h webapi`·`h nodeunit`·`h members`
- [ ] **Step 5: 커밋** — `서버: 회원이 건의·문의를 보내고 보는 주소와 소식`

---

### Task 3: 운영 쪽 주소와 기각하면서 막기

**Files:**
- Modify: `HttpFeedback.kt`, `HttpAdmin.kt`(경로 한 줄, `summary` 에 `waitingFeedback`, 회원 줄에 `keeps`, 쓰는 도우미를 `internal` 로)
- Test: `FeedbackTests.kt`

**Interfaces — Produces:** `GET admin/feedback?status=wait|working|closed` → `{items, waiting, working}`(최근 것부터 200개, `item` 에 `waits`·`member`(회원 목록의 줄과 같은 것)·글마다 `byName`) · `POST admin/feedback/{id} {was, status, text, act, ref}` → `{item}` · `DELETE admin/feedback/{id}/pics` → `{item}` · 회원 줄의 `keeps`(이용권을 없애도 계속 쓸 수 있음) · SSE `feedbackNews {waiting, fresh, item: {id, kind, status, name}}`(`fresh` = 보낸 사람이 새로 보냈거나 덧붙임).

- [ ] **Step 1: 실패하는 시험** — 주인·관리자·회원(이용권 30일):
  - `목록 셋과 수`: 새로 보낸 것은 볼 것, 처리중에 덧붙인 것은 볼 것이면서 처리중; `summary.waitingFeedback` 과 같음; 회원은 403
  - `답하면 보낸 사람에게 보이고 이름은 운영 화면에만`: 회원의 `messages` 에 `byName` 없음
  - `기각 + 정지`: 잠수가 멈추고 회원이 `suspended`, 까닭은 `문의 F3 기각: 광고`, 기간 기록의 메모도 같음, 남은 기간 그대로; `기각만` 은 이용권 그대로
  - `기각 + 기간 없애기`: `license`·`role` 소식, 잠수가 바로 멈춤, 동시 수는 그대로; 무료 명단이면 409 `keeps`
  - `같은 ref 는 한 번만`, `되돌렸다가 다시 기각하면 다시 막힘`
  - `늦은 처리는 거절`: 둘이 함께 기각 + 정지 → 하나 200·하나 409 `changed`, 기간 기록은 하나; 그 사이 지운 건은 404 이고 이용권 그대로
  - `기간을 바꾼 직후 꺼졌다가 다시 누름`: `license.crashAfterLedgerForTest` → 500, 상태 그대로; 같은 `ref` 로 다시 → 기각, 기간 기록 하나
  - `주인·관리자가 보낸 것은 기각만`: 주인이 눌러도 403 `staff_target`
  - `act 는 기각일 때만, 까닭 없는 기각은 400`
  - `사진만 지우기: 주인·관리자는 남의 사진을 보고 지울 수 있음`
  - `운영자 소식`: 새로 보내면 `fresh`, 처리하면 아님, 회원 화면에는 `feedbackNews` 가 안 감
- [ ] **Step 2: 실패 확인** → **Step 3: 구현** — `feedback.decide(…) { 이용권 바꾸기 }`(잠금 순서 Feedback → License). `Duplicate` 도 이어서 상태를 적는다. 멈추기·소식은 잠금 밖에서.
- [ ] **Step 4: 통과 확인** — `h feedback`·`h webapi`·`h license`
- [ ] **Step 5: 커밋** — `서버: 운영 화면의 건의·문의 처리, 기각하면서 이용 막기`

---

### Task 4: 웹 — 보내는 화면

**Files:**
- Create: `cloud/src/main/resources/web/feedback.js`, `tools/test-server/cloud/web-feedback-test.js`
- Modify: `index.html`(`#feedback`, 바닥글), `style.css`, `state.js`(`needsLicense`·`feedbackOpen`·`feedbackUnread`), `api.js`(`apiBytes`), `nav.js`, `license.js`(`showPanes`, 이용권 화면 끝의 단추), `account.js`(맨 위 한 줄), `session.js`(소식·hello), `main.js`, `report.js`(`address` 내보내기), `login.js`(로그아웃하면 닫기)

**Interfaces — Produces:** `feedback.js` 의 `openFeedback()`·`closeFeedback()`·`wireFeedback()`·`renderFeedback()`(언어·이용권이 바뀌었을 때)·`onFeedback(d)`·`setUnread(n)`, 그리고 `inbox.js` 가 같이 쓸 `KIND`·`STATUS`·`cards(list, make)`·`talk(item)`(주고받은 글과 사진).

- [ ] **Step 1: 실패하는 시험** — `web-feedback-test.js <스크린샷 폴더>` (클라우드 18787, `premiumMode=allowlist`, WebAdmin = 주인. `ENGINE=webkit` 도):
  - `들어가는 곳 셋`: 이용권 화면·계정 창·바닥글에서 열리고, 뒤로 가기 한 번에 닫혀 보던 화면으로
  - `글과 사진 두 장 보내기`: [보내기] 뒤 목록 맨 위에 접수됨, 펼치면 사진 둘이 실제로 그려짐(`naturalWidth > 0`)
  - `쓰던 글이 남음`: 쓰다가 닫았다 열기·새로고침 → 글과 종류 그대로, 보내면 비고 새로고침해도 빔, 다른 회원으로 로그인하면 안 보임
  - `소식이 와도 쓰던 칸 그대로`: 덧붙일 글을 치는 중에 답이 옴 → 같은 `textarea` 요소이고 포커스·커서·글 그대로, 답은 보임
  - `사진 줄이기`: 1080×8000 → 높이 4096·폭 553, 4000×3000 → 1600×1200, EXIF 방향 6 인 400×200 → 200×400, 투명 PNG 의 빈 곳은 흰색, 글자 파일을 `.heic` 로 이름 바꾼 것 → 까닭이 나오고 붙지 않음
  - `Ctrl+V 로 붙이기`(크롬), `넷째는 안 붙음`
  - `안 올라간 사진만 다시`: 둘째 사진의 요청을 한 번 끊음 → 글과 첫 사진은 감, [다시 보내기] 를 누르면 둘
  - `답이 오면 점`: 다른 화면의 [계정] 에 점·계정 창에 "새 답 1", 펼치면 두 화면 모두 사라짐
  - `정지되면`: 화면이 열린 채 정지 → 쓰는 칸 대신 메일 주소, 보낸 것은 보임
  - `360px 폰·아주 크게·영어`: 가로로 넘치는 것 없음, [보내기] 가 화면 안
- [ ] **Step 2: 실패 확인** → **Step 3: 구현**
  - 목록(`cards`)은 건마다 DOM 을 하나 두고 바뀐 곳만 고친다. 차례가 그대로인 줄은 떼었다 붙이지 않는다.
  - 줄이기: 긴 변 1,600. 그러면 짧은 변이 720 보다 작아지는 긴 캡처는 짧은 변 720 까지, 대신 긴 변은 4,096 까지. 파일은 `data:` 주소로 읽어 `<img>` 로 풀고(방향 정보가 그때 반영된다) 흰 바탕 캔버스에 그려 JPEG 0.85 → 2MB 를 넘으면 0.6·0.4.
  - 쓰던 글은 `localStorage['jamsu_feedback']` = `{member, kind, text}`.
- [ ] **Step 4: 통과 확인** — 두 엔진 모두. 그대로인지: `web-test.js`·`web-ui-test.js`·`web-touch-test.js`
- [ ] **Step 5: 커밋** — `웹: 건의·문의를 보내는 화면`

---

### Task 5: 웹 — 운영 탭

**Files:**
- Create: `cloud/src/main/resources/web/inbox.js`
- Modify: `admin.js`(탭·숫자·`운영 (n)`·소식), `members.js`(`openMember`·`leftOf` 내보내기), `index.html`, `style.css`
- Test: `web-feedback-test.js`, `web-admin-test.js`(숫자 여섯·탭 여섯)

**Interfaces — Consumes:** Task 3 의 주소, Task 4 의 `cards`·`talk`. **Produces:** `tabFeedback(body)` → 새로 받는 함수를 돌려준다.

- [ ] **Step 1: 실패하는 시험**:
  - `새 문의가 바로 뜸`: 회원이 보내면 운영 화면이 닫혀 있어도 알림 줄과 `운영 (1)`, 열어 둔 탭에는 새로고침 없이 맨 위에; `(n)` = 대기 입금 + 볼 것
  - `답 → 처리중 → 처리완료 → 되돌리기`: 그때마다 목록과 수가 맞고 회원 화면에도
  - `답을 쓰는 중에 새 문의가 와도`: 같은 `textarea`·포커스·글 그대로, 새 건은 위에
  - `기각하는 창`: 남은 이용권을 새로 받아 보임, 고른 것에 따라 단추 글 셋, 까닭이 비면 안 나감, 쓰던 답이 까닭에 들어가 있음; `기각 + 정지` 뒤 회원 화면이 정지로
  - `못 고르는 것`: 무료 이용 회원은 셋째가 흐리고 까닭이 보임, 관리자가 보낸 것은 '기각만'
  - `다른 사람이 먼저 처리함`: 까닭이 알림으로 나오고 목록이 새로워짐
  - `이용권·입금이 아닌 것에만 "앱에서도 보입니다"`, `닉네임을 누르면 회원 창`, `사진을 누르면 크게·사진 지우기`
  - `360px 폰·아주 크게·영어`: 숫자 여섯과 탭 여섯이 넘치지 않음
- [ ] **Step 2: 실패 확인** → **Step 3: 구현** → **Step 4: 통과 확인** — `web-feedback-test.js`(두 엔진)·`web-admin-test.js`
- [ ] **Step 5: 커밋** — `웹: 운영 화면의 건의·문의`

---

### Task 6: 아이폰에서 내려간 채 열리는 연결 코드 창

**Files:** Modify: `cloud/src/main/resources/web/link.js` 또는 `ui.js`(원인을 본 뒤). Test: `web-link-test.js`(이미 있는 항목 "내려 둔 계정 창에서 열어도 … 맨 위부터", webkit)

- [ ] **Step 1: 재현** — `ENGINE=webkit web web-link-test.js` 가 실패하는 것과, 창이 바뀌는 동안의 `scrollTop` 을 적는다
- [ ] **Step 2: 원인에 맞는 한 곳만 고친다** → 두 엔진 모두 통과, 저절로 바뀌는 서버 메뉴 창은 보던 자리 그대로(`web-ui-test.js`)
- [ ] **Step 3: 커밋** — `웹: 아이폰에서 이어 연 창이 내려간 채 열리던 것`

---

### Task 7: 글·버전·문서

**Files:** `privacy-ko.html`·`privacy-en.html`, `terms-ko.html`·`terms-en.html`(6번의 보기), `delete-account.html`, `patchnotes.js`, `cloud/version.properties`(3.13.0), `.github/workflows/cloud.yml`(`feedback`), `docs/CLOUD.md`·`cloud/guide/README.txt`, 두 설계 문서의 Unresolved, `CLAUDE.md`·`docs/HANDOFF.md`(릴리스할 때)

- [ ] **Step 1: 실패하는 시험** — `webapi` 의 `leavePage` 문구에 `건의·문의`/`Feedback`, `notes-test.mjs`
- [ ] **Step 2: 글** — 방침: 모으는 것(글·사진·함께 보낸 버전과 브라우저 이름), 보는 사람(주인·관리자), 보관(사진 30일·글 1년·탈퇴하면 바로), 신고는 메일이라는 말 옆에 건의·문의와 다르다는 것, 바뀐 점에 날짜. `TERMS_VERSION` 은 그대로. 패치노트는 이용자 글로, `how` 를 3.13.0 으로 옮긴다.
- [ ] **Step 3: 전체 확인** — `all.sh`, `everything`, `web-feedback-test.js`·`web-link-test.js`·`web-dialog-test.js`
- [ ] **Step 4: 새 검토자에게 브랜치 전체를 보이고 고친 뒤 커밋**
