# 폰마다 따로 들어가고 나가기 구현 계획 (클라우드 3.12.0 · 앱 2.11.0)

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking. 사용자 결정(2026-12-25)으로 묻지 않고 끝까지 만들고, 검토는 끝에 새 검토자가 브랜치 전체를 한 번 본다.

**Goal:** 연결한 폰이 여러 대여도 클라우드 잠수 하나에 폰마다 따로 들어가고 나가며, 마지막 폰이 나가면 잠수가 꺼진다.

**Architecture:** 서버가 서버 항목마다 "들어와 있는 폰"(앱 토큰의 해시)을 회원의 서버 파일에 적고 화면 소식으로 알린다. 앱은 그 목록에 자기 번호가 있을 때만 그 잠수를 비추고, [끊기]는 `stop` 대신 새 `leave` 를 보낸다. 판단과 글은 core 의 순수 함수(`PhonesIn`)에 두고 PC 에서 시험한다.

**Tech Stack:** Kotlin/JVM(서버·core), 안드로이드 뷰(XML 없음), 하네스(`tools/corebuild/harness`), 에뮬레이터 스크립트(bash + node).

**Spec:** `docs/superpowers/specs/2026-12-25-phones-join-separately-design.md`

## Global Constraints

- 그대로: `Wire.API` 1, `LinkCrypto.LINK_VERSION` 4, `CloudEntry`, `TERMS_VERSION` 2, 웹 화면, 가벼운 소식(`events?only=control` — 모드가 읽는다. `phones` 를 싣지 않는다).
- 모드 1.0.1 과 앱 2.10.0 은 고치지 않고 그대로 돌아야 한다. 새 앱 + 예전 서버(3.11.2)는 지금처럼 움직인다.
- 폰이 한 대면 앱에서 켜고 끄는 것은 지금과 똑같다.
- 앱 글은 `tr("한국어", "English")`, 주석은 한국어. 결제·가격 이야기는 앱에 넣지 않는다. 토큰·해시를 기록에 찍지 않는다.
- 시험에서 `dose.kr` 을 시작하지 않는다.
- `main` 푸시(= 릴리스)는 사용자에게 따로 묻는다. 작업 브랜치 `phones-apart` 는 에뮬레이터 시험을 돌리려고 푸시한다.

## Review Focus

1. 두 폰이 거의 동시에 나간다 → 아무도 없는데 켜진 채로 남지 않는다 → Task 1 `두 폰이 동시에 나가도 꺼짐`.
2. 끄는 중에 다른 폰이 들어온다 → 다 꺼진 뒤 다시 켜지고 그 폰만 들어와 있다 → Task 1 `끄는 중에 들어가면`.
3. 시작의 답(자리에 있는 게임이 나오기를)을 기다리는 동안 [끊기]를 누른다 → 켜지지 않는다 → Task 1 `기다리는 시작을 나가기로 취소`.
4. 두 폰 가운데 하나만 새 앱이거나 서버가 예전 것이다 → 지금처럼 움직인다 → Task 1 `예전 앱의 끊기`, Task 2 `들어와 있는지`.
5. B폰이 직접 잠수로 이어받은 뒤 A폰의 늦은 [끊기]가 닿는다 → B폰은 그대로다 → Task 1 `늦은 나가기는 다른 폰의 직접 잠수를 끊지 않음`.

---

### Task 1: 서버 — 들어와 있는 폰

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt` (`ServerFile`, `servers()`, `saveServers()`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Games.kt` (`tookFrom`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Sessions.kt` (`boxJson`·`helloJson`·`closeSubs`·`deleteEntry`·`start`·`prepare`·`begin`·`launch`·`stop`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Http.kt` (`start` 가 부른 기기를 넘김, 새 `leave`), `HttpLink.kt` (`APP_SERVER`)
- Test: `tools/corebuild/harness/src/main/kotlin/AppLinkTests.kt`

**Interfaces:**
- Produces: `POST servers/{id}/leave`(앱 토큰만) → `{ok}`·404·403 `not_allowed` / 세션 JSON `phones: [{id, label}]`(id = 기기 목록의 id = 해시 앞 12자, label = "앱 · Galaxy S24", 들어온 순서) / 전체 소식 hello 의 `device`(그 연결의 id) / SSE `phones {sid, phones}`(바뀌었을 때만, 그 잠수의 `status` 보다 먼저)
- `SessionManager.start(member, id, force, note = null, take = false, by: TokenRec? = null, restore: Boolean = false): StartResult`, `SessionManager.leave(memberId: String, id: String, phone: String): Boolean`

- [ ] **Step 1: 실패하는 시험** — `linkScenario` 의 `allowed` 목록에 `"leave"`, 그리고 `appLinkTest()` 가 부르는 새 장면:

```kotlin
/** [ears] 가 들은 것으로 본 [sid] 잠수: 들어와 있는 폰들의 이름과 상태 (hello·entry·phones·status 가운데 마지막 것) */
private fun shown(ears: FakeDevice, sid: String): Pair<List<String>?, String?>

private fun LinkRig.phonesScenario(c: Checks) {
    val (app, base, runner) = launch("phones")
    val web = user(base, "Steve"); put(web, "s1", "play.example.org")
    val a = phone(web, "Phone A").also { it.listen() }; val b = phone(web, "Phone B").also { it.listen() }; val old = phone(web, "Old")
    val ears = FakeDevice(base, old.token).also { it.listen(all = true) } // 들어가지 않는 셋째 폰이 듣는다
    val game = game(web).also { it.listen() }
    fun FakePhone.go(vararg how: Pair<String, Any?>) = call("POST", "servers/s1/start", jsonOf(*how))
    fun FakePhone.out() = call("POST", "servers/s1/leave").status
    fun sees(state: String, vararg phones: String) = waitFor(3000) { shown(ears, "s1") == phones.toList() to state }
```

  단언 (이름 = `c.check` 의 첫 인자):
  - `A폰이 켜면 A폰만`: `a.go()` 200, 실행기 `online()` → `sees("ONLINE", "Phone A")`; 새로 붙은 화면의 hello 도 같고 그 `device` 가 `GET me` 의 그 기기 id 와 같음; 그 시작에서 `phones` 소식이 `status PREPARING` 보다 먼저
  - `들어와 있지 않은 폰의 나가기는 아무 일도 없음`: `b.out() == 200 && run.stops == 0`, 목록 그대로
  - `들어가기는 다시 접속하지 않고 더하기만`: `b.go()` 두 번 → `runner.runs.size` 그대로, `sees("ONLINE", "Phone A", "Phone B")`
  - `A폰이 나가도 잠수는 그대로`: `a.out()` → `run.stops == 0 && sees("ONLINE", "Phone B")`
  - `마지막 폰이 나가면 꺼짐`: `b.out()` → `run.stops == 1`, 상태 `STOPPED`, `holderOf(web, "s1") == null`
  - `웹에서 끊고 다시 켜면 켠 폰만` / `잠수 끄기(stop)도 같음` / `예전 앱의 끊기(들어온 적 없는 폰의 stop)는 모두 끔`
  - `웹·게임에서 켜면 아무 폰도 없고, 들어갔다 나가면 꺼짐`
  - `웹에서 폰을 로그아웃시키면 그 폰만 빠짐`, `마지막 폰이 연결을 끊어도 잠수는 그대로`: `stops == 0`, 상태 `ONLINE`
  - `게임이 이어받았다 되돌려도 들어와 있던 폰 그대로`: 저절로(`restore`)와 그 게임의 `start {take}` 둘 다 `["Phone A", "Phone B"]`; `이어받지 않은 게임이 켜면 아무도 없음`
  - `기다리는 시작을 나가기로 취소`: 답 없는 게임이 있는 자리에 `a.go("take" to true)` 를 보내고 0.4초 뒤 `a.out()` → 시작의 답 400, `holdersOf` 에 `cloud` 없음
  - `거절된 시작은 목록을 바꾸지 않음`: 게임이 있는 자리에 `b.go()` → 409, 목록 그대로
  - `끄는 중에 들어가면 다 꺼진 뒤 다시 켜지고 그 폰만`: `run.delivers = false` → `a.out()` → `b.go()` 200 → `delivers = true; run.stop()` → 새 실행, `["Phone B"]`
  - `두 폰이 동시에 나가도 꺼짐`: 20번 되풀이해 둘이 함께 `out()` → 번마다 `stops == 1`
  - `늦은 나가기는 다른 폰의 직접 잠수를 끊지 않음`: `b.seat("s1", run, take = true)` 뒤 `a.out()` → `holdersOf(web, "s1").single()` 이 B폰, `b.count("takeover") == 0`
  - `웹·게임은 나가기를 못 씀, 없는 서버는 404`
  - `가벼운 소식에는 폰 목록이 없음`: `(a.seen + game.seen).none { "phones" in it.second.toString() }`
  - `우리 서버를 다시 켜도 그대로`: 두 폰이 들어와 있을 때 `app.stop()` → 같은 설정으로 새 `CloudApp` → 새 hello 에 `["Phone A", "Phone B"]`, 잠수 이어짐
  - `서버를 지우면 함께 지움`: 지우고 같은 id 로 다시 넣으면 `[]`

- [ ] **Step 2: 실패 확인** — `. .superpowers/helpers/t.sh; build && h applink`. 새 장면만 실패 (예전 96개는 통과).

- [ ] **Step 3: 구현**
  - `ServerFile.phones: HashMap<String, LinkedHashSet<String>>`, 파일 키 `phones`(서버 id → 해시 배열). 읽을 때 남은 서버의 것만.
  - `Games.tookFrom(sid: String, device: String): Boolean` — 그 잠수를 끊은 것이 이 기기의 게임인지.
  - `SessionManager` 의 비공개 함수 셋: `phonesIn(memberId, id): List<String>`(지금도 이 회원의 앱 토큰인 해시만), `setPhones(h, id, now: List<String>)`(그대로면 아무것도 안 함, 저장하고 `phones` 소식), `turnOff(h, box)`(= 지금 `stop` 의 `turned(off = true)` + `stopBox`, `stop`·`leave` 가 같이 쓴다).
  - 켤 때 남을 폰: `restore` 이거나 `tookFrom(id, by.hash)` 면 그대로(기다리기 **전에** 정한다 — 게임이 나가면 `took` 이 지워진다) · `holding(h, box)` 이면 지금 폰 + 부른 폰 · 아니면 부른 폰만. `launch` 가 실행기에 맡긴 뒤 `setStatus(PREPARING)` 바로 앞에서 `setPhones` (맡기지 못하면 안 바뀐다). `prepare` 의 "이미 켜져 있음" 은 `tellAgain` 앞에서 더한다.
  - `leave`: spec 의 "서버" 절 그대로, 회원 잠금 하나 안에서. 마지막 폰이면 목록은 두고 `turnOff`.
  - `closeSubs` 는 모든 서버에서 그 해시를 빼고(끄지 않는다), `deleteEntry` 는 `sf.phones.remove(id)`.
  - `Http.kt` 의 `leave`: `w.token.kind != "app"` 이면 403 `not_allowed`.

- [ ] **Step 4: 통과 확인** — `h applink` 모두 통과. 그대로인지: `h gamelink`(85)·`h phonelink`(60)·`h webapi`(196)·`h nodeunit`(100)·`h license`(44)·`h members`(16).
- [ ] **Step 5: 커밋** — `서버: 클라우드 잠수에 들어와 있는 폰을 적는다 (폰마다 들어가고 나가기)`

---

### Task 2: core — 앱이 쓰는 판단과 글

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/cloud/PhonesIn.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/cloud/CloudClient.kt` (`leave`)
- Test: `tools/corebuild/harness/src/main/kotlin/PhoneLinkTests.kt`

**Interfaces:**
- Consumes: Task 1 의 `phones`·`device`·`leave`
- Produces: `class PhoneIn(val id: String, val label: String)`, `object PhonesIn` 의 `parse(o: JsonObject): List<PhoneIn>?`(키가 없으면 null = 예전 서버), `joined(phones: List<PhoneIn>?, me: String?): Boolean`, `others(phones: List<PhoneIn>?, me: String?): List<String>`(이름표의 "앱 · " 를 뗀 것), `onText(names)`·`withText(names)`·`leaveText(names): String`, `CloudClient.leave(id: String)`

- [ ] **Step 1: 실패하는 시험**

```kotlin
private fun phonesRules(c: Checks) {
    val both = listOf(PhoneIn("a1", "앱 · Galaxy S24"), PhoneIn("b2", "앱 · Galaxy Tab"))
    c.check("들어와 있는지: 목록에 있으면. 예전 서버(목록이나 내 번호가 없음)면 언제나", PhonesIn.joined(both, "a1") && !PhonesIn.joined(both, "c3") && !PhonesIn.joined(emptyList(), "a1") && PhonesIn.joined(null, "a1") && PhonesIn.joined(both, null))
    c.check("다른 폰의 이름", PhonesIn.others(both, "a1") == listOf("Galaxy Tab") && PhonesIn.others(both, "c3") == listOf("Galaxy S24", "Galaxy Tab") && PhonesIn.others(null, "a1").isEmpty() && PhonesIn.others(both, null).isEmpty())
    c.check("안 들어간 잠수의 글", PhonesIn.onText(emptyList()) == "클라우드에서 잠수 중" && PhonesIn.onText(listOf("Galaxy S24")) == "Galaxy S24에서 잠수 중" && PhonesIn.onText(listOf("Galaxy S24", "Pixel", "Tab")) == "Galaxy S24 외 2대에서 잠수 중")
    c.check("함께 들어와 있을 때의 글", PhonesIn.withText(listOf("Galaxy Tab")) == "Galaxy Tab도 들어와 있음" && PhonesIn.withText(listOf("Galaxy Tab", "Pixel")) == "Galaxy Tab 외 1대도 들어와 있음" &&
        PhonesIn.leaveText(listOf("Galaxy Tab")) == "Galaxy Tab도 들어와 있어서, 이 폰이 나가도 잠수는 계속됩니다.")
    fun read(json: String) = PhonesIn.parse(JsonParser.parseString(json).asJsonObject)?.map { it.id + "/" + it.label }
    c.check("받은 목록 읽기", read("""{"phones":[{"id":"a1","label":"앱 · Galaxy S24"},{"label":"x"},3]}""") == listOf("a1/앱 · Galaxy S24") && read("""{"phones":[]}""") == emptyList<String>() && read("{}") == null)
}
```

  `clientScenario` 에: 켠 뒤 `phones` 소식을 `PhonesIn` 으로 읽으면 hello 의 `device` 가 들어와 있음; 둘째 앱이 `start` → 첫 앱이 `leave` → `run.stops == 0` → 둘째 앱이 `leave` → `run.stops == 1` (`폰마다 나가기: 다른 폰이 있으면 그대로, 마지막 폰이면 꺼짐`). 그 뒤의 `끊기·지우기` 는 새로 켠 실행으로.

- [ ] **Step 2: 실패 확인** — `build` 가 `Unresolved reference: PhonesIn` 으로 실패.
- [ ] **Step 3: 구현** — 위 시그니처대로. 영어: `AFK in the cloud` · `AFK on X` · `AFK on X and N more` · `X is in too` · `X and N more are in too` · `X is in too, so AFK keeps going after this phone leaves.`(여럿이면 `X and N more are in too, so …`).
- [ ] **Step 4: 통과 확인** — `h phonelink` 모두 통과, `h applink` 그대로.
- [ ] **Step 5: 커밋** — `core: 클라우드 잠수에 들어와 있는 폰을 읽고 글로 쓰는 판단`

---

### Task 3: 앱 화면 + 눌러 보기

**Files:**
- Modify: `app/src/main/kotlin/kr/jamsuham/app/CloudHub.kt`, `BaseActivity.kt` (`startServer`), `MainActivity.kt` (`renderList`·`toggle`), `ChatPanel.kt` (`requestBack`·`render`)
- Test: `tools/screenshots/link.sh`, `tools/screenshots/link-web.js`

**Interfaces:**
- Consumes: Task 2 의 `PhonesIn`·`CloudClient.leave`
- Produces: `CloudHub.joinable(server: ServerEntry): List<String>?`(클라우드에서 켜져 있는데 이 폰은 안 들어와 있으면 들어와 있는 폰들의 이름, 아니면 null), `CloudHub.others(serverId: String): List<String>`(이 폰과 함께 들어와 있는 폰들), `CloudHub.stop(serverId: String, all: Boolean = false): Boolean`

- [ ] **Step 1: 눌러 보는 차례를 먼저 적는다** — `link-web.js`: `phone2 start|leave|stop <id>`(처음 부를 때 웹에서 만든 코드로 "Galaxy Tab" 을 연결), `in <id> <수>`(들어와 있는 폰이 그 수가 될 때까지 30초, 이름을 찍는다). `link.sh` 의 2번 끝(클라우드 잠수를 끊은 뒤)에:

```bash
web phone2 start web; web wait web cloud
see "Galaxy Tab에서 잠수 중"            # 저절로 들어가지 않는다
web in web 1
row "웹에만 있는 서버" "들어가기"; see "잠수 중 · "; web in web 2
list; bottom; see "Galaxy Tab도 들어와 있음"
row "웹에만 있는 서버" "나가기"; see "이 폰이 나가도 잠수는 계속됩니다"
tap "이 폰만 나가기"; web in web 1; web wait web cloud; see "Galaxy Tab에서 잠수 중"
row "웹에만 있는 서버" "들어가기"; web in web 2
web phone2 leave web; web in web 1; web wait web cloud   # 다른 폰이 나가도 이 폰의 잠수는 그대로
list; bottom; row "웹에만 있는 서버" "끊기"; web wait web -   # 혼자면 지금처럼 바로
web phone2 start web; web wait web cloud
row "웹에만 있는 서버" "들어가기"; web in web 2
tap "←"; see "화면만 닫기"; tap "잠수 끄기"; web wait web -
```

- [ ] **Step 2: 구현** (`CloudHub`)
  - `Conn.me`(hello 의 `device`), `Box.phones`(`PhonesIn.parse`), `inside(id, b)` = `starting[id]` 가 있으면 그 반대([끊기]를 안 눌렀는지), 없으면 `PhonesIn.joined(b.phones, conn.me)`.
  - `show(id)` 맨 앞: 켜져 있는데 `!inside` 면 `SessionHub.remoteEnd(id)` 하고 끝. `status` 소식은 비추고 있고 (꺼졌거나 `inside`) 일 때만 `remoteStatus`, 아니면 `show`. `phones` 소식은 `b.phones` 를 바꾸고, 켜져 있으면서 비추는지가 `inside` 와 다를 때만 `show`.
  - `start`: `joinable` 이면 같은 계정의 다른 줄·다른 계정 물음과 `putEntry` 를 건너뛴다. 성공하면 내 번호를 `b.phones` 에 넣고(없을 때만) 켜져 있으면 `show(id)`. 실패했는데 켜져 있는 잠수면 `show(id)`(안 들어간 모습으로 돌아간다).
  - `stop(serverId, all)`: `all` 이거나 `conn.me == null`(예전 서버)이면 `client.stop`, 아니면 `client.leave`. 되면 다른 폰이 남아 있을 때만 `b.phones` 에서 나를 빼고 `show`.
- [ ] **Step 3: 구현** (화면)
  - `BaseActivity.startServer`: `if (server.cloud || CloudHub.joinable(server) != null) return CloudHub.start(server)`.
  - 목록: `joinable` 이면 상태 글 `PhonesIn.onText(이름들)`, 점은 `ui.p.muted`, "☁ 클라우드" 표시, 단추 `tr("들어가기", "Join")`(primary). 켜져 있고 `others` 가 있으면 끝에 `PhonesIn.withText`, 단추 `tr("나가기", "Leave")`(danger) → 창(제목 `tr("이 폰만 나갈까요?", "Leave on this phone only?")`, 글 `PhonesIn.leaveText`): `tr("이 폰만 나가기", "Leave on this phone")` · `tr("잠수 끄기", "Turn off AFK")` · `tr("취소", "Cancel")`. 누를 때 이미 꺼졌으면 아무것도 안 한다.
  - 채팅의 뒤로 가기 창: `others` 가 있으면 안내 글 `PhonesIn.leaveText`, 단추 `tr("화면만 닫기", "Just close the screen")` · `이 폰만 나가기` · `잠수 끄기` · `머무르기`. 혼자면 지금 그대로.
  - 채팅 위 줄: `joinable` 이면 상태 글 `PhonesIn.onText`, 단추 글 `들어가기`(아니면 지금의 `접속`).
- [ ] **Step 4: 컴파일** — `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github` 와 `-Pflavor=play` 둘 다 성공.
- [ ] **Step 5: 커밋하고 눌러 보기** — `앱: 클라우드 잠수에 폰마다 들어가고 나가기` 커밋 → 브랜치 푸시 → `gh workflow run smoke.yml --ref phones-apart -f only=link` → `link` 작업 성공, `log.txt` 에 `실패`·`찾지 못함` 없음, 그림(`12b`~`12f`)을 눈으로 확인.

---

### Task 4: 방침·버전·패치노트·문서 (낼 준비)

**Files:**
- Modify: `cloud/src/main/resources/web/privacy-ko.html`·`privacy-en.html`, `app/src/main/assets/legal/privacy-policy.md` (영어판이 있으면 그것도)
- Modify: `cloud/version.properties`(3.12.0), `cloud/src/main/resources/web/patchnotes.js`, `gradle.properties`(2.11.0), `app/src/main/assets/patchnotes.json`
- Modify: `CLAUDE.md`, `docs/HANDOFF.md`, 설계 문서의 "Unresolved"

- [ ] **Step 1: 방침** — 앱을 연결했을 때 저장하는 것에 "클라우드 잠수마다 어느 휴대폰이 들어와 있는지"(서버를 지우거나 그 폰을 로그아웃시키거나 탈퇴하면 지움)와 바뀐 날을 적는다. `TERMS_VERSION` 은 그대로.
- [ ] **Step 2: 버전과 패치노트** — 웹·앱 맨 위에 새 버전. 쓰는 법(`how`)은 새 버전의 글로 옮긴다. 이용자용 글, 줄마다 [한국어, 영어].
- [ ] **Step 3: 확인** — `node tools/test-server/cloud/notes-test.mjs`, `h patchnotes`(저장소 맨 위에서), `h webapi`(탈퇴 안내·방침 문구 시험) 통과.
- [ ] **Step 4: 전체 다시** — `h` 로 `cloud.yml` 의 모드 모두, `web-link-test.js`·`web-test.js`·`web-touch-test.js`, 앱 두 판 컴파일.
- [ ] **Step 5: 문서와 커밋** — `CLAUDE.md` 의 앱 연동 절과 "다음 할 일", `docs/HANDOFF.md`.
