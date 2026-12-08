# 웹 5단계 칭호 그림 (cloud 3.5.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 서버 리소스팩의 그림 글자(칭호·아이콘)를 웹의 채팅·접속자·인벤토리·메뉴에 앱처럼 그림으로 그리고, 상태 칸·줄 메뉴·서버 설정에 앱과 같은 팩 정보와 켜고 끄기를 둔다.

**Architecture:** 본 서버가 `pack` 소식(접속용 서버도 이미 link 로 넘긴다)을 받으면 엔진 `PackFonts.load` 로 그림 글자 자료를 읽는다. 받는 길에 엔진의 새 `PackNet` 을 끼워 연결마다(리디렉션 포함) `NetGuard.checkPackUrl` 로 주소를 확인하고 회원별 하루 받는 양을 센다. 읽은 결과는 `pack-cache/<팩 id>/` 에 웹용 표(`fonts.json`)와 고친 PNG(`img/<n>.png`)로 적고 메모리에서 버린다. 웹은 세션의 팩 상태(SSE `pack`·스냅샷 `packs`)를 보고 표와 그림을 받아(오래 캐시) 앱 `Glyphs.kt` 의 규칙대로 canvas 로 자르고 물들여 `<img>` 로 넣는다.

**Tech Stack:** Kotlin/JVM (`com.sun.net.httpserver`, Gson), 엔진 `core/pack`, 빌드 도구 없는 ES 모듈 웹(canvas), harness(Kotlin)·node·Playwright 시험.

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — 7절 "5단계 — 칭호 그림 (v3.5.0)", 6.7 줄 메뉴("(5단계 뒤) 그림 글자 정보"), 6.8 시험(`harness cloud` 에 칭호 그림), 부록 A 표의 "칭호 그림"·"상태" 줄.

## Global Constraints

- 하지 않는 것 (1단계부터): 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 나누기, `data/` 를 암호화 없이 내보내기, 토큰·비밀값을 로그에 찍기, 앱(`app/`) 동작 바꾸기.
- 엔진에 더하는 것은 `PackFonts.load(…, net: PackNet = PackNet.OPEN)` 하나. 기본값이면 지금과 같다 → 앱 그대로, `harness packlimits` 16·`hardening` 35·`spaces` 결과 그대로.
- `Wire.API` 1·`CloudEntry`·`LinkCrypto.LINK_VERSION` 3 그대로 (팩은 본 서버가 받는다).
- 팩 한도는 엔진 그대로(`PackAttempts` 포함). 통째로 받기 상한 150MB(앱의 와이파이와 같음). `PackBudget`(메모리에 올려 둔 팩 합계)은 쓰지 않는다 — 서버는 읽은 결과를 디스크에 적고 바로 버리고 동시에 받는 것은 2개뿐이라 쌓이지 않는다. `PackLimiter`(접속마다 주소 16개) 대신 지금의 `box.packs` 8개(실행마다)를 그대로 쓴다. **받는 양 한도: 회원마다 하루(한국 날짜) 300MB** (설계 "받는 양 한도는 회원별로도 둔다").
- 팩 id = SHA-1(`"pack1\n" + url + "\n" + hash`) 소문자 40자. 서버가 알려 준 hash 만으로 캐시하지 않는다 (다른 회원의 서버가 같은 hash 로 다른 그림을 넣지 못하게).
- 캐시 폴더는 `data/` 밖 `<data 폴더의 부모>/pack-cache` (백업에 안 들어감). 7일 동안 안 쓴 팩은 지우고, 합계가 2GB 를 넘으면 지금 안 쓰는 것 가운데 오래된 것부터.
- 그림 규칙 = 앱 `Glyphs.kt`: 오른쪽 투명 열 자르기 · 칸이 2048×2048 화소를 넘으면 안 그림 · 높이 ≤ 0 은 안 그림 · 가로 > 세로×5 이고 75% 이상 불투명(알파 ≥ 128)이면 안 그림 · 배경 띠 건너뛰기(이어진 음수 빈칸 합의 크기 ≥ 바로 앞에 이어진 그림들 폭 합 × 0.5) · 높이 = clamp(0.95·h/8, 0.4, 2.5)em · 픽셀 그대로(`image-rendering: pixelated`) · 기준선에 맞춤 · 가공하지 않은 글자색(`c`)이 있고 0xFFFFFF 가 아니면 RGB 를 곱함 · 그리지 못한 개인 사용 영역 글자는 넣지 않음 · 기본 글꼴 글자를 팩이 그림으로 바꾼 것(예 `鱗`)도 그림으로.
- 그림 글자 설정이 꺼져 있거나 표가 없으면 웹은 지금과 똑같이 그린다(`g` 조각은 버리고 `t` 만).
- 서버가 만드는 글은 한국어만. 웹 글은 `t('한국어', 'English')`. 앱에 있는 문구는 앱 그대로 (아래 각 작업에 적음).
- 릴리스 안 함 (3.6.0 에서 한 번 — 사용자 결정). `jamsucloud.version=3.5.0`.
- 개인정보처리방침은 바꾸지 않는다 (리소스팩은 마인크래프트 서버의 파일이지 이용자 정보가 아님, 그림 글자 설정은 1번의 "서버 설정"). 결정 문서에 적는다.

## Review Focus

1. 리디렉션으로 내부망(127.0.0.1·10.x·192.168.x·이 컴퓨터 주소)이나 http 밖(`file:` 등)으로 보내는 팩 주소 → 그 단계에서 막히고 그 주소로는 요청이 가지 않는다 (Task 1·2 시험).
2. 두 회원의 서버가 같은 팩을 동시에 보냄 → 한 번만 받고 둘 다 ready, 받는 양은 처음 부른 회원에게만 센다 (Task 2 시험).
3. 보호된 팩의 망가진 PNG(조각 CRC·zlib adler32 틀림) → 서버가 고친 PNG 를 내줘서 브라우저가 읽는다 (Task 2 시험: 내준 바이트의 CRC·adler32 가 맞고 화소가 같다).
4. 위로 올려 읽는 중에 그림 글자가 생기거나 사라짐(표가 늦게 옴·그림 파일이 늦게 옴·설정 끄기) → 읽던 줄이 제자리 (Task 5 시험).
5. 잠수 중에 그림 글자 설정을 끔/켬 → 바로 숨고 더 받지 않음 / 이미 받은 팩 소식으로 다시 받음. 그 팩이 없는 다른 회원은 팩 id 로 표·그림을 받지 못함 (Task 3 시험).

---

### Task 1: 엔진 — 리소스팩을 받는 길에 끼우는 확인 (`PackNet`)

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/pack/PackNet.kt`
- Modify: `core/src/main/kotlin/kr/jamsuham/core/pack/PackFonts.kt` (`load`, `open`, `RangedZip`(생성자·`open`·`range`), `FullZip.download`, `readLimited`, `copyLimited`)
- Create: `tools/corebuild/harness/src/main/kotlin/PackWebTests.kt` (모드 `packweb`, 이 작업은 "엔진" 묶음)
- Modify: `tools/corebuild/harness/src/main/kotlin/PackLimitTests.kt` — `RangeServer`·`CraftEntry`·`craftZip`·`deflateRaw`·`Provider`·`fontJson`·`realPng`·`fakePng` 를 `private` → `internal`. `RangeServer` 에 `val requests = AtomicInteger()`(받은 요청 수), `val probes = AtomicInteger()`(`Range: bytes=0-0` 요청 수), `@Volatile var redirect: String? = null`(있으면 302 + `Location`), `@Volatile var status: Int? = null`(있으면 그 상태만, 본문 없음), `@Volatile var delayMs = 0L`(답하기 전에 기다림)
- Modify: `Harness.kt`(모드 `packweb`), `.github/workflows/cloud.yml`(CI 모드 목록 끝에 `packweb`)

**Interfaces:**
- Produces:
  ```kotlin
  /** 리소스팩을 받는 길에 끼우는 확인 (클라우드 3.5.0: 내부망 막기·회원별 받는 양). 앱은 [OPEN] */
  interface PackNet {
      /** [url] 에 연결하기 직전 (처음 주소와 리디렉션마다). 막으려면 IOException */
      fun check(url: java.net.URL) {}
      /** 받은 바이트 수 (여러 스레드에서 불린다). 막으려면 IOException */
      fun received(bytes: Int) {}
      companion object { val OPEN: PackNet = object : PackNet {} }
  }
  ```
  `PackFonts.load(url: String, hash: String?, cacheDir: File, maxFullBytes: Long, log: CoreLog = CoreLog.STDOUT, net: PackNet = PackNet.OPEN): FontSet`

- [ ] **Step 1: 실패하는 시험** — `PackWebTests.kt` 의 `packWebTest(): Boolean` (`Checks("packweb")`), 엔진 묶음. 팩 `tiny` = `craftZip(listOf(CraftEntry("assets/minecraft/font/default.json", fontJson(listOf(Provider("a.png", listOf(0xE001, 0xE002), perRow = 2)))), CraftEntry("assets/minecraft/textures/font/a.png", realPng(16, 8))))`. 기록하는 `PackNet`(`checked: List<String>`, `got: AtomicLong`). 항목:
  - "check: 처음 주소와 리디렉션한 주소를 차례로" — 서버 A(`redirect = B.url`)·B(`body = tiny`) → `load(A.url, null, 새 폴더, 0, quiet, net)` 의 `glyphCount == 2`, `checked` 의 첫 두 개 == `[A.url, B.url]`.
  - "check 가 막은 리디렉션 주소로는 요청이 가지 않음" — B 의 포트면 던지는 `PackNet` → `load` 가 IOException, `B.requests == 0`.
  - "received: 받은 바이트를 모두 셈" — B 직접, `B.served - got` 이 0 또는 1 (첫 `bytes=0-0` 확인 응답의 1바이트는 읽지 않는다).
  - "net 없이 부르면 예전과 같음" — `load(B.url, null, 새 폴더, 0, quiet).glyphCount == 2`.
- [ ] **Step 2: 실패 확인** — `./gradlew -q -p tools/corebuild :harness:installDist -Pkotlin.compiler.execution.strategy=in-process` 가 `PackNet` 이 없어 컴파일 실패.
- [ ] **Step 3: 구현** — `PackNet.kt`. `PackFonts` 의 받는 길 전부에 `net` 을 넘긴다: `open(url, range, net)` 은 `URL(u).openConnection()` 전에 매번 `net.check(URL(u))`, `copyLimited(…, net)` 는 `read` 할 때마다 `net.received(n)`. `RangedZip(url, total, net)`, `RangedZip.open(url, maxFull, fullFile, net)`, `FullZip.download(conn, max, to, net)`, `readLimited(input, expected, net)`.
- [ ] **Step 4: 통과 확인** — `harness packweb` 이 엔진 묶음 4/4, `harness packlimits` 16/16, `harness hardening` 35/35.
- [ ] **Step 5: 커밋** — `엔진(3.5.0): 리소스팩 받는 길에 PackNet(주소 확인·받은 양) — 기본값은 예전 그대로`

### Task 2: 클라우드 — 팩 받기·저장·고친 PNG (`Packs.kt`, `NetGuard.checkPackUrl`)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/Packs.kt`
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/NetGuard.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/PackWebTests.kt` ("팩 저장" 묶음)

**Interfaces:**
- Consumes: Task 1 의 `PackNet`, `PackFonts.load`·`repairPng`·`pngSize`·`imageSizeOk`·`PackAttempts`.
- Produces:
  - `NetGuard.checkPackUrl(url: java.net.URL, allowPrivate: Boolean)` — 막으면 IOException, 글은 그대로:
    - 스킴이 http·https 가 아님 → `"리소스팩 주소는 http·https 만 받습니다"` (allowPrivate 여도)
    - 호스트(대괄호 뗀 것)가 `HOST` 정규식에 안 맞음 → `"리소스팩 주소에 쓸 수 없는 글자가 있습니다"`
    - (allowPrivate 가 아닐 때) 포트(없으면 80/443)가 80·443·1024 이상이 아님 → `"이 포트(N)의 리소스팩은 받지 않습니다 (80·443·1024 이상만)"`
    - (allowPrivate 가 아닐 때) `InetAddress.getAllByName` 의 **모든** 주소가 `isPublic && !isLocal` 이 아님 → `"리소스팩 주소가 내부망·특수 주소라 받지 않습니다"`
  - ```kotlin
    class Packs(val root: File, private val allowPrivate: Boolean, private val dayQuota: Long = DAY_QUOTA,
                private val diskCap: Long = DISK_CAP, private val clock: () -> Long = System::currentTimeMillis) {
        /** state = "loading" | "ready" | "failed". [gen] = 웹 파일을 적은 시각(ms) — 웹 주소의 ?g= (오래 캐시) */
        data class State(val id: String, val url: String, val state: String, val glyphs: Int = 0, val fonts: Int = 0,
                         val note: String? = null, val report: String? = null, val gen: Long = 0)
        companion object {
            const val DAY_QUOTA = 300L * 1024 * 1024
            const val MAX_FULL_BYTES = 150L * 1024 * 1024
            const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
            const val DISK_CAP = 2L * 1024 * 1024 * 1024
            fun id(url: String, hash: String): String
        }
        /** 이미 ready 면 그 상태를 돌려주고 [done] 은 부르지 않는다. 받기 시작했거나 받는 중이면 "loading" 을 돌려주고 끝나면 [done] (받는 스레드에서) */
        fun request(memberId: String, url: String, hash: String, done: (State) -> Unit): State
        fun state(url: String, hash: String): State?   // 메모리 → 없으면 디스크의 meta.json, 모르면 null
        fun usedToday(memberId: String): Long
        fun fonts(id: String): File?                   // ready 일 때 fonts.json
        fun image(id: String, n: Int): File?           // ready 일 때 img/<n>.png
        fun prune(inUse: Set<String>)
        fun start(inUse: () -> Set<String>)            // 한 시간마다 prune 하는 데몬 스레드 "jamsu-packs"
        fun close()
    }
    ```
  - 디스크: `root/<id>/meta.json`(`url, hash, glyphs, fonts, report(8,000자까지), gen, images`), `root/<id>/fonts.json`, `root/<id>/img/<n>.png`, `root/<id>/used`(마지막으로 쓴 시각 = 수정 시각). 받는 동안은 `root/<id>.work/`(PackFonts 캐시) → 다 적으면 `root/<id>.new/` 를 `root/<id>` 로 이름 바꾸고 `.work` 를 지운다. 켤 때 남은 `*.work`·`*.new` 를 지운다.
  - `fonts.json` = `{"images":[[w,h],…],"fonts":{"<글꼴>":[[cp,img,col,row,cols,rows,height,ascent],…]},"spaces":{"<글꼴>":[[cp,advance],…]}}`. 그림은 글자가 쓰는 것만, 경로 순서로 번호. 내주는 바이트 = `repairPng(원본) ?: 원본`, 그 바이트의 `pngSize` 가 없거나 `imageSizeOk` 가 아니면 그 그림과 그 그림의 글자를 뺀다. cols·rows ≤ 0 인 글자도 뺀다.
  - 받기: 데몬 스레드 2개(`jamsu-pack-N`), 기다리는 줄 32개(차면 failed). 같은 id 를 받는 중이면 [done] 만 더한다. `PackAttempts()` (id 기준) — 받는 양·밀림으로 실패한 것은 세지 않는다. 받는 양: `request` 가 먼저 회원의 오늘 합계를 보고 이미 한도면 바로 failed, 받는 동안은 `received` 가 합계에 더하고 넘으면(그리고 `check` 때 이미 넘었으면) IOException. 받는 동안 한도를 넘었으면 `load` 가 결과를 돌려주더라도(그림 읽기 실패는 엔진이 삼킨다) failed(받는 양 글)로 하고 파일을 적지 않는다.
  - 실패 글(note): 받는 양 `"오늘 이 회원이 받을 수 있는 리소스팩 양(${dayQuota / 1048576}MB)을 다 써서 내일 다시 받습니다"`, 쉬는 중 `"여러 번 실패해서 10분 뒤에 다시 받습니다"`, 밀림 `"리소스팩을 받는 일이 밀려 있어 다음 접속 때 다시 받습니다"`, 그 밖 = 예외 글 (없으면 `"알 수 없는 오류"`).
  - prune: `inUse` 에 없고 `used` 가 `KEEP_MS` 보다 오래된 것을 지운 뒤, 합계가 `diskCap` 을 넘으면 `inUse` 에 없는 것을 `used` 가 오래된 것부터 지운다.

- [ ] **Step 1: 실패하는 시험** ("팩 저장" 묶음, `Packs(새 폴더, allowPrivate = true)`, 시계는 `var now`):
  - "id: url 이나 hash 가 다르면 다름, 소문자 40자" — `Packs.id(u, "a")`·`id(u, "b")`·`id(u2, "a")` 서로 다르고 `[0-9a-f]{40}`.
  - "받기 → loading → ready(글자 2·글꼴 1), 표와 그림" — `request` 의 반환 `state == "loading"`, 5초 안에 done 이 `ready`·`glyphs == 2`·`fonts == 1`·`gen > 0`. `fonts(id)` 의 JSON: `images == [[16,8]]`, `fonts["minecraft:default"]` 에 `[0xE001,0,0,0,2,1,8,7]`·`[0xE002,0,1,0,2,1,8,7]`. `ImageIO.read(image(id,0))` 가 16×8.
  - "ready 면 다시 받지 않음" — 같은 팩 `request` → 바로 `ready`, done 안 불림, 서버 `requests` 그대로.
  - "두 회원이 동시에 → 한 번만 받고 둘 다 ready, 받는 양은 처음 회원만" — 서버 `delayMs = 300`, 새 hash 로 A·B 를 잇달아 `request` → 둘 다 `loading` 을 돌려받고 두 done 모두 ready, `probes` 가 1 늘었고, `usedToday(A) > 0`, `usedToday(B) == 0`.
  - "같은 주소라도 hash 가 다르면 따로 받음(남의 그림을 받지 않음)" — 서버 본문을 다른 팩(글자 0xE00A 하나)으로 바꾸고 다른 hash → 그 표에는 0xE00A 만.
  - "망가진 PNG 는 고쳐서 내줌" — `realPng(16,8)` 의 IDAT CRC 와 zlib adler32 를 틀리게 만든 그림의 팩 → `image(id,0)` 의 모든 조각 CRC 가 맞고, IDAT 를 `Inflater()`(zlib)로 끝까지 풀어도 예외가 없고, `ImageIO` 화소가 원본과 같음.
  - "읽을 수 없는 그림의 글자는 표에서 뺌" — 그림 자리에 아무 바이트(PNG 아님) → ready, `images == []`, 글꼴 표에 그 글자 없음.
  - "받는 양: 넘으면 failed(받는 양 글)·파일 없음, 쉬는 횟수에 안 셈, 다음 날 다시" — `Packs(…, dayQuota = 2000)`, 그림이 무작위 화소 64×64 PNG(16KB 쯤, 이 파일의 `noisyPng`)인 팩 X. 회원 Q 로 4번 → 모두 note 가 `"오늘 이 회원이 받을 수 있는 리소스팩 양("` 으로 시작, `fonts(id) == null`, 첫 번째 뒤로는 서버 `requests` 그대로. 이어서 회원 R 이 X 를 부르면 `requests` 가 늘고(쉬는 중이 아님) note 는 받는 양 글. `now += 24h` 뒤 Q 가 부르면 `requests` 가 다시 늚.
  - "세 번 실패 → 10분 쉼" — 서버 `status = 404` 로 3번 실패(note 에 `HTTP 404`) → 4번째는 note `"여러 번 실패해서 10분 뒤에 다시 받습니다"` 이고 서버 `requests` 그대로, `now += 10분` 뒤에는 다시 요청함.
  - "내부망 막기" — `Packs(…, allowPrivate = false)` 로 127.0.0.1 팩 → failed, note 에 `"내부망·특수 주소"`, 서버 `requests == 0`. 그리고 `NetGuard.checkPackUrl` 직접: `file:///x`(allowPrivate true 여도) 던짐 · `http://8.8.8.8:22/` 던짐(포트) · `http://8.8.8.8/p.zip` 통과 · `http://localhost/`·`http://10.0.0.1/`·`http://[::1]/` 던짐.
  - "다시 켜도 디스크에서 ready" — 같은 폴더로 새 `Packs` → `state(url, hash)` 가 ready·글자 2, `fonts(id)` 있음, 서버 `requests` 그대로.
  - "정리: 7일 안 쓰고 안 쓰는 중이면 지움, 쓰는 중이면 남김, 합계 넘으면 오래된 것부터" — 두 팩의 `used` 수정 시각을 8일 전으로 → `prune(setOf(id1))` 뒤 id1 남고 id2 사라짐. `Packs(…, diskCap = 1)` 로 셋을 받고 `used` 를 1·2·3분 전으로 → `prune(setOf(가장 오래된 id))` 뒤 그것만 남고, 이어서 `prune(emptySet())` 뒤 그것도 사라짐.
- [ ] **Step 2: 실패 확인** — 컴파일 실패(`Packs` 없음).
- [ ] **Step 3: 구현** — `Packs.kt`·`NetGuard.checkPackUrl` (위 Interfaces 대로). `load` 에 넘기는 `PackNet` 은 `check` = `NetGuard.checkPackUrl(url, allowPrivate)` + 받는 양 확인, `received` = 회원 합계에 더하기. 한국 날짜는 `ZoneId.of("Asia/Seoul")`.
- [ ] **Step 4: 통과 확인** — `harness packweb` 엔진·팩 저장 묶음 전부 통과, 기존 `harness webapi` 137.
- [ ] **Step 5: 커밋** — `클라우드(3.5.0): 리소스팩 그림 글자 받기·저장 — 팩 id·회원별 하루 300MB·내부망 막기·고친 PNG·정리`

### Task 3: 클라우드 — 세션·설정·REST·SSE 에 연결

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Sessions.kt` (생성자, `onResourcePack`, `boxJson`, `deleteEntry`, 새 함수들)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt` (`ServersFile.packOff`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Http.kt` (`pack/…` 경로, `PUT servers/{id}` 의 `packGlyphs`)
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/CloudApp.kt` (`Packs` 만들기·켜기·끄기)
- Modify: `tools/test-server/server.js` (기본 `PACK_URL` = `http://127.0.0.1:9/pack.zip` — 클라우드 시험이 바깥 주소(example.com)로 받으러 가지 않게)
- Modify: `tools/corebuild/harness/src/main/kotlin/PackWebTests.kt` ("세션·REST" 묶음)

**Interfaces:**
- Consumes: Task 2 의 `Packs`.
- Produces:
  - `SessionManager(…, chatLogs: ChatLogs, private val packs: Packs? = null)` (마지막 인자, 없으면 그림 글자 없음 — nodeunit 그대로).
  - `ServersFile.packOff: LinkedHashSet<String>` — 그림 글자를 끈 서버 id (JSON 키 `packOff`, 읽을 때 `entries` 에 있는 id 만). `deleteEntry` 가 함께 지운다 (기간 끝 정리 `wipeServers` 도 이것을 거친다).
  - `fun packGlyphsOn(memberId: String, id: String): Boolean`, `fun setPackGlyphs(memberId: String, id: String, on: Boolean): Boolean`(없는 서버면 false), `fun packAllowed(memberId: String, packId: String): Boolean`(그림 글자를 켠 이 회원의 서버 가운데 `box.packs` 에 그 id 가 있음), `fun packsInUse(): Set<String>`(모든 회원의 `box.packs` id).
  - 세션 JSON(`boxJson`)에 `"packGlyphs": Boolean` 과 `"packs": [{id, url, hash, state, glyphs, fonts, note, report, gen}]` (box.packs 순서. 설정이 꺼져 있거나 `packs == null` 이면 `state: "off"`, `Packs` 가 모르면 `"loading"`). SSE `pack` = `{sid, packs}` (같은 목록 전체 — 예전 `{sid, url, hash}` 대신).
  - REST: `GET pack/{id}/fonts` → `fonts.json` (gzip 을 받으면 줄여서), `GET pack/{id}/img/{n}` → `image/png`. 둘 다 로그인·약관 동의, id `[0-9a-f]{40}`·n `[0-9]{1,5}`, `packAllowed` 가 아니거나 파일이 없으면 404 `not_found` `"그림 글자를 찾을 수 없습니다"`, `Cache-Control: private, max-age=31536000, immutable`. `PUT servers/{id}` 본문의 `packGlyphs`(불리언, 있을 때만)를 저장 뒤 `setPackGlyphs` 로.
  - 팩 소식의 흐름: `onResourcePack` 은 지금처럼 `box.packs`(http 로 시작, 8개까지)에 넣고, 그림 글자가 켜져 있고 `packs != null` 이면 `packs.request(회원, url, hash)`. 돌아온 상태나 done 이 오면 `pack` 소식을 보내고(done 은 그 실행(`box.gen`)이 그대로이고 그 url 이 아직 `box.packs` 에 있을 때만), SYSTEM 줄을 남긴다 — done 이면 늘, 바로 돌아온 ready·failed 는 이번 실행에서 처음 온 url 일 때만. 글(앱 그대로): ready·글자 > 0 `"리소스팩 그림 글자 N개를 불러왔습니다"`, ready·0 `"이 서버의 리소스팩에는 그림 글자가 없습니다"`, failed `"리소스팩 그림 글자를 불러오지 못했습니다: <note>"`.
  - 설정을 켜면 그 서버의 `box.packs` 를 다시 `request`, 끄면 `pack`·`entry` 소식만 (받는 중인 것은 끝나도 그 서버에는 줄을 남기지 않는다).
  - `CloudApp`: `val packs = Packs(File(config.dataDir.absoluteFile.parentFile, "pack-cache"), config.allowPrivateTargets)` → `SessionManager(…, chatLogs, packs)`, `start()` 에 `packs.start(sessions::packsInUse)`, `stop()` 끝에 `packs.close()`.

- [ ] **Step 1: 실패하는 시험** ("세션·REST" 묶음) — `localWorker=false`·`allowPrivateTargets=true` 로 켠 `CloudApp`(webapi 의 `launch` 와 같은 꾸림을 이 파일에 짧게) + `FakeRunner("wp")`, `CloudClient` 시험 로그인 두 회원 P·O(약관 동의), P 의 실시간 연결은 `CloudStream`. P 가 `PUT servers/p1`(주소 `mc.example.org`) → 시작 → `run.online()` → `run.events.onResourcePack(B.url, "h1")`(B = Task 1 의 tiny 서버). 항목:
  - "pack 소식: loading → ready(글자 2)" — `pack` 소식의 `packs[0]` 이 `id == Packs.id(B.url, "h1")`, 마지막 소식의 state `ready`·glyphs 2·gen > 0.
  - "SYSTEM 줄: 리소스팩 그림 글자 2개를 불러왔습니다" — `line` 소식에 그 글.
  - "hello 의 세션에 packs·packGlyphs" — 다시 붙은 hello 의 p1 세션 `packGlyphs == true`, `packs[0].state == "ready"`.
  - "표·그림 받기 + 오래 캐시" — Bearer 로 `GET /api/pack/<id>/fonts?g=<gen>` 200, JSON `images == [[16,8]]`, `Cache-Control` 에 `immutable`·`private`. `GET …/img/0` 200 `image/png`, PNG 서명.
  - "그 팩이 없는 회원·없는 그림·이상한 id 는 404" — O 의 같은 주소 404, P 의 `img/5` 404, `pack/xyz/fonts` 404.
  - "설정 끄기 → 소식 off, 표 404, 다시 받지 않음" — `PUT servers/p1 {…, packGlyphs:false}` → `pack` 소식 state `off`, P 의 `fonts` 404, 그 뒤 `onResourcePack(B2.url, "h2")` 해도 B2 `requests == 0`, 다시 hello 의 `packGlyphs == false`.
  - "설정 켜기 → 이미 받은 소식의 팩을 받음" — `packGlyphs:true` → B2 `requests > 0`, 그 팩도 ready 소식.
  - "서버를 지우면 packOff 도 지움" — 끈 채 `DELETE servers/p1` → 회원 서버 파일의 `packOff` 가 비었음.
  - "다시 켜도 그림 글자 끈 서버는 끈 채" — 다른 서버 p2 를 끄고 앱을 껐다 같은 폴더로 다시 켜면 hello 의 p2 `packGlyphs == false`.
- [ ] **Step 2: 실패 확인** — `harness packweb` 의 세션·REST 항목 실패(소식 모양이 `{sid,url,hash}`, `pack/…` 404, `packGlyphs` 없음).
- [ ] **Step 3: 구현** — 위 Interfaces 대로. `server.js` 의 기본 `PACK_URL` 도 바꾼다.
- [ ] **Step 4: 통과 확인** — `harness packweb` 전부, CI 11개 모드(`wire chatlimit sched linkcrypto linknet nodeunit members license webapi chatlog mapgrid`) 그대로. 시험 MC 서버를 다시 띄운 뒤(25570 stay·25572 walk — 새 기본 `PACK_URL`) `harness cloud` 54 그대로. (이제 stay 세션에 "리소스팩 그림 글자를 불러오지 못했습니다: …" SYSTEM 줄이 하나 생긴다 — 줄 수를 세는 기존 시험이 깨지면 그 줄을 빼고 세도록 시험만 고친다)
- [ ] **Step 5: 커밋** — `클라우드(3.5.0): 그림 글자를 세션에 — pack 소식·스냅샷의 팩 상태, 서버별 그림 글자 설정(packOff), 표·그림 REST`

### Task 4: 웹 — 그림 글자 규칙 (`glyphrules.js`, 브라우저 없이 시험)

**Files:**
- Create: `cloud/src/main/resources/web/glyphrules.js` (다른 모듈을 가져오지 않는 순수 함수)
- Create: `tools/test-server/cloud/glyphs-test.mjs` (CI 에는 없음, `complete-test.mjs` 와 같은 모양)

**Interfaces:**
- Produces (모두 export):
  - `DEFAULT_FONT = 'minecraft:default'`, `isPrivateUse(cp)` (U+E000~F8FF 또는 ≥ U+F0000)
  - `mergeTables(list)` — `list = [{id, gen, table}]`(서버 순서, `table` = `fonts.json`) → `set = {fonts: Map<글꼴, Map<cp, G>>, spaces: Map<글꼴, Map<cp, number>>, any: Map<cp, G>}`. 뒤의 팩이 같은 (글꼴, cp) 를 덮는다. `any` = 기본 글꼴 먼저, 그다음 다른 글꼴을 표 순서로 비어 있을 때만. `G = {pk, gen, img, col, row, cols, rows, h, asc, sw, sh}`(`sw·sh` = 그림 가로세로).
  - `glyphOf(set, font, cp)` = `set.fonts.get(font || DEFAULT_FONT)?.get(cp)`, 없고 개인 사용 영역이면 `set.any.get(cp)`. `textGlyph(set, font, cp)` = 앞쪽만. `advanceOf(set, font, cp)` = 빈칸 글자의 가로 이동 또는 `undefined`.
  - `heightEm(h)` = clamp(0.95·h/8, 0.4, 2.5)
  - `trimWidth(rgba, w, h)` — 오른쪽부터 알파가 모두 0 인 열을 뺀 폭 (모두 투명이면 0)
  - `isSolid(rgba, w, h)` — 알파 ≥ 128 인 화소가 w·h·0.75 이상
  - `tintRgba(rgba, color)` — 새 배열, 화소마다 R·G·B 를 `floor(c × tintC / 255)`, 알파 그대로
  - `backgroundMarks(spans, set, cellOf)` → `Set` of `"${조각 번호}:${0=t|1=g}:${UTF-16 위치}"`. 앱 `Glyphs.backgroundMarks`·`negativeAdvance`·`glyphAdvance` 그대로: `cellOf(G)` → `{w, h, solid}`(자른 크기) 또는 `null`(아직 모름 — 음수 높이 그림은 1×1 로, 폭은 0 으로 셈).
  - `describe(spans, set, cellOf, t)` → 앱 `Glyphs.describe` 와 같은 글 (줄마다 `#조각 U+XXXX 글꼴 #RRGGBB → …`, 80개까지, "뒤로 빈칸 N"·"그림 W×H hN [배경(뒤 빈칸), 긴 띠]"·"빈칸 +N"·"팩에 없음"·"그림 못 읽음", 조각 글자 `#n "앞 16자" 색`). `set` 이 없으면 `t('이 서버의 리소스팩 그림 글자를 아직 불러오지 않았습니다', "Resource pack glyphs for this server aren't loaded yet")`, 아무것도 없으면 `t('이 줄에는 그림 글자가 없습니다', 'No glyphs in this line')`. ("단색 띠" 표시는 옮기지 않는다 — 진단 전용.)

- [ ] **Step 1: 실패하는 시험** — `glyphs-test.mjs` (`node:assert`, 통과 수를 `RESULT glyphs N/N` 으로). 표 둘: T1 = 기본 글꼴 0xE001(img 0, col 0)·0xE002(col 1), 글꼴 `server:rank` 0xE100, spaces 기본 글꼴 0xE011 → −40·0xE012 → −1. T2 = 기본 글꼴 0xE001 을 다른 칸(col 1)으로. 항목:
  - 겹치기: `mergeTables([T1, T2])` 의 0xE001 은 T2 것(pk T2), 0xE002 는 T1 것.
  - `glyphOf(set, 'server:rank', 0xE001)` 은 any 로 찾음(개인 사용 영역), `glyphOf(set, 'server:rank', 0x41)` 없음, `textGlyph(set, 'server:rank', 0xE001)` 없음.
  - `heightEm(8) === 0.95`, `heightEm(1) === 0.4`, `heightEm(40) === 2.5`.
  - `trimWidth`: 4×2 에서 오른쪽 두 열 투명 → 2, 모두 투명 → 0. `isSolid`: 4×1 에 알파 255·255·255·0 → true(75%), 255·255·0·0 → false.
  - `tintRgba([255,200,0,255], 0xFFAA00)` → `[255,133,0,255]`.
  - 배경 띠: 조각 `[{g:''}]`, `cellOf` = 6×8 → `backgroundMarks` 에 `"0:1:0"`. `[{g:''}]`(4×8, −1) → 비어 있음. `cellOf` 가 null 이면 폭 0 이라 `[{g:''}]` 도 비어 있음.
  - 음수 높이 그림: 높이 −130 인 글자 0xE020(1×1) 앞의 그림 → 표시됨.
  - `describe`: `[{t:'', g:'', c: 0xFFAA00}]` 의 글에 `"U+E001 minecraft:default #FFAA00 → 그림 6×8 h8 [배경(뒤 빈칸)]"` 과 `"U+E011 minecraft:default #FFAA00 → 뒤로 빈칸 -40"` 이 있음.
- [ ] **Step 2: 실패 확인** — `node tools/test-server/cloud/glyphs-test.mjs` 가 모듈이 없어 실패.
- [ ] **Step 3: 구현** — `glyphrules.js`.
- [ ] **Step 4: 통과 확인** — `glyphs-test.mjs` 전부, `author-test.mjs` 29·`complete-test.mjs` 21 그대로.
- [ ] **Step 5: 커밋** — `웹(3.5.0): 그림 글자 규칙(glyphrules.js) — 겹치기·찾기·자르기·물들이기·배경 띠, 앱 Glyphs 와 같게`

### Task 5: 웹 — 그림 글자 그리기 (`glyphs.js`, 채팅·접속자·인벤토리·메뉴)

**Files:**
- Create: `cloud/src/main/resources/web/glyphs.js`
- Modify: `cloud/src/main/resources/web/chat.js` (`appendSpans` → `drawSpans`, `redrawChat`, 훅), `session.js` (팩 소식·스냅샷·다시 그리기), `style.css`
- Modify: `tools/test-server/server.js` (`pack` 장면에도 `stayChat`, 채팅 명령 `glyph` = 그림 글자 줄을 다시 보냄)
- Modify: `tools/test-server/cloud/web-test.js` (인자 4번째 `packPort` — 있을 때만 그림 글자 항목)

**Interfaces:**
- Consumes: Task 3 의 세션 `packs`·`packGlyphs`, SSE `pack`, `GET pack/{id}/fonts?g=`·`img/{n}?g=`. Task 4 의 `glyphrules.js` 전부.
- Produces (`glyphs.js`):
  - `export const glyphHooks = { keep: (fn) => fn(), changed: () => {} }` — `keep` = 칸 안의 내용을 바꾸는 동안 읽던 자리를 지키는 감싸개(chat.js 가 채움), `changed` = 고른 서버의 겹친 표가 바뀜(session.js 가 채움).
  - `export function setPacks(sid, packs)` — ready 인 팩의 표를 받아(`fetch`, 기본 캐시, id+gen 마다 한 번) 서버 순서로 겹친다. 그림 글자가 꺼져 있으면(모두 `off`) 표 없음. 고른 서버의 표가 바뀌면 `glyphHooks.changed()`.
  - `export function glyphSetOf(sid)` — 겹친 표 또는 `null`.
  - `export function drawSpans(parent, spans, clickable, spanEl)` — `<span class="spans">`(CSS `display: contents`)을 `parent` 에 붙이고 그 안에 조각마다 `spanEl(sp, clickable)` 로 만든 `<span>` 에 글자와 `<img class="glyph">` 를 넣는다. 고른 서버(`state.selected`)의 표가 없으면 예전과 같다(`t` 가 빈 조각은 건너뜀). 필요한 그림 파일이 아직 없으면 지금은 글자만 넣고(그리지 못한 개인 사용 영역 글자는 뺌) 그 감싸개를 기다리는 목록에 둔다 → 그림이 오면(또는 실패하면) `glyphHooks.keep` 안에서 그 감싸개들만 다시 그린다(떨어져 나간 감싸개는 버림).
  - `export function describeSpans(spans)` — `describe(spans, 고른 서버의 표, cellOf, t)`.
  - `export function glyphDiag()` → `{broken: [...그림 이름], missing: [...'글꼴 U+XXXX']}` (상태 칸용, 각 64개까지).
  - 그림 글자 하나: `G` 의 그림(`/api/pack/<pk>/img/<img>?g=<gen>`, `new Image()` → `decode()` → `willReadFrequently` canvas)에서 칸(`sw/cols × sh/rows`)을 잘라 `trimWidth`·`isSolid` 를 재고(칸마다 한 번), 물들인 결과를 data URL 로(칸·색마다 한 번) → `<img class="glyph">` 에 `style.height = heightEm(h)+'em'`, `style.width = (자른 폭 / 칸 높이 × heightEm)+'em'`. 한도(앱 그대로): 풀어 둔 그림 합계 64MB(가로×세로×4, 오래 안 쓴 것부터 버림), 만든 글자 합계 24MB(자른 폭×칸 높이×4), 칸 2048×2048 화소 넘으면 안 그림. 동시에 받는 그림 4개.
  - `chat.js`: `appendSpans(parent, spans, clickable)` = `drawSpans(parent, spans, clickable, spanEl)` (지금의 조각 만들기를 `spanEl` 로 뺌 — 색은 `readable(c)`, 굵게·기울임·`title`·누르기 그대로, 물들이기는 가공하지 않은 `c`). `export function redrawChat()` — 그려 둔 서버의 줄을 모두 다시 그리되, 맨 아래였으면 맨 아래로, 아니면 칸 맨 위에 걸친 줄의 **자료**(`lineOf`)와 그 줄의 칸 위 거리를 기억했다가 새로 그린 같은 자료의 줄을 같은 거리에 둔다(숨어 있으면 `reading` 을 새 줄로). `glyphHooks.keep = (fn) => { remember(); fn(); restore(); }` (줄 칸은 그대로라 칸 기준 `reading` 이 맞다).
  - `session.js`: hello·`entry` 의 세션에서 `s.packs = snap.packs || []`, `s.packGlyphs = snap.packGlyphs !== false`, `setPacks(sid, s.packs)`. `on('pack', d => { s.packs = d.packs; setPacks(d.sid, d.packs); 상태 칸이 보이면 renderStatus(); })`. `glyphHooks.changed = () => { redrawChat(); 접속자·인벤토리·상태 칸이 보이면 다시 그림 }`.

- [ ] **Step 1: 실패하는 시험** — `web-test.js` 에 `PACK_PORT = process.argv[4]` 가 있을 때의 항목(시험 MC 서버 `PACK_URL=http://127.0.0.1:25580/pack.zip node server.js 1.21.4 25574 pack` + `node pack/serve.js 25580 pack/pack.zip`, 팩은 `cd tools/test-server/pack && python make.py`):
  - "그림 글자: 채팅 줄에 그림 3개(U+E001·鱗·U+E100)" — 서버 "그림 글자"(127.0.0.1:25574) 추가·시작 → "철수" 가 든 줄의 `img.glyph` 3개, 자연 크기 6×8·4×8·19×10, 높이 0.95em·0.95em·1.1875em(계산한 px 로 비교), 鱗 자리에 글자 `鱗` 이 남지 않음.
  - "그림 글자: 금색으로 물듦" — 세 번째 그림을 canvas 로 읽은 가운데 화소가 (255,133,0).
  - "그림 글자: 새로고침 뒤에도(표·그림을 캐시에서) 그림 3개" — `page.reload()` 뒤 같은 줄의 `img.glyph` 3개, 브라우저 오류 없음.
  - "그림 글자: 그림 파일이 늦게 와도 줄이 다시 그려짐" — `page.route('**/api/pack/*/img/*', r => setTimeout(() => r.continue(), 1500))` 로 늦추고 새로고침 → 처음엔 그림 0개, 2.5초 안에 3개.
  - "그림 글자: 위로 올려 읽는 중 그림이 생기거나 사라져도 읽던 줄 제자리" — 채팅으로 `glyph`·`flood 20` 을 번갈아(그림 글자 줄 4개 사이에 20줄씩) 보낸 뒤, 그림 파일을 1.5초 늦추고 새로고침 → 그림이 오기 전에 칸을 가운데쯤으로 올려 둠 → 그림이 다 온 뒤 칸 맨 위에 걸친 줄의 칸 위 거리가 3px 안으로 같음. 이어서 `PUT servers/{id}`(같은 설정 + `packGlyphs: false`, 시험의 `call`) → 그림이 사라진 뒤에도 같음, `true` 로 되돌려 그림이 돌아온 뒤에도 같음.
  - "그림 글자 꺼진 서버(stay)는 예전처럼 글자만" — 25570 서버의 줄에 `img.glyph` 0개.
- [ ] **Step 2: 실패 확인** — `webrun.sh` 의 web 이 위 항목에서 실패(그림 0개).
- [ ] **Step 3: 구현** — `glyphs.js`·chat.js·session.js·style.css(`.spans { display: contents }`, `img.glyph { image-rendering: pixelated; vertical-align: baseline }`)·server.js.
- [ ] **Step 4: 통과 확인** — `web-test.js` 전부(예전 98 + 새 항목), `web-touch-test.js` 60 그대로, `glyphs-test.mjs` 그대로.
- [ ] **Step 5: 커밋** — `웹(3.5.0): 그림 글자 그리기 — 채팅·접속자·인벤토리·메뉴, 늦게 온 그림은 그 줄만 다시, 읽던 자리 그대로`

### Task 6: 웹 — 줄 메뉴 "그림 글자 정보"·상태 칸 팩 상태·서버 설정 켜고 끄기

**Files:**
- Modify: `cloud/src/main/resources/web/linemenu.js`, `session.js`(`renderStatus`·서버 설정 창), `style.css`
- Modify: `tools/test-server/cloud/web-test.js`, `web-touch-test.js`

**Interfaces:**
- Consumes: Task 5 의 `describeSpans`·`glyphDiag`, 세션 `packs`·`packGlyphs`, `PUT servers/{id}` 의 `packGlyphs`.
- Produces:
  - 줄 메뉴(모든 줄): 마지막에 `t('그림 글자 정보', 'Glyph info')` → 창: 제목 같음, `<pre class="glyph-info">` 에 `describeSpans(d.spans)`, [복사](`copyText`)·[닫기].
  - 상태 칸 끝에 "리소스팩 그림 글자" 묶음 — 앱 `StatusPanel.showPacks` 그대로 옮김(뒤에 있어 내린 것(deferred) 빼고): 팩이 없으면 `t('서버가 리소스팩을 보내지 않았습니다', 'The server did not send a resource pack')` + `t('리소스팩이 없는 서버는 칭호가 글자 그대로 보입니다', 'Without a resource pack, titles are shown as plain text')`. 있으면 첫 줄 = 모두 off `꺼져 있음 (서버 설정에서 켤 수 있습니다)` / 받는 중 `받는 중…` / 합계 > 0 `그림 글자 N개 사용 중` / 실패 있음 `불러오지 못함` / 그 밖 `리소스팩에 그림 글자가 없습니다` (영어는 앱의 영어). 둘째 = `glyphDiag()` 의 `읽지 못한 그림 N개: …`·`팩에 없는 글자 N개: …`(앞 3·4개) + 팩마다 `• 상태\n  주소`(상태 = `꺼짐`/`실패: note`/`받는 중`/`글자 N개 · 글꼴 M개` + report 의 `받는 데 …` 줄), 글자가 0개이거나 없는 글자가 있으면 `[팩 안 모습]` + report.
  - 서버 설정 창: `check(t('리소스팩 그림 글자(칭호·아이콘) 표시', 'Show resource pack glyphs (titles, icons)'), s ? s.packGlyphs !== false : true)` → 저장 본문에 `packGlyphs`.
- [ ] **Step 1: 실패하는 시험** — `web-test.js`: "줄 메뉴: 그림 글자 정보 — U+E001·U+E100 줄과 복사"(그림 글자 줄 오른쪽 클릭 → 항목 → 창의 글에 `U+E001` 과 `server:rank`, [복사] 뒤 클립보드에 같은 글), "상태 칸: 그림 글자 3개 사용 중 + 팩 주소"(`127.0.0.1:25580/pack.zip`), "서버 설정: 그림 글자 끄기 → 채팅의 그림이 사라지고 상태 칸 꺼져 있음, 다시 켜면 돌아옴", "stay 서버 상태 칸: 실패 글(127.0.0.1:9)". `web-touch-test.js`: "폰: 그림 글자 정보 창이 화면 안" (길게 누르기 → 항목 → 창이 화면 안).
- [ ] **Step 2: 실패 확인** — 해당 항목 실패.
- [ ] **Step 3: 구현** — 위대로. `pre.glyph-info` 는 줄바꿈 유지·가로 스크롤·최대 높이 60vh.
- [ ] **Step 4: 통과 확인** — `web-test.js`·`web-touch-test.js` 전부.
- [ ] **Step 5: 커밋** — `웹(3.5.0): 줄 메뉴 그림 글자 정보·상태 칸 팩 상태·서버 설정의 그림 글자 켜고 끄기`

### Task 7: `harness cloud` 칭호 그림 항목·문서·버전 3.5.0·전체 확인

**Files:**
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (`cloudTest` 의 6번째 인자 `packPort`)
- Modify: `cloud/version.properties` (`3.5.0`), `docs/CLOUD.md`(8번 표에 "칭호 그림" 줄, 12번 파일 목록에 `pack-cache/`, 백업 안내에 "pack-cache 는 백업하지 않음(다시 받음)"), `CLAUDE.md`(3.5.0 항목·하네스 모드 `packweb`·CI 목록), 설계 `2026-12-05-web-version-design.md` 5단계에 계획·결정 문서 줄, 결정 문서 `docs/superpowers/plans/2026-12-09-web-phase5-glyphs-decisions.md` 만들기

**Interfaces:**
- Consumes: Task 1~6 전부.
- [ ] **Step 1: 실패하는 시험** — `cloudTest(…, packPort)` 끝에 (있을 때만): 서버 "팩" 추가·시작 → `pack` 소식이 ready·glyphs 3 · 표에 기본 글꼴 0xE001·0x9C57 와 `server:rank` 0xE100 · Bearer 로 받은 `img/0` 이 PNG · SYSTEM 줄 `리소스팩 그림 글자 3개를 불러왔습니다`.
- [ ] **Step 2: 실패 확인 → 구현 → 통과** — `harness cloud http://127.0.0.1:18787 25570 25571 25572 25573 25574` 가 예전 54 + 새 항목.
- [ ] **Step 3: 문서·버전** — 위 파일들. 서버를 켜면 `v3.5.0` 이 찍히는지.
- [ ] **Step 4: 전체 확인** — CI 11개 + `packweb`, `author`·`complete`·`glyphs` (node), `webrun.sh all`(web·touch·admin·login), `cloud`, `cloudnode` 36, `packlimits`·`hardening`·`spaces`(엔진 그대로).
- [ ] **Step 5: 커밋** — `클라우드 3.5.0: 칭호 그림 — harness cloud 항목, 문서·버전, 결정 문서`
