# 앱의 건의·문의 (앱 2.12.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹과 연결한 폰의 앱 안에서 건의·버그·문의를 사진과 함께 보내고, 상태와 답을 본다. 연결하지 않은 폰은 메일로.

**Architecture:** 서버(클라우드 3.13.0)는 이미 앱 토큰에 회원 쪽 주소를 열어 두었다 → 앱 쪽만 만든다. 판단(무엇을 보내는 중인지, 남은 사진, 받은 목록)은 core 의 `FeedbackDesk` 에 두어 PC 에서 진짜 서버로 시험하고,
안드로이드는 그리기(`FeedbackActivity`)와 사진 줄이기(`Photos`)만 한다. 규칙은 웹 `feedback.js` 와 같게.

**Tech Stack:** Kotlin, 안드로이드(코드로 만든 화면, 새 라이브러리 없음), `CloudClient`(HttpURLConnection).

**Spec:** `docs/superpowers/specs/2026-12-29-feedback-panel-design.md` 의 "앱"·"주소"·"약관·방침·Play" 절. 서버와 웹에서 이미 정한 것은 `docs/superpowers/plans/2027-01-01-feedback-panel-decisions.md`.

## Global Constraints

- 앱에는 결제·가격·구매 안내를 넣지 않는다. 종류는 **건의(idea)·버그(bug)·문의(ask)** 셋뿐 — `pay` 는 어디에도 나오지 않는다.
- **연결하지 않은 폰은 우리 서버와 아무것도 주고받지 않는다** → 메일 작성 화면(`Reports.send`)만.
- 예전 서버(3.12.1 까지: `not_allowed`·`not_found`)도 메일로.
- jamsucraft.com 은 글자로만. 새로 여는 단추를 만들지 않는다.
- 새 권한 없음(사진 전체를 보는 권한을 달라고 하지 않는다), 새 라이브러리 없음, Gson 으로 저장하는 클래스 없음(R8 규칙 그대로).
- 사진: 3장, 긴 변 1,600화소(긴 캡처는 짧은 변 720화소까지 남김, 한 변 4,096 이하), JPEG 2MB 이하. 글 2,000자.
- 보낸 사진은 다시 받아 보여 주지 않고 "사진 2장" 으로만 적는다.
- 글은 한국어·영어 함께(`tr`). 기호는 단색 BMP 만. 기록(로그)에는 글을 찍지 않는다.
- 안드로이드 8(API 26) 부터. 글 칸이 있는 화면은 `ScrollView` 가 먼저 초점을 받게(키보드가 저절로 뜨지 않게).

## Review Focus

1. 사진을 고르는 동안 앱이 뒤에서 꺼졌다 돌아온다 → 쓰던 글과 종류가 그대로다 (사진은 다시 고른다).
2. 글은 갔는데 사진을 올리다 인터넷이 끊긴다 → 글이 두 번 가지 않고, 남은 사진만 다시 보낼 수 있다.
3. 아주 큰 사진(1억 화소)·아주 긴 캡처·HEIC·깨진 파일·사진이 아닌 파일 → 앱이 꺼지지 않고, 어느 것을 못 읽었는지 말한다.
4. 글을 덧붙이는 도중에 답이 온다 → 쓰던 글·커서·펼친 것이 그대로다.
5. 보는 도중에 웹에서 이 폰을 로그아웃시키거나, 정지되거나, 다른 회원으로 다시 연결한다 → 앞사람의 글이 남지 않고 메일 안내로 바뀐다.

---

### Task 1: core — 주고받기와 판단

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/cloud/FeedbackItem.kt`, `core/src/main/kotlin/kr/jamsuham/core/cloud/FeedbackDesk.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/cloud/CloudClient.kt`
- Test: `tools/corebuild/harness/src/main/kotlin/FeedbackAppTests.kt` (새 모드 `feedbackapp`, `Harness.kt` 에 등록, `.github/workflows/cloud.yml` 의 목록에 더함)

**Interfaces — Produces:**

```kotlin
class FeedbackItem(val id: String, val kind: String, val status: String, val createdAt: Long, val unread: Boolean, val pics: Int, val messages: List<Message>) {
    class Message(val staff: Boolean, val at: Long, val text: String)
    val open: Boolean        // new·working = 덧붙일 수 있다
    val canDelete: Boolean   // 기각된 것만 못 지운다
    companion object {
        const val TEXT_MAX = 2000; const val PICS_MAX = 3; const val PIC_BYTES = 2 * 1024 * 1024
        val KINDS = listOf("idea", "bug", "ask")
        fun kindName(kind: String): String      // 건의·버그·문의 / Suggestion·Bug·Question, 모르는 것은 그대로
        fun statusName(status: String): String  // 접수됨·처리중·처리완료·기각 / Received·In progress·Done·Declined
        fun parse(o: JsonObject?): FeedbackItem?   // id·kind·status·글이 하나라도 없으면 null
        fun scale(w: Int, h: Int): Double       // 웹 scaleOf 와 같은 값
    }
}

// CloudClient — 모두 FeedbackDesk.Api 를 구현한다
fun feedback(): List<FeedbackItem>
fun sendFeedback(kind: String, text: String, about: String): FeedbackItem
fun sendFeedbackPic(id: String, n: Int, jpeg: ByteArray): FeedbackItem      // POST feedback/{id}/pics?n=, 몸통 = JPEG 그대로, 40초
fun addFeedback(id: String, text: String): FeedbackItem
fun seenFeedback(id: String)
fun deleteFeedback(id: String)

/** 건의·문의 화면의 판단 (연결 하나에 하나 — 화면을 닫았다 열어도 그대로). 모두 메인 스레드에서 부른다 */
class FeedbackDesk(api: Api, back: (() -> Unit) -> Unit, main: (() -> Unit) -> Unit, changed: () -> Unit) {
    interface Api { … 위 여섯 함수 … }
    class Upload { val left: Int; val busy: Boolean; val why: String?; val over: Boolean }   // over = 다시 보내도 안 된다
    val items: List<FeedbackItem>?      // null = 아직 못 받음
    val problem: String?                // 목록을 못 받은 까닭
    val unsupported: Boolean            // 예전 서버 → 메일로
    val sending: Boolean
    fun uploadOf(id: String): Upload?
    fun adding(id: String): Boolean
    fun load()
    fun send(kind: String, text: String, about: String, pics: List<ByteArray>, done: (problem: String?) -> Unit)
    fun sendPicsAgain(id: String); fun forgetPics(id: String)
    fun add(id: String, text: String, done: (problem: String?) -> Unit)
    fun seen(id: String)
    fun delete(id: String, done: (problem: String?) -> Unit)
}
```

- [ ] **Step 1: 시험을 먼저** — `feedbackapp` (서버는 `LinkRig.launch` 처럼 한 프로그램 안에서, 앱 쪽은 `CloudClient` 그대로. 끊김은 `Api` 를 감싼 것이 정한 번째 요청에서 `IOException` 을 던지게)
  - `보내기 → 접수됨, 내 글, 함께 보낸 것`: 보낸 뒤 `items.single()` 이 `bug`·`new`·글 그대로, 서버의 `about` 이 보낸 그대로
  - `사진 두 장 → pics == 2, 서버의 파일 둘`
  - `글은 갔는데 둘째 사진에서 끊김 → 건은 하나, uploadOf.left == 1, 다시 보내면 pics == 2` / `들어갔는데 답만 끊긴 사진을 다시 보내도 2장`
  - `서버가 거절한 사진(JPEG 아님) → over, 다시 보내기 없음, 글은 남음`
  - `보내는 중에 다시 보내도 한 건` / `한도(하루 5개) → 서버의 글이 그대로 problem`
  - `덧붙이기 → 글 둘` / `끝난 것에 덧붙이면 까닭` / `지우기 → 목록에서 사라짐` / `기각된 것은 canDelete == false`
  - `운영자의 답 → load 뒤 unread, seen 뒤 서버에서도 unread == false`
  - `이용권·입금은 목록에 없음` (웹에서 `pay` 로 보낸 뒤 앱의 목록)
  - `예전 서버(403 not_allowed · 404 not_found) → unsupported` / `인터넷 끊김 → problem, 다시 받으면 지워짐` / `받는 중 로그아웃(401) → 오류 없이 그대로`
  - `scale`: (4000,3000)→0.4 · (800,600)→1 · (1080,20000)→0.2048 · (1080,2400)→0.6667 · (12000,9000)→0.1333
  - `parse`: 모자란 것·이상한 것 → null (글자가 숫자, 글 없음, 모르는 상태는 `statusName` 이 그대로)
- [ ] **Step 2: 실패를 본다** — `harness feedbackapp` → 컴파일이 안 됨(함수 없음)을 확인한 뒤, 빈 껍데기로 항목들이 실패하는 것을 본다
- [ ] **Step 3: 구현** — `CloudClient.request` 의 몸통 보내기를 `ByteArray + Content-Type` 을 받는 안쪽 함수로 나누고 둘이 같이 쓴다. `FeedbackDesk` 는 웹 `send`·`upload`·`take` 의 차례 그대로
- [ ] **Step 4: 통과** — `harness feedbackapp`, 그리고 `phonelink`·`applink`·`feedback`·`webapi` 가 그대로
- [ ] **Step 5: 커밋**

### Task 2: 앱 — 화면

**Files:**
- Create: `app/src/main/kotlin/kr/jamsuham/app/FeedbackActivity.kt`, `app/src/main/kotlin/kr/jamsuham/app/Photos.kt`
- Modify: `CloudHub.kt`(책상·새 답의 수), `SettingsActivity.kt`(카드), `AppInfo.kt`(정보 창의 단추), `MainActivity.kt`(한 줄), `app/src/main/AndroidManifest.xml`(화면 등록)

**Interfaces — Consumes:** Task 1 의 `FeedbackDesk`·`FeedbackItem`.
**Produces:** `CloudHub.feedback: FeedbackDesk?`(연결돼 있지 않으면 null), `CloudHub.feedbackUnread: Int`, `CloudHub.suspended: Boolean`, `CloudHub.onFeedback: (() -> Unit)?`(화면이 떠 있는 동안), `Photos.shrink(context, uri): Photos.Shot?`(`jpeg: ByteArray`, `small: Bitmap`), `FeedbackActivity.about(context): String`.

화면 (`FeedbackActivity`, 위에서 아래로):
- 머리 줄 [←] 건의·문의
- 쓰는 카드: [건의][버그][문의](처음에는 아무것도 안 골라져 있음) · 글 칸(안내 "있으면 좋겠는 것, 잘 안 되는 것, 궁금한 것을 적어 주세요") · [사진 붙이기] "3장까지" · 작은 사진들(누르면 [빼기] 를 물음) · 안 된 까닭 한 줄 ·
  "함께 보냄: 앱 2.12.0 (빌드 #102, Play) · SM-S921N · Android 16" · "욕설·광고·장난은 기각하고 이용을 막을 수 있습니다." · [보내기](보내는 중에는 "보내는 중…")
- "보낸 것": 건마다 카드 하나 — 접으면 `버그 · 접수됨 · 1월 1일 21:50` + 첫 글 한 줄 + "새 답"(강조색), 펼치면 주고받은 글(나 / 운영자, 시각) · "사진 2장" · 덧붙이는 칸과 [덧붙이기](끝나지 않은 것만) · [지우기](기각된 것만 없음, 한 번 물음).
  펼치면 본 것으로. 소식이 오면 **있던 카드를 그대로 두고 바뀐 곳만** 고친다
- 연결하지 않았거나 예전 서버: 쓰는 카드 대신 "웹과 연결하면 여기서 사진과 함께 보내고 답을 볼 수 있습니다. 지금은 메일로 보낼 수 있습니다." + [메일로 보내기]
- 정지된 동안: "이용이 정지된 동안에는 여기서 보낼 수 없습니다. 하실 말씀은 메일로 보내 주세요." + [메일로 보내기], 보낸 것은 그대로 보임

들어가는 곳: ⚙ 설정의 카드 "건의·문의"(웹·게임 연결 카드 바로 아래, 새 답이 있으면 단추에 "새 답 n"), 정보 창 "문제 알리기" 의 첫 단추. 답이 오면 서버 목록 위에 한 줄 "건의·문의에 답이 왔습니다" [보기], 앱을 보는 중이면 짧은 알림도.

- [ ] **Step 1: `CloudHub`** — `Conn` 에 책상 하나, `hello` 의 `feedbackUnread`, SSE `feedback {unread, item?}`(`item` 이 있을 때만 짧은 알림, 화면이 떠 있으면 `load()`), 다시 붙으면(`hello`) 화면이 떠 있을 때 `load()`, `drop()` 이면 쓰던 글까지 비움
- [ ] **Step 2: `Photos.shrink`** — 뒤에서 하나씩. 가로세로를 먼저 보고(넘치면 `inSampleSize`), API 28+ 는 `ImageDecoder`(돌려 찍은 방향을 알아서), 26·27 은 `BitmapFactory` + `ExifInterface`. 흰 바탕에 그려 JPEG 85 → 60 → 40 가운데 2MB 안에 드는 첫 것. `OutOfMemoryError` 까지 잡아 null
- [ ] **Step 3: `FeedbackActivity`** — 사진은 `ACTION_GET_CONTENT`(`image/*`, 여러 장). 쓰던 글·종류는 `onPause` 마다 `jamsuham_cloud` 의 `fbDraft` 에(보내면·연결이 풀리면 지움)
- [ ] **Step 4: 들어가는 곳 셋**
- [ ] **Step 5: 두 판 컴파일** — `:appcheck:compileKotlin -Pflavor=github` · `-Pflavor=play` 출력 없음
- [ ] **Step 6: 커밋**

### Task 3: 에뮬레이터에서 눌러 보기

**Files:** Modify `tools/screenshots/link-host.sh`(클라우드 설정에 `admins=` — 답하는 운영자), `tools/screenshots/link-web.js`(명령 `feedback`·`reply <번호> <상태> <글>`), `tools/screenshots/link.sh`("2-3. 건의·문의"), `tools/screenshots/smoke.sh`(연결 안 한 폰 → 메일)

- [ ] `link.sh`: 사진 하나를 기기에 넣음 → 설정 → 건의·문의 → 버그 → 글 → 사진 붙이기 → 보내기 → 웹 쪽에서 `사진 1장`·글이 그대로 → `reply` 로 처리완료와 답 → 서버 목록의 한 줄 [보기] → 펼쳐 답을 봄 → 웹 쪽의 `unread` 가 꺼짐 → 지우기
- [ ] `smoke.sh`: 정보 → 건의·문의 → [메일로 보내기] → 메일 작성 화면
- [ ] 브랜치를 푸시하고 `smoke.yml` 의 `link`·`smoke` 통과, 그림을 눈으로 봄(폰 360dp 에서 글이 안 잘리는지, 어둡게)

### Task 4: 문서

- [ ] `app/src/main/assets/legal/privacy-policy.md`: 2-1 표에 "건의·문의의 글과 사진, 앱 버전·기기 모델·안드로이드 버전 / 답하고 고치기 / 사진은 끝난 지 30일, 글은 끝난 지 1년, 탈퇴하면 바로", 연결하지 않은 폰은 메일(2-2 와 같음), 바뀐 점 한 줄(날짜는 앱을 내는 날)
- [ ] `docs/store-listing.md`: 데이터 보안에 **사진**(수집함·공유 안 함·선택·앱 기능), 건의·문의 글은 "기타 사용자 제작 콘텐츠" 에. 사용자용 `Downloads\플레이콘솔_2.12.0_바꿀것.txt` 는 낼 때
- [ ] `app/src/main/assets/patchnotes.json` 2.12.0 에 한 줄 (날짜는 비워 둠 = 아직 안 나감)
- [ ] `CLAUDE.md`·`docs/HANDOFF.md`·설계 문서의 상태 줄, 대신 정한 것은 `…/plans/2027-01-01-feedback-app-decisions.md`
