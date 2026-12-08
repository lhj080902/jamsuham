# 웹 4단계 지도·웨이포인트 (cloud 3.4.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 웹의 오른쪽 칸 맨 위(좁은 화면은 [지도] 탭)에 앱의 지도 탭과 같은 도트 지도(내 위치·방향, 주변 플레이어, 손이 닿는 문, 웨이포인트)를 그리고, 웨이포인트를 회원·서버별로 서버에 저장한다.

**Architecture:** 실행기(내장 또는 접속용 서버)가 엔진 월드로 위에서 본 색 격자를 만든다(앱 `MapPanel.build`·`shade` 와 같은 계산). 격자는 자리·반경·월드 버전으로 만든 `key` 와 함께 캐시한다. 화면은 지도가 보이는 동안 1초마다 `POST servers/{id}/map {r, k}` 로 묻는다. 본 서버는 `key` 가 같으면 격자를 빼고 위치·주변 플레이어·문만 돌려준다(접속용 서버면 link `map`/`mapR`). 웨이포인트는 `ServersFile` 에 저장하고, REST·SSE `waypoints`·세션 스냅샷으로 화면에 준다.

**Tech Stack:** Kotlin/JVM (`com.sun.net.httpserver`, Gson, netty link), 빌드 도구 없는 ES 모듈 웹(canvas), harness(Kotlin)·Playwright 시험.

**Spec:** `docs/superpowers/specs/2026-12-05-web-version-design.md` — 7절 "4단계 — 지도·웨이포인트 (v3.4.0)", 6.6(지도는 실제 블록 색의 도트·칸 크기 2~16px·오른쪽 칸 맨 위), 6.8(시험), 부록 A "지도 계산"·"웨이포인트".

## Global Constraints

- 하지 않는 것 (1단계부터): 계정마다 IP 바꾸기, `maxAccountsPerTarget`(전체 합계)을 회원·노드별로 나누기, `data/` 를 암호화 없이 내보내기, 토큰·인증 코드·PKCE 값·비밀값을 로그에 찍기, 앱(`app/`)·엔진(`core/`) 동작 바꾸기.
- `Wire.API` 는 1 그대로, `CloudEntry` 그대로. **`LinkCrypto.LINK_VERSION` 2 → 3** (새 link 메시지 `map`/`mapR` — 접속용 서버도 같은 버전이어야 붙는다).
- 서버가 만드는 글은 한국어만. 웹 글은 `t('한국어', 'English')`. 웹 화면에는 그림 글자(이모지)를 쓰지 않는다 (3.3.0 결정).
- 지도 계산은 부록 A 그대로: 내 칸 위 발+2~발+24 에 색 있는 블록이 있으면 실내 → 발+2 부터, 아니면 발+24 부터 발−40 까지 내려가며 첫 블록(`World.stateAt`, −1 = 청크 없음에서 멈춤)의 `BlockColors.of` 색. 그늘: dy≥0 이면 ×1.3, 아니면 max(0.4, 1−0.07·(−1−dy)). 반경 4~160칸(+2). 내 화살표는 yaw 로 (−sin, cos).
- 지도는 1블록 = 1칸 도트(`imageSmoothingEnabled = false`), 칸 크기 2~16px(기본 6, 2씩), 지도 칸을 키우면 범위가 늘어난다.
- 다른 플레이어는 내 발 높이 ±5칸 안만(앱 v2.5.1). 웨이포인트는 이름 30자까지, 색 8가지(앱 `MapPanel.COLORS`: `#FF5252 #FFA726 #FFEB3B #66BB6A #26C6DA #42A5F5 #AB47BC #EC407A`), 같은 월드(또는 월드를 비운 것)만 그리고, 화면 밖이면 가장자리에 "이름 Nm".
- 지도 요청은 지도가 보일 때만, 창 하나에서 1초에 한 번까지, 한 번에 하나(앞 요청이 끝나기 전에는 새로 보내지 않음).
- 릴리스는 하지 않는다 (3.6.0 에서 한 번 — 사용자 결정). 버전은 `jamsucloud.version=3.4.0`.
- 개인정보처리방침 2판은 아직 공개 전이라 웨이포인트를 2판 글에 더하고 `TERMS_VERSION` 은 2 그대로 둔다.

## Review Focus

1. 블록이 자주 바뀌는 바쁜 서버에서 가만히 서 있을 때 → 같은 실행의 격자는 1초에 한 번까지만 다시 만들고, 창이 여럿이어도 캐시를 같이 쓴다 (Task 1 시험 `MapCache`).
2. 텔레포트·리스폰·차원 이동 → 새 자리의 격자로 바뀌고, 다른 월드의 옛 격자를 새 위치 밑에 그리지 않으며, 다른 월드의 웨이포인트는 숨는다 (Task 1 시험: 다른 World 면 key 가 다름. Task 4 시험: 격자의 월드가 지금 월드와 다르면 그리지 않음).
3. 아주 큰 지도 칸(4K 모니터·2px)과 아주 작은 칸 → 반경은 서버에서 4~162 로 자르고 응답은 gzip 으로 보낸다 (Task 2 시험: r=10000 → 162, r=0 → 4, `Accept-Encoding: gzip` → `Content-Encoding: gzip`).
4. 접속용 서버가 느리거나 답이 없음 → 3초 뒤 `error: "no_answer"`, 화면은 마지막 지도를 두고 안내를 띄우며 요청을 겹쳐 보내지 않는다 (Task 2 시험: 답하지 않는 가짜 실행기. Task 4 시험: 응답을 2.5초 늦춰도 동시에 나간 지도 요청은 하나).
5. 웨이포인트 입력: 빈 이름·31자 넘는 이름·좌표 범위 밖·숫자가 아닌 값·100개 한도, 두 창에서 동시에 고침 → 분명한 거절 이유, 마지막 저장이 이기고 두 창 모두 SSE 로 같아진다 (Task 3 시험).

---

### Task 1: 위에서 본 격자·지도 응답 모양·캐시 (`MapView.kt`, 서버 없이 시험)

**Files:**
- Create: `cloud/src/main/kotlin/kr/jamsuham/cloud/MapView.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/MapTests.kt` (모드 `mapgrid`)
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (모드 등록), `.github/workflows/cloud.yml` (CI 모드 목록에 `mapgrid`)

**Interfaces:**
- Consumes: 엔진 `World`(`stateAt`, `version`, `players`), `BlockColors.of`. 시험은 `MoveTests.kt` 의 `flatWorld()`(청크 (0,0), y −64~63 돌 = 상태 1)와 `World.setBlock`.
- Produces:
  - `class MapGrid(val x0: Int, val z0: Int, val size: Int, val feet: Int, val world: String, val cells: ByteArray)` — 칸마다 4바이트 `r, g, b, dy`(dy = 찾은 블록 높이 − feet, 빈칸이면 `TopView.NONE` = −128, 색 바이트는 0). 줄은 북→남(z 증가), 칸은 서→동(x 증가). `cells.size == size*size*4`.
  - `class MapPlayer(val uuid: String, val x: Double, val z: Double)`.
  - `class MapView(val key: String, val x: Double, val y: Double, val z: Double, val yaw: Float, val world: String, val players: List<MapPlayer>, val doorX: Int?, val doorZ: Int?, val grid: MapGrid?)`.
    - `fun json(): JsonObject` → `{"key","x","y","z","yaw","world","players":[{"u","x","z"}],"door":{"x","z"}(없으면 빠짐),"grid":{"x0","z0","size","feet","world","cells":base64}(없으면 빠짐)}`. 플레이어 좌표는 소수 1자리.
    - `companion fun parse(o: JsonObject): MapView?` — size 1~325, cells 길이 = size²·4, players 500명까지가 아니면 null.
  - `object TopView`: `const val MIN_RADIUS = 4`, `const val MAX_RADIUS = 162`, `const val NONE: Byte = -128`, `fun shade(argb: Int, dy: Int): Int`(0xRRGGBB), `fun grid(world: World, bx0: Int, bz0: Int, feet: Int, radius: Int, worldName: String): MapGrid`.
  - `class MapCache` (실행 하나에 하나): `val builds: Int`(만든 횟수 — 시험이 읽음), `fun get(world: World, worldName: String, bx0: Int, bz0: Int, feet: Int, radius: Int, nowMs: Long): Pair<String, MapGrid>`.
    - key = `"${System.identityHashCode(world)}:${world.version}:$worldName:$bx0:$bz0:$feet:$radius"`.
    - 같은 World·월드 이름·자리·발 높이·반경에서 버전만 바뀌었으면 마지막으로 만든 지 1000ms 안에는 캐시(옛 key)를 그대로 준다. 그 밖에 key 가 다르면 새로 만든다.

- [ ] **Step 1: 실패하는 시험** — `MapTests.kt` 의 `mapGridTest()`, 모드 `mapgrid`. 돌 색 `S = BlockColors.of(1)`, `px(g, x, z)` = 그 칸의 (rgb, dy). 항목:
  - "땅: 돌 색 그대로(dy −1)" — `TopView.grid(flatWorld(), 8, 8, 64, 4, "w")` 의 size 9, x0 4, z0 4, 가운데 칸 rgb == `S and 0xFFFFFF`, dy == −1.
  - "발 높이의 벽은 ×1.3" — (9, 64, 8) 에 돌 → 그 칸 dy 0, rgb == `TopView.shade(S, 0)`, 각 성분 == min(255, (c·1.3).toInt()).
  - "구덩이는 어둡게, 0.4 아래로는 안 내려감" — (10, 63..54, 8) 을 공기(0)로 → 그 칸 dy −11, 색 = 성분마다 `(c * max(0.4f, 1f - 0.07f * 10)).toInt()`. (11, 63..−64?) 대신 (11, 63..20, 8) 을 공기로 → 발−40(=24) 까지 블록이 없으면 빈칸(dy NONE).
  - "실내: 머리 위(가운데 칸 발+2~+24)에 블록이 있으면 지붕을 건너뜀" — (8, 70, 8) 에 돌 → 모든 칸이 발+2 부터 봄 → (8,8) 칸은 땅(dy −1). 
  - "실외: 높은 블록도 보임" — 가운데 위는 비우고 (6, 80, 6) 에 돌 → 그 칸 dy 16.
  - "불러온 청크 밖은 빈칸" — `TopView.grid(flatWorld(), 1, 1, 64, 4, "w")` 의 (−2, −2) 칸 dy NONE, 색 0.
  - "JSON 왕복" — 위 격자로 `MapView(…, players = listOf(MapPlayer(uuid, 1.26, -2.0)), doorX = 10, doorZ = -6, grid)` → `parse(json())` 의 key·world·size·cells 같음, 플레이어 x == 1.3, door 같음. grid 가 null 이면 json 에 `grid` 없음. cells 길이가 틀리면 parse null.
  - "캐시: 같은 자리에서 버전만 바뀌면 1초 안에는 다시 만들지 않음" — `MapCache.get(..., now=1000)` → builds 1, `setBlock` 뒤 `get(..., now=1500)` → builds 1·같은 key, `get(..., now=2100)` → builds 2·key 다름.
  - "캐시: 자리가 바뀌면 바로 다시 만듦" — 같은 now 에서 bx0+1 → builds 하나 늚.
  - "캐시: 다른 World·다른 월드 이름이면 key 가 다름" — `flatWorld()` 둘, 같은 World 에 이름만 다르게.
- [ ] **Step 2: 실행해서 실패 확인** — `./gradlew -q -p tools/corebuild :harness:installDist` → 컴파일 오류(`TopView` 없음). Expected: 빌드 실패 또는 `mapgrid` 모드 없음.
- [ ] **Step 3: 구현** — `MapView.kt`. `grid` 는 앱 `MapPanel.build`(실내 판단·시작 높이·발−40·−1 에서 멈춤)와 `shade` 를 그대로 옮긴다. base64 는 `java.util.Base64`.
- [ ] **Step 4: 실행해서 통과 확인** — `HARNESS_TMP=… harness mapgrid`. Expected: `RESULT mapgrid n/n`. CI 목록(`cloud.yml`)에 `mapgrid` 를 넣고, 나머지 CI 모드도 그대로 통과.
- [ ] **Step 5: 커밋** — `클라우드(3.4.0): 위에서 본 지도 격자(앱 MapPanel 과 같은 계산)·지도 응답 모양·1초 캐시`

### Task 2: 실행기·link·본 서버·REST 로 지도 보내기

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/Runner.kt` (`RunHandle.mapView`, `LocalHandle`), `link/MasterLink.kt`, `link/Worker.kt`, `link/LinkCrypto.kt`(`LINK_VERSION = 3`), `Sessions.kt`(`map`), `Http.kt`(경로·gzip·`routeForLog` 낱말 `map`)
- Test: `CloudNodeUnitTest.kt`(`FakeRunner`·link), `WebApiTest.kt`, `Harness.kt` 의 `cloud` 모드

**Interfaces:**
- Consumes: Task 1 의 `MapView`·`MapCache`·`TopView`.
- Produces:
  - `RunHandle.fun mapView(radius: Int, known: String?, callback: (MapView?) -> Unit): Boolean` — 답은 한 번. null = 보여 줄 것이 없음(연결 없음·`canWalk` 아님 = 발밑 지형을 아직 못 받음). false = 물을 수 없음(연결 없음, 만드는 줄이 가득).
  - `LocalHandle`: 실행기 전체에 하나인 스레드(`jamsu-map`, 데몬, 대기 줄 64개 — 가득이면 `mapView` 가 false)에서 `MapCache.get` → `MapView`(위치·`currentYaw`·`worldName`·`world.players` 중 |y−내 y|≤5 를 200명까지·`doorTarget()` 의 x, z, grid 는 key == known 이면 null).
  - link: 본 서버 → 접속용 서버 `{"t":"map","run","rid","r","k"}`, 답 `{"t":"mapR","rid","v":MapView.json()}`(`v` 없음 = null). `RemoteRunner` 는 답 없는 10초 넘은 요청을 치운다(문·추천과 같음).
  - `SessionManager.fun map(memberId: String, id: String, radius: Int, known: String?): MapReply` — `sealed class MapReply { object NotFound; object NoView; object NoAnswer; class View(val view: MapView) }`. 반경은 `TopView.MIN_RADIUS..MAX_RADIUS` 로 자르고, 접속 중(ONLINE)이 아니거나 콜백이 null 이면 NoView, `mapView` 가 false 면 바로 NoAnswer, 3초 안에 답이 없어도 NoAnswer.
  - `POST servers/{id}/map {r, k}` → `{"ok":true,"view":{…view.json()}}` / `{"ok":true,"view":null}` / `{"ok":true,"error":"no_answer"}` / 404 `not_found`. `limit("map:$memberId", 300, 60)`. 요청에 `Accept-Encoding` 이 gzip 을 담으면 본문을 gzip 으로(`Content-Encoding: gzip`, `Vary: Accept-Encoding`).

- [ ] **Step 1: 실패하는 시험**
  - `nodeunit`: `FakeRunner` 핸들에 `mapView`(기록: 받은 r·k, 정해 둔 답 `mapAnswer`, `mapSilent` 면 답하지 않음). 항목 "지도: 본 서버가 반경을 4~162 로 잘라 실행기에 물음"(r 10000 → 162, 0 → 4), "지도: 접속용 서버의 답(mapR)을 본 서버가 받아 넘김"(가짜 접속용 서버가 `mapR` 에 격자 3×3 을 실어 답 → `sessions.map` 이 `View`, size 3), "지도: 접속용 서버(Worker)가 map 을 받으면 실행기에 묻고 mapR 로 답함"(진짜 `Worker` + 가짜 본 서버, 가짜 핸들의 답 key `"k1"` 이 돌아옴), "지도: 답이 없으면 3초 뒤 NoAnswer".
  - `webapi`: "지도: 없는 서버 404, 접속 전 view=null", "지도: gzip 으로 받기"(가짜 실행기로 접속 상태를 만든 뒤 `Accept-Encoding: gzip` → 헤더 `Content-Encoding: gzip`, 풀면 `view.grid.size`).
  - `cloud` 모드(walk 장면, 위치 10.5, 64, −3.5, 청크 x·z −2~2 = 블록 −32~47): "지도: walk 장면 → 격자 size 2r+1, 가운데 칸 돌 색·dy −1, 청크 밖 칸은 빈칸"(r 40 이면 x −30 칸은 돌, r 60 이면 x −50 칸은 빈칸), "지도: 같은 k 로 다시 물으면 grid 없음".
  - `cloudnode`(접속용 서버에서 도는 walk 잠수 h3, 하네스가 같은 인증으로 직접 요청): "원격 지도: 접속용 서버의 잠수도 격자를 돌려줌"(r 20 → size 41, 가운데 칸 dy −1).
- [ ] **Step 2: 실행해서 실패 확인** — 컴파일 오류(`mapView` 없음) 또는 새 항목 실패.
- [ ] **Step 3: 구현** — 위 Interfaces 대로. `LINK_VERSION` 3. `routeForLog` 의 아는 낱말에 `map`.
- [ ] **Step 4: 통과 확인** — CI 모드 전부(`wire chatlimit sched linkcrypto linknet nodeunit members license webapi chatlog mapgrid`), `harness cloud http://127.0.0.1:18787 25570 25571 25572 25573`, `harness cloudnode <jamsu-cloud 설치 폴더> 25570 25572`. Expected: 모두 n/n.
- [ ] **Step 5: 커밋** — `클라우드(3.4.0): 지도 요청 — 실행기·접속용 서버(link 3)·POST servers/{id}/map(gzip, 반경 4~162, 3초)`

### Task 3: 웨이포인트 저장·REST·SSE·스냅샷

**Files:**
- Modify: `cloud/src/main/kotlin/kr/jamsuham/cloud/DataStore.kt`, `Sessions.kt`, `Http.kt`(`routeForLog` 낱말 `waypoints`)
- Test: `WebApiTest.kt`

**Interfaces:**
- Produces:
  - `data class WaypointRec(val id: String, val name: String, val world: String, val x: Int, val y: Int, val z: Int, val color: Int)` (color = 0xRRGGBB), `ServersFile.waypoints: HashMap<String, ArrayList<WaypointRec>>`(서버 id → 목록), `const val MAX_WAYPOINTS_PER_SERVER = 100`. 서버 파일에 `"waypoints": {"<서버 id>": [{id,name,world,x,y,z,color}]}` — 읽을 때 같은 검사·한도, 없는 서버의 것은 버림.
  - 검사: 이름은 제어 글자를 빼고 앞뒤 공백을 지운 뒤 비면 `bad_name`, 30자로 자름. world 는 비어도 됨(앱의 "월드 미지정" — 어느 월드에서나 보임), 64자까지(제어 글자 뺌). x·z 는 −30,000,000~30,000,000, y 는 −2048~2048, color 는 0~0xFFFFFF — 아니면 `bad_request`.
  - `GET servers/{id}/waypoints` → `{waypoints:[…]}`. `POST servers/{id}/waypoints {id?, name, world, x, y, z, color}` → 만들기(id 없음, 서버가 12자 id) 또는 고치기 → `{waypoints}`. 오류는 400 `bad_name`·`bad_request`, 409 `limit`, 404 `not_found`(서버, 또는 고칠 id 가 없음). `POST servers/{id}/waypoints/remove {id}` → `{waypoints}`(없는 id 여도 그대로 목록). `limit("wp:$memberId", 120, 60)`.
  - 바뀔 때마다 SSE `waypoints {sid, waypoints}`. `boxJson` 에 `"waypoints"`. 서버를 지우면(서버 삭제·기간 끝 7일 정리 `wipeServers`) 그 서버의 웨이포인트도 지움(버리기 잠금 `locks` 와 같은 길 — 저장할 때도 남은 서버 id 의 것만). 탈퇴는 파일과 함께.
- [ ] **Step 1: 실패하는 시험** — `webapi`: "웨이포인트: 만들기·고치기·지우기와 SSE"(만들면 목록 1개·id 12자·SSE `waypoints`, 같은 id 로 이름·색 고침, 지우면 빈 목록), "웨이포인트: 스냅샷(hello)과 파일에 남음"(새 `DataStore` 로 읽어도 같음), "웨이포인트: 빈 이름 bad_name, 31자는 30자로, 빈 월드는 받음, 좌표 범위 밖·숫자 아님 bad_request", "웨이포인트: 101번째는 409 limit", "웨이포인트: 없는 id 고치기 404, 없는 서버 404", "웨이포인트: 서버를 지우면 함께 지움". `license`: "기간 끝: 7일 뒤 웨이포인트도 지움".
- [ ] **Step 2: 실패 확인** — `harness webapi`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현**.
- [ ] **Step 4: 통과 확인** — CI 모드 전부. Expected: n/n.
- [ ] **Step 5: 커밋** — `클라우드(3.4.0): 웨이포인트 — 회원·서버별 저장(100개·이름 30자), REST·SSE·스냅샷, 서버를 지우면 함께`

### Task 4: 웹 지도 (`map.js`)

**Files:**
- Create: `cloud/src/main/resources/web/map.js`
- Modify: `index.html`(`#p-move` 맨 위에 지도, 좁은 화면 탭 글자 `지도|Map` — `data-tab="move"` 는 그대로), `style.css`, `layout.js`(`DEF.map` 330 → 420 — 넓은 화면 터치 방식(가로 태블릿)에서 조이스틱 위에 지도 자리가 남게. 한도 계산은 그대로라 작은 창에서는 `mapMax` 로 줄어듦), `session.js`(스냅샷의 `waypoints`, `pos` 소식 때 지도 다시 그리기), `move.js`(`renderMove` 가 `renderMap` 부름), `main.js`(`wireMap`)
- Test: `tools/test-server/cloud/web-test.js`, `web-touch-test.js`

**Interfaces:**
- Consumes: Task 2 의 `POST servers/{id}/map`, Task 3 의 `s.waypoints`, 세션의 `s.pos`·`s.players`·`s.door`.
- Produces: `export function wireMap()`, `export function renderMap()`, `export function mapCellAt(clientX, clientY): {x, y, z} | null`(Task 5 가 지도를 누를 때 씀 — y = 그 칸 격자의 feet+dy+1, 빈칸·격자 밖이면 내 발 높이 floor), `export function mapPointOf(wp): {x, y, inside}`(Task 5 가 가까운 웨이포인트를 찾을 때 씀 — 가장자리로 옮기기 전의 화면 자리), `export function wpVisible(wp, world): boolean`(앱과 같음: 웨이포인트 월드와 지금 월드가 둘 다 비어 있지 않고 다르면 false).
- 화면 (값은 앱 `MapPanel.onDraw` 의 dp 를 CSS px 로):
  - `#p-move` 를 위아래로: `.map-box`(`flex: 1 1 0; min-height: 0` — 지도는 남는 자리만 쓰고 조이스틱·버튼을 아래로 밀어내지 않는다, `position: relative`) 안에 `<canvas id="map">`(CSS 크기 × `devicePixelRatio` 로 그림)·오른쪽 위 `[−]` `#map-out`·`[+]` `#map-in`·오른쪽 아래 `[웨이포인트]` `#btn-wps`·가운데 안내 `#map-msg`. 그 아래 기존 `#pos`(뒤에 " · 주변 N명")·조이스틱 줄(터치)·웅크리기/문·키 안내. `#p-move` 의 gap 은 지도와 함께 8px.
  - 그리기 순서(앱과 같음): 바탕(어두우면 `#101720`, 밝으면 `#E9EEF4`) → 격자(칸 크기 배율, `imageSmoothingEnabled = false`. **격자의 world 가 지금 월드와 다르면 그리지 않음**) → 문 테두리(강조색 2px) → 웨이포인트(`wpVisible` 인 것만. 안쪽이면 7px 마름모 + 이름, 가장자리 14px 밖이면 중심에서 그 방향의 가장자리에 5px 마름모 + "이름 Nm"(N = 가로 거리 정수). 흰 테두리 2px, 글자는 위(위가 모자라면 아래), 가로는 40px~너비−40px 로 자름) → 다른 플레이어(`#4DABF7` 점 반지름 5px·흰 테두리, 화면에서 20px 넘게 벗어나면 안 그림, 이름은 `s.players` 의 uuid 로 — 모르면 점만) → 나(강조색 화살표·검은 테두리, yaw 로 (−sin, cos), 크기 9px) → 왼쪽 위 카드 색 둥근 칸에 "N ↑".
  - 위치는 `s.pos`(SSE, 움직이는 동안 0.25초)를 쓰고 없으면 지도 답의 위치, 방향은 지도 답의 yaw.
  - 칸 크기 `localStorage['jamsu_map_cell']`(2~16, 2씩, 기본 6), `[+]`·`[−]`·지도 위 휠(페이지는 스크롤하지 않음). 반경 = clamp(ceil(max(w, h)/2/칸), 4, 160) + 2.
  - 요청: `setInterval` 1초, 조건 = 문서가 보임 && `shown('move')` && 캔버스 너비·높이 > 0(오른쪽 칸이 접히면 0) && 고른 서버가 ONLINE && 보내는 중이 아님. 칸 크기·칸 넓이가 바뀌면 0.2초 뒤 한 번 바로. 답의 grid 가 오면 `atob` → `ImageData`(dy −128 은 투명) → 화면 밖 캔버스. `error: no_answer` 면 마지막 지도를 두고 `#map-msg` "지도를 받지 못했습니다 — 다시 시도합니다". `view: null` 이면 지움(안내 글은 `#pos` 가 이미 함 — 접속 전·지형 받는 중). 고른 서버를 바꾸면 격자·key 를 버림.
- [ ] **Step 1: 실패하는 시험** — `web-test.js`(키보드 방식 1280×800, walk 25572): "지도: 접속하면 돌 색 도트"(돌 색은 `core/src/main/resources/jamsuham/colors-1.21.4.bin` 의 1번 — 시험이 zlib 으로 읽음. 캔버스에서 가운데로부터 동쪽 3.5칸 자리 화소 == 돌 rgb), "지도: 넓은 화면 기본 크기에서 지도 높이 200px 넘음", "지도: [+] 를 누르면 다음 요청의 r 이 줄고 새로고침해도 칸 크기 그대로", "지도: 응답을 2.5초 늦춰도 동시에 나간 지도 요청은 하나"(`page.route` 로 늦춤), "지도: 다른 월드의 격자는 그리지 않음"(가로챈 답의 `grid.world` 를 바꿔 넣음 → 동쪽 3.5칸 화소가 바탕색), "지도: 오른쪽 칸을 접으면 지도 요청이 멈춤", "지도: 좁은 화면 탭 글자 '지도'". `web-touch-test.js`: "폰: 지도가 조이스틱 위에 160px 넘게 보임", "가로 태블릿: 지도가 100px 넘게 보이고 조이스틱은 스크롤 없이 칸 안에".
- [ ] **Step 2: 실패 확인** — `webrun.sh <접두> both`. Expected: 새 항목 실패.
- [ ] **Step 3: 구현**.
- [ ] **Step 4: 통과 확인** — `webrun.sh <접두> all`(웹·터치·운영자·로그인 넷 모두). Expected: n/n.
- [ ] **Step 5: 커밋** — `웹(3.4.0): 도트 지도 — 오른쪽 칸 맨 위·[지도] 탭, 1초 요청(보일 때만·하나씩), 칸 크기 2~16px, 주변 플레이어·문·나`

### Task 5: 웹 웨이포인트 (`waypoint.js`)

**Files:**
- Create: `cloud/src/main/resources/web/waypoint.js`
- Modify: `map.js`(누르기·가장자리 표시), `session.js`(SSE `waypoints` → `s.waypoints`, 열린 목록 다시 채우기), `style.css`
- Test: `web-test.js`, `web-touch-test.js`

**Interfaces:**
- Consumes: Task 3 REST, Task 4 의 `mapCellAt`·`mapPointOf`·`wpVisible`.
- Produces: `export function openWaypoint(sid, wp, at)`(wp = 고칠 것 또는 null, at = {x, y, z} 또는 null → 지금 위치), `export function openWaypointList(sid)`, `export function refreshWaypointList()`.
- 동작 (앱 `MapPanel.tapAt`·`openWaypointDialog`·`openWaypointList` 와 같음):
  - 지도를 누르면(클릭·탭) `wpVisible` 인 웨이포인트 가운데 화면 자리(`mapPointOf`, 가장자리로 옮기기 전)가 가장 가까운 것이 22px 안이면 고치기, 아니면 그 칸(`mapCellAt`)에 새로. 접속 중이 아니면 지금 위치 없이 새로.
  - 창: 이름(처음 값 "웨이포인트 N"/"Waypoint N", N = 개수+1. 비우고 저장하면 "웨이포인트"/"Waypoint", 30자)·월드(처음 값 = 지금 월드, 비워도 됨)·X·Y·Z(정수, 아니면 "좌표를 숫자로 입력해 주세요")·[지금 내 위치로](접속 중일 때)·색 8개(처음 값 = 색표[개수 % 8]) → [저장]·[삭제](고칠 때)·[취소]. 거절 이유는 서버의 message 를 그대로 알림.
  - 목록 창 "웨이포인트 (N개)": 다른 월드 것을 뒤로·그다음 이름 순. 줄마다 색 칸·이름·"x, y, z · 월드(비었으면 '월드 미지정')"·(보이는 월드면) " · Nm", 줄을 누르면 고치기. 맨 아래 [+ 지금 위치에 추가]. 비었으면 "웨이포인트가 없습니다. 지도를 누르거나 아래 버튼으로 만드세요" + 같은 버튼 (앱은 알림만 띄움 — 웹은 이 창이 만들기 입구라서).
- [ ] **Step 1: 실패하는 시험** — `web-test.js`: "웨이포인트: 지도를 눌러 '집' 만들기 → 목록에 '집'·거리, 좌표는 누른 칸(y = 땅 위 64)", "웨이포인트: 지도에서 '집' 가까이를 누르면 고치기 창 → 이름·색 고침 → 목록·지도에 반영", "웨이포인트: 새로고침해도 남음", "웨이포인트: 다른 창에서 지우면 이 창 목록에서도 사라짐(SSE)", "웨이포인트: 이름 칸을 비우면 '웨이포인트' 로 저장", "웨이포인트: 다른 월드의 것은 지도에 안 그리고 목록 뒤쪽·거리 없음". `web-touch-test.js`: "폰: 지도를 누르면 웨이포인트 창".
- [ ] **Step 2: 실패 확인** — `webrun.sh <접두> both`.
- [ ] **Step 3: 구현**.
- [ ] **Step 4: 통과 확인** — `webrun.sh <접두> all`. Expected: n/n.
- [ ] **Step 5: 커밋** — `웹(3.4.0): 웨이포인트 — 지도 누르기로 만들기·고치기, 목록·거리, 다른 창과 같이`

### Task 6: 방침·문서·버전 3.4.0·확인

**Files:**
- Modify: `privacy-ko.html`·`privacy-en.html`(1번 "서버 주소와 설정(자동 명령어·웨이포인트 등)", 바뀐 점에 웨이포인트 — 2판 그대로), `cloud/version.properties`(3.4.0), `docs/CLOUD.md`(8번 표의 지도 줄·12번 `servers/` 줄에 웨이포인트), `CLAUDE.md`(3.4.0 항목, CI 모드에 `mapgrid`, `LINK_VERSION` 3), 설계 7절 4단계(계획·결정 문서 위치 한 줄)
- Create: `docs/superpowers/plans/2026-12-08-web-phase4-map-decisions.md`

- [ ] **Step 1: 고치기** — 위 파일들.
- [ ] **Step 2: 전체 확인** — CI 모드 전부 + `mapgrid`, `author-test.mjs`·`complete-test.mjs`, 브라우저 시험 넷, `harness cloud …25573`(52 + 지도 항목), `harness cloudnode <jamsu-cloud 설치 폴더> 25570 25572`(LINK_VERSION 이 바뀌어서 — 접속용 서버 둘이 새 버전으로 붙는지), 서버 첫 줄 `v3.4.0`. Expected: 모두 n/n.
- [ ] **Step 3: 커밋** — `클라우드 3.4.0: 방침 2판에 웨이포인트, 문서·버전, 결정 문서`
