# 채팅 검색 · 화면 채팅 1만 줄 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 화면에 남기는 채팅을 서버마다 1만 줄로 늘리고(스크롤 막대·읽던 자리 고정 포함), 그 안에서 글자로 찾아 그 줄로 이동하는 검색을 넣는다.

**Architecture:** 판단(찾기 규칙·찾은 줄과 고른 줄·개수 글자·읽던 자리 계산)은 core 의 순수 Kotlin(`kr.jamsuham.core.text`)으로 두고 PC 하네스로 시험한다. 앱 `ChatPanel` 은 그 결과를 `ListView` 에 적용하는 얇은 층(`setSelectionFromTop`·하이라이트 span)만 맡는다.

**Tech Stack:** Kotlin, Android View(XML 없음, `Ui.kt` 도우미), `ListView`/`BaseAdapter`, PC 하네스(`tools/corebuild`), smoke.yml(에뮬레이터).

**Spec:** `docs/superpowers/specs/2026-12-04-chat-search-design.md`

## Global Constraints
- 화면 채팅 한도: `SessionHub.MAX_LINES = 10_000` (서버마다), `LineAdapter` 도 같은 상수.
- 줄 비교는 늘 같은 객체(`===`) — `LogLine` 은 data class.
- 찾기: `LogLine.text.plain` 에서 대소문자 무시 부분 문자열, 검색어 앞뒤 빈칸 제거·가운데 빈칸 그대로·빈칸뿐이면 검색 안 함. 개수는 찾은 **줄** 수.
- 개수 글자: 검색어 없음 `""`, 0줄 `tr("없음", "No results")`, 고른 줄 없음 `"–/n"`(U+2013), 그 밖 `"k/n"`(k = 오래된 것부터 1부터).
- ▲ = 더 예전, ▼ = 더 최근, 끝에서는 흐리게·안 눌림. 새 검색은 가장 최근 줄로. 이동한 줄은 목록 위에서 1/3쯤.
- 검색 줄이 열려 있는 동안 목록은 새 줄을 따라 내려가지 않는다. 닫으면(✕·뒤로 가기) 검색어·색을 지우고 맨 아래로.
- 사용자 문구는 한국어 존댓말 + `tr(...)` 영어. 앱 UI 기호는 기존처럼(🔍 는 💾 와 같은 단색 아닌 이모지 버튼 — 앱 화면 전용, 마인크래프트 문자열 아님).
- 커밋 끝줄 `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`. 버전 2.7.0.

## Review Focus
1. **1만 줄이 찬 바쁜 서버에서 한 프레임에 여러 줄이 올 때** 위로 올려 읽던 줄이 밀리지 않아야 한다 (`pendingSpot` 이 다음 그리기 전까지 요청한 자리를 기억) — 에뮬레이터에서 1만 줄을 못 만들어 자동 시험 없음, Task 2 의 규칙대로 리뷰.
2. **검색으로 이동한 바로 그 프레임에 새 줄이 올 때** 이동한 자리가 사라지지 않아야 한다 (`notifyDataSetChanged` 가 `ListView` 의 동기화 위치를 덮어쓰므로 다시 적용) — 리뷰.
3. **칭호 그림 글자(리소스팩)가 섞인 줄**에서 하이라이트가 엉뚱한 글자에 칠해지거나 죽지 않아야 한다 → 조각 단위 계산 `ChatSearch.within` 을 Task 1 에서 시험, 그림으로 바뀐 조각은 칠하지 않음.
4. **아주 흔한 글자(예: "a")로 1만 줄을 찾을 때** 화면이 멈추지 않아야 한다 → Task 1 에 1만 줄 검색 시간 시험.
5. **다른 탭에서 🔍, 뒤로 가기, 화면 다시 만들기(테마 변경)** 에서 죽지 않고 뒤로 가기는 검색만 닫아야 한다 → Task 3 의 smoke 단계 + 리뷰.

---

### Task 1: core 판단 — 찾기·찾은 줄·읽던 자리 (+ `harness chatsearch`)

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/text/ChatSearch.kt`
- Create: `core/src/main/kotlin/kr/jamsuham/core/text/ReadingAnchor.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/ChatSearchTests.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (모드 표에 `"chatsearch" -> ok = chatSearchTest()`)

**Interfaces:**
- Produces:
  - `object ChatSearch { fun normalize(input: String): String?; fun find(text: String, query: String): List<IntRange>; fun within(occurrences: List<IntRange>, pieceStart: Int, pieceLength: Int): List<IntRange>; fun label(query: String?, position: Int, count: Int): String }`
    - `find`: 겹치지 않게 앞에서부터, `IntRange(시작, 시작 + query.length - 1)`. `query` 는 정리된 것.
    - `within`: 줄 글자 좌표의 자리들 가운데 `[pieceStart, pieceStart + pieceLength)` 와 겹치는 부분을 **그 조각 안의 좌표**(0부터)로 잘라 돌려준다.
  - `class SearchHits<T : Any>(textOf: (T) -> String)` — `val query: String?`, `val count: Int`, `val position: Int`(-1 = 고른 줄 없음), `val current: T?`, `val canOlder: Boolean`, `val canNewer: Boolean`, `fun search(input: String, items: List<T>)`, `fun clear()`, `fun appended(item: T)`, `fun dropped(items: List<T>)`, `fun refill(items: List<T>)`, `fun older(): T?`, `fun newer(): T?`
  - `object ReadingAnchor { fun afterDrop(first: Int, dropped: Int): Int; fun <T : Any> afterRefill(old: List<T>, new: List<T>, first: Int): Int }`

동작 (설계 "세부 동작"):
- `search`: `normalize` 한 검색어로 `items` 전체를 찾고 고른 줄 = 가장 최근(마지막) 찾은 줄, 없으면 -1. 검색어가 null 이면 `clear()` 와 같음.
- `appended`: 검색어가 있고 맞으면 찾은 줄 끝에 붙임. 고른 줄은 그대로(-1 이면 -1 그대로).
- `dropped`(목록 앞에서 빠진 줄들, 오래된 것부터): 찾은 줄의 맨 앞이 빠진 줄과 `===` 면 뺀다. 고른 줄 순번은 하나씩 당기고, 고른 줄이 빠졌으면 남은 것 중 가장 오래된 것(0), 남은 것이 없으면 -1.
- `refill`: 같은 검색어로 다시 찾는다. 고른 줄이 남아 있으면 그 줄(`===`), 없어졌으면 `min(예전 순번, count - 1)`(0줄이면 -1), 원래 고른 줄이 없었으면 -1.
- `older`/`newer`: 찾은 줄이 없으면 null. 고른 줄이 없으면(-1) 가장 최근 줄을 골라 돌려준다. 끝이면 null(그대로). `canOlder = count > 0 && (position == -1 || position > 0)`, `canNewer = count > 0 && (position == -1 || position < count - 1)`.
- `afterDrop = max(0, first - dropped)`.
- `afterRefill`: `new` 는 `old` 에서 몇 줄이 빠지고 끝에 새 줄이 붙은 것(순서 그대로)이라고 보고, `old[first]` 또는 그 뒤에서 처음 살아남은 줄의 `new` 번호. 없으면 `new.size - 1`(비었으면 -1). 알고리즘:
  ```kotlin
  var j = 0
  for (i in old.indices) {
      if (j < new.size && old[i] === new[j]) {
          if (i >= first) return j
          j++
      }
  }
  return new.size - 1
  ```

- [ ] **Step 1: 실패하는 시험 쓰기** — `ChatSearchTests.kt` 에 `fun chatSearchTest(): Boolean` (`Checks("chatsearch")`, 끝에 `c.done()`), `Harness.kt` 에 모드 등록. 시험용 줄: `fun line(s: String) = LogLine(0L, LogLine.Kind.CHAT, ChatText.of(s))`(같은 내용이면 `equals` 가 같은 줄), `SearchHits<LogLine> { it.text.plain }`. 항목(이름: 확인할 것):
  - `normalize("  광산 ") == "광산"`, `normalize("   ") == null`, `normalize("") == null`, `normalize("광산 입구") == "광산 입구"`
  - `find("AFK mode, afk", "afk") == listOf(0..2, 10..12)`, `find("오늘 광산 가실 분? 광산!", "광산") == listOf(3..4, 12..13)`, `find("ㅋㅋㅋㅋ", "ㅋㅋ") == listOf(0..1, 2..3)`, `find("Diamond x1", "DIAMOND") == listOf(0..6)`, `find("hello", "bye").isEmpty()`
  - `within(listOf(2..5), 0, 10) == listOf(2..5)`, `within(listOf(2..5), 4, 10) == listOf(0..1)`(앞 조각에서 넘어온 끝), `within(listOf(2..5), 0, 4) == listOf(2..3)`(뒤 조각으로 넘어감), `within(listOf(2..5), 6, 3).isEmpty()`, `within(listOf(0..1, 4..5), 0, 6) == listOf(0..1, 4..5)`
  - `label(null, -1, 0) == ""`, `label("x", -1, 0) == "없음"`, `Lang.english = true` 일 때 `"No results"`(끝나면 false 로 되돌림), `label("x", -1, 3) == "–/3"`, `label("x", 2, 12) == "3/12"`
  - 줄 a"광산 가요" b"안녕" c"광산 입구" d"ㅎㅎ": `search("광산", [a,b,c,d])` → `count == 2 && position == 1 && current === c && canOlder && !canNewer`; `older() === a && position == 0 && !canOlder`; 또 `older() == null && current === a`; `newer() === c`; 또 `newer() == null`
  - `search("   ", …)` → `query == null && count == 0 && position == -1 && current == null`; `search("zzz", …)` → `count == 0 && older() == null && newer() == null`
  - 새 줄: 위 검색(고른 줄 c)에서 `appended(e"광산 끝")` → `count == 3 && current === c && position == 1`; `appended(line("아무 말"))` → `count == 3`; `clear()` 뒤 `appended(e2)` → `count == 0`
  - 빠진 줄: [a,b,c,d,e] 에서 "광산"(찾은 줄 a,c,e) → `older()` 로 c 를 고른 뒤 `dropped([a])` → `count == 2 && current === c && position == 0`
  - 고른 줄이 빠짐: 찾은 줄 a,c,e 에서 a 를 고른 뒤 `dropped([a, b])` → `current === c && position == 0 && count == 2`
  - 모두 빠짐: [a] 에서 "광산" → `dropped([a])` → `count == 0 && position == -1 && current == null`
  - 없다가 생김: `search("광산", [b])` 뒤 `appended(a)` → `count == 1 && position == -1 && label(query, position, count) == "–/1" && canOlder && canNewer`; `older() === a && position == 0`
  - 다시 채우기: [a,b,c,d] "광산" 에서 a 를 고른 뒤 `refill([a,c,d])` → `current === a && count == 2`; 찾은 줄 a,c,e 에서 c 를 고른 뒤 `refill([a,b,d,e])` → `count == 2 && position == 1 && current === e`; [c] 에서 c 를 고른 뒤 `refill([b])` → `position == -1 && count == 0`; 고른 줄이 없을 때(`search` 후 0줄 → `appended`) `refill` → `position == -1`
  - 같은 내용의 다른 줄: `a1 = line("광산")`, `a2 = line("광산")`(`a1 == a2 && a1 !== a2`), `search("광산", [a1, a2])` → `count == 2`; `dropped([a1])` → `count == 1 && current === a2`
  - `afterDrop(5, 2) == 3`, `afterDrop(1, 3) == 0`, `afterDrop(0, 0) == 0`
  - `afterRefill([a,b,c,d,e], [a,c,d,e], 2) == 1`(숨긴 줄 위), `afterRefill([a,b,c,d,e], [a,c,d,e], 1) == 1`(보던 줄을 숨김 → 다음 줄), `afterRefill([a,b,c,d,e], [c,d,e,f,g], 3) == 1`(앞이 빠지고 끝에 붙음), `afterRefill([a,b,c,d,e], [c,d,e,f,g], 0) == 0`, `afterRefill([a,b], [x,y], 0) == 1`, `afterRefill([a,b], emptyList(), 0) == -1`, `afterRefill([a1, a2, c], [a2, c], 1) == 0`(같은 내용이어도 `===`)
  - 시간: 1만 줄(줄마다 다른 30~60자 글, 10줄에 한 줄꼴로 "광산")을 한 번 데운 뒤 `search("광산", …)` 와 `search("a", …)` 가 각각 PC 에서 100ms 안 (`System.nanoTime`)

- [ ] **Step 2: 빈 껍데기로 실패 확인** — 위 Interfaces 의 서명을 그대로 만들되 몸통은 중립 값(빈 목록·null·-1·false·`""`)을 돌려주게 해서 컴파일만 되게 한다.
  Run: `./gradlew -p tools/corebuild :harness:installDist -q && tools/corebuild/harness/build/install/harness/bin/harness chatsearch`
  Expected: `RESULT chatsearch k/N 실패: [...]` (대부분 실패, 0 으로 끝남 아님)

- [ ] **Step 3: 구현** — 위 "동작" 대로. `find` 는 `text.indexOf(query, from, ignoreCase = true)` 를 되풀이(찾으면 `from = 시작 + query.length`). `SearchHits` 의 찾은 줄은 `ArrayList<T>`(오래된 것 → 새것).

- [ ] **Step 4: 통과 확인**
  Run: 위와 같음
  Expected: `RESULT chatsearch N/N` (종료 코드 0)

- [ ] **Step 5: 커밋**
  ```bash
  git add core/src/main/kotlin/kr/jamsuham/core/text/ChatSearch.kt core/src/main/kotlin/kr/jamsuham/core/text/ReadingAnchor.kt tools/corebuild/harness/src/main/kotlin/ChatSearchTests.kt tools/corebuild/harness/src/main/kotlin/Harness.kt
  git commit -m "채팅 검색의 판단(찾기·찾은 줄·읽던 자리)을 core 로 — harness chatsearch"
  ```

### Task 2: 화면 채팅 1만 줄 · 스크롤 막대 · 읽던 자리 고정

**Files:**
- Modify: `app/src/main/kotlin/kr/jamsuham/app/SessionHub.kt:88` (`MAX_LINES`)
- Modify: `app/src/main/kotlin/kr/jamsuham/app/ChatLog.kt:14` (설명)
- Modify: `app/src/main/kotlin/kr/jamsuham/app/ChatPanel.kt` (목록 만들기 164-176, `LineAdapter` 920-978)

**Interfaces:**
- Consumes: `ReadingAnchor.afterDrop`, `ReadingAnchor.afterRefill` (Task 1)
- Produces (Task 3 이 씀): `SessionHub.MAX_LINES` (public `const val`), `ChatPanel` 안의 `private class Spot(val first: Int, val top: Int)`, `private var pendingSpot: Spot?`, `private fun readingSpot(): Spot?`, `private fun holdAt(spot: Spot)`, `LineAdapter.items: List<LogLine>`(읽기 전용으로 보이게), `LineAdapter.indexOf(line: LogLine): Int`(`===`)

규칙 (`ListView` 는 목록이 바뀌면 맨 위 줄의 **번호**를 지키므로):
- `SessionHub`: `private const val MAX_LINES = 500` → `const val MAX_LINES = 10_000` (설명: 서버마다, 한 줄 약 0.5KB → 약 5MB). `ChatLog` 설명의 "최근 500줄" → "최근 1만 줄(`SessionHub.MAX_LINES`)".
- 목록: `object : ListView(activity) { override fun layoutChildren() { super.layoutChildren(); pendingSpot = null } }` 로 만들고 `isFastScrollEnabled = true` 를 더한다 (그 밖의 설정은 그대로).
- `readingSpot()`: `pendingSpot` 이 있으면 그것. 자식 뷰가 없으면 null. **맨 아래**(`firstVisiblePosition + childCount >= adapter.count` 이고 마지막 자식의 `bottom <= list.height - list.paddingBottom` — `ListView` 의 판단과 같게)이면 null. 그 밖에는 `Spot(firstVisiblePosition, getChildAt(0).top - paddingTop)`.
- `holdAt(spot)`: `list.setSelectionFromTop(spot.first, spot.top)` 하고 `pendingSpot = spot` (다음 그리기 전까지는 `firstVisiblePosition` 이 옛 값이라, 그 사이에 줄이 더 와도 이 자리에서 다시 계산하게).
- `add(line)`: 바꾸기 **전에** `keep = readingSpot()`. 붙이고, `MAX_LINES` 를 넘은 앞의 줄들을 빼고(`dropped` 개수), `notifyDataSetChanged()`. `keep != null && (dropped > 0 || pendingSpot != null)` 이면 `holdAt(Spot(ReadingAnchor.afterDrop(keep.first, dropped), keep.top))` — `pendingSpot` 이 있을 때 빠진 줄이 없어도 다시 적용하는 까닭: `notifyDataSetChanged` 가 `ListView` 의 동기화 위치를 화면의 옛 값으로 덮어쓴다.
- `reload()`: `keep = readingSpot()`, `keep != null` 이면 옛 목록을 복사해 두고, 새로 채우고 `notifyDataSetChanged()`, `ReadingAnchor.afterRefill(옛, 새, keep.first)` 가 0 이상이면 `holdAt(Spot(그 번호, keep.top))`.
- 맨 아래에 있을 때는 아무것도 하지 않는다 (`TRANSCRIPT_MODE_NORMAL` 이 새 줄을 따라감 — 지금과 같음).

- [ ] **Step 1: 규칙을 코드로** — 위 규칙대로 `SessionHub`·`ChatLog`·`ChatPanel` 을 고친다. (화면 코드라 PC 시험이 없다. 계산은 Task 1 이 시험한 `ReadingAnchor` 를 쓴다.)
- [ ] **Step 2: 컴파일 확인**
  Run: `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github -q` 그리고 `-Pflavor=play`
  Expected: 출력 없음(성공)
- [ ] **Step 3: 커밋**
  ```bash
  git add app/src/main/kotlin/kr/jamsuham/app/SessionHub.kt app/src/main/kotlin/kr/jamsuham/app/ChatLog.kt app/src/main/kotlin/kr/jamsuham/app/ChatPanel.kt
  git commit -m "화면 채팅 1만 줄, 스크롤 막대, 위로 올려 읽는 동안 읽던 줄 고정"
  ```

### Task 3: 검색 화면 · smoke 단계 · 버전 2.7.0 · 문서

**Files:**
- Modify: `app/src/main/kotlin/kr/jamsuham/app/ChatPanel.kt` (위 줄 버튼 128 근처, 채팅 페이지 구성 177-190, `requestBack` 586, `pause` 349, `LineAdapter`)
- Modify: `tools/screenshots/smoke.sh` (4번 "채팅·지도·…" 의 `shot "04-chat"` 바로 뒤)
- Modify: `gradle.properties:13` (`jamsuham.version=2.7.0`)
- Modify: `CLAUDE.md` (구조의 `ChatPanel`·`ChatLog` 설명, 테스트(PC)의 하네스 모드 목록에 `chatsearch(N)`, "다음 세션" 머리와 v2.7.0 항목)

**Interfaces:**
- Consumes: `ChatSearch.normalize/find/within/label`, `SearchHits` (Task 1), `Spot`·`pendingSpot`·`readingSpot`·`holdAt`·`LineAdapter.items`·`LineAdapter.indexOf`·`SessionHub.MAX_LINES` (Task 2)

화면 (설계의 그림 그대로):
- 필드: `private val hits = SearchHits<LogLine> { it.text.plain }`, 검색 줄·검색 칸·개수·▲·▼ 뷰, `private val searchTask = Runnable { runSearch() }`.
- 위 줄 💾 왼쪽에 `ui.button("🔍", "ghost") { openSearch() }`, 크기 `ui.lp(ui.dp(44), ui.dp(40))`.
- 채팅 페이지: `menuBanner` 와 `logCard` 사이에 검색 줄(`ui.horizontal()`, 처음엔 GONE): 검색 칸 `ui.input(tr("채팅에서 찾기", "Search chat"))`(가중치 1, `IME_ACTION_SEARCH` = 키보드만 내림, 글자가 바뀌면 200ms 뒤 `runSearch`) · 개수 `ui.text("", 13f, p.muted)` · `ui.button("▲", "plain")` · `ui.button("▼", "plain")`(각 `ui.lp(ui.dp(42), ui.dp(46))`) · `ui.button("✕", "ghost")`.
- 함수: `openSearch()`(채팅 탭이 아니면 `showPage(0)`, 검색 줄 보이기, `list.transcriptMode = TRANSCRIPT_MODE_DISABLED`, 검색 칸에 커서·키보드), `closeSearch()`(대기 중인 검색 취소, 검색어 비우기, `hits.clear()`, 숨기기, `TRANSCRIPT_MODE_NORMAL`, 키보드 내림, 다시 그림, `goBottom()`), `runSearch()`(`hits.search(검색 칸 글자, adapter.items)` → 다시 그림 → 고른 줄이 있으면 `scrollToLine` → 개수·버튼 갱신), `moveSearch(older: Boolean)`(옮겨졌을 때만 다시 그림·`scrollToLine`·갱신), `scrollToLine(line)`(`adapter.indexOf(line)` 이 0 이상이면 `holdAt(Spot(그 번호, list.height / 3))`), `refreshSearchViews()`(개수 = `ChatSearch.label(hits.query, hits.position, hits.count)`, ▲▼ = `canOlder`/`canNewer` 에 따라 `isEnabled` 와 `alpha`(꺼짐 0.35)), `goBottom()`(`list.setSelection(adapter.count - 1)` + `pendingSpot = BOTTOM`, `BOTTOM = Spot(-1, 0)`).
- `readingSpot()` 고침: `pendingSpot === BOTTOM` 이면 null, 검색 줄이 열려 있으면 맨 아래여도 null 이 아니라 지금 자리.
- `add` 고침: 붙인 줄은 `hits.appended`, 뺀 줄들은 `hits.dropped`. 바꾸기 전에 `pendingSpot === BOTTOM` 이었으면 `notifyDataSetChanged()` 뒤 `list.setSelection(adapter.count - 1)` 다시. 검색어가 있으면 `refreshSearchViews()`.
- `reload` 고침: 새로 채운 뒤 `hits.refill(items)`, 검색어가 있으면 `refreshSearchViews()`.
- 하이라이트(`getView`): 검색어 q 가 있으면 `occ = ChatSearch.find(line.text.plain, q)`. 조각마다 그 조각이 시작하는 줄 글자 위치(`plainPos`, 조각 글자 길이의 누적)와 `sb` 위치(`start`)를 기억하고, `Glyphs.append` 뒤에 `sb` 에 조각 글자가 그대로 들어갔으면(`sb.length - start >= text.length` 이고 `TextUtils.regionMatches(sb, start, text, 0, text.length)`) `ChatSearch.within(occ, plainPos, text.length)` 의 각 범위에 `BackgroundColorSpan(강조색 반투명)`. 그림으로 바뀐 조각은 건너뜀. 행 배경: `q != null && line === hits.current` 면 옅은 강조색, 아니면 투명(재사용 뷰라 매번 정함). 색은 `p.accent` 의 알파만 바꿈(글자 배경 약 45%, 행 약 15%).
- 뒤로 가기: `requestBack()` 맨 앞에서 검색 줄이 열려 있으면 `closeSearch()` 하고 끝.
- `pause()`: 대기 중인 검색 작업 취소.

- [ ] **Step 1: smoke 단계 먼저 쓰기** — `shot "04-chat"` 바로 뒤에:
  ```bash
  # ---------------------------------------------------------------- 4a. 채팅 검색 (v2.7.0): 찾은 줄 수·이동·없음·닫기
  tap "🔍"; sleep 1
  adb shell input text "diamond"; sleep 2
  shot "04b-search"
  present "2/2"
  tap "▲"; sleep 1
  present "1/2"
  adb shell input text "zz"; sleep 2
  present "No results"
  tap "✕"; sleep 1
  absent "No results"
  absent "1/2"
  shot "04c-search-closed"
  ```
  RED 근거(에뮬레이터는 CI 에만 있음): 지난 smoke(실행 47287834063)의 `log.txt` 전체에 "2/2"·"1/2"·"No results"·"Search chat"·"🔍" 가 한 번도 없다 → 옛 빌드에서는 `tap "🔍"` 이 "찾지 못함", `present` 가 "실패" 로 판정된다(빈 통과 없음). 영어 체험 채팅에서 "diamond" 가 든 줄은 "9 PM! First prize is a diamond block" 과 "[Reward] … Diamond x1 delivered!" 둘.
- [ ] **Step 2: 화면 구현** — 위 "화면" 대로.
- [ ] **Step 3: 버전·문서** — `jamsuham.version=2.7.0`. `CLAUDE.md`: `ChatPanel` 설명에 채팅 검색(🔍·검색 줄·찾은 줄로 이동·검색 중엔 안 따라감)·화면 채팅 1만 줄·스크롤 막대·읽던 자리 고정(`pendingSpot`), `ChatLog` 의 1만 줄, 하네스 모드 목록에 `chatsearch(N: …)`, "다음 세션" 머리와 v2.7.0 항목(설계·계획 경로, 확인한 것, 못 본 것).
- [ ] **Step 4: 컴파일·회귀 확인**
  Run: `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github -q`, `-Pflavor=play`, `harness chatsearch`, `harness demo`, `harness hardening`
  Expected: 컴파일 출력 없음, `RESULT chatsearch N/N`, `RESULT demo … 모두 true`, `RESULT hardening 35/35`
- [ ] **Step 5: 커밋**
  ```bash
  git add app/src/main/kotlin/kr/jamsuham/app/ChatPanel.kt tools/screenshots/smoke.sh gradle.properties CLAUDE.md
  git commit -m "v2.7.0: 채팅 검색 — 🔍, 찾은 줄로 이동, 개수·▲▼, smoke 단계"
  ```
- [ ] **Step 6: smoke (브랜치)** — `gh workflow run smoke.yml --ref chat-search` → 끝까지 기다림.
  Expected: `smoke`·`versions` 둘 다 success, `log.txt` 에 "있음 확인: 2/2"·"있음 확인: 1/2"·"있음 확인: No results"·"없음 확인: No results", `04b-search.png` 에 강조색이 보임.
