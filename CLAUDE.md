# 잠수크래프트(잠수함) — 작업 인수인계 메모 (Claude Code 용)

마인크래프트 잠수(AFK) 안드로이드 앱 (폰·태블릿) + 클라우드 잠수 웹 서비스 + 마인크래프트 모드. 챗크래프트 같은 채팅 클라이언트.
앱 이름은 **잠수크래프트**(2026-11 에 '잠수함'에서 변경). 저장소·패키지 이름(`kr.jamsuham.app`)과 코드 안 이름은 jamsuham 그대로 (패키지를 바꾸면 기존 설치본이 업데이트되지 않음).
사용자는 한국어로 대화하며 **존댓말(~합니다/~입니다)** 로 답한다. 코드 주석·UI 문구도 한국어(화면 글은 영어도 함께).
사람이 읽는 전체 정리는 **`docs/HANDOFF.md`**.

**이 파일은 짧게 둔다** (2027-01-02 에 24만 바이트를 나눔 — 세션마다 통째로 읽혀 대화가 꽉 찼다). 새로 만든 것의 설명은 아래 `docs/notes/` 의 맞는 파일에 적고, 여기에는 어기면 안 되는 것·내는 법·다음 할 일만 적는다.

## 어디에 무엇이 있나
| 폴더 | 무엇 | 자세한 것 |
|---|---|---|
| `core/` | 순수 Kotlin/JVM 마인크래프트 클라이언트. 늘 1.21.4(프로토콜 769)로 말하고 ViaVersion·ViaBackwards·ViaRewind 가 1.8~26.4.1 서버로 변환 | `docs/notes/engine.md` |
| `app/` | 안드로이드 화면 (XML 없이 코드로). minSdk 26, target 36. 두 판: **github**(릴리스 APK, debug 빌드)·**play**(AAB, R8) | `docs/notes/app.md` |
| `cloud/` | 서버 컴퓨터의 JVM 프로그램 + 웹 화면(`cloud/src/main/resources/web/`, 빌드 도구 없는 순수 JS). 운영 = 사용자의 리눅스 노트북, `https://jamsucraft.com` | `docs/notes/cloud.md` (버전마다 만든 것·까닭·시험), 운영 안내 `docs/CLOUD.md` |
| `mod/` | 마인크래프트 모드 (Fabric, 버전 다섯) | `mod/README.md` |
| `tools/corebuild/` | 안드로이드 없이 core·cloud·시험 프로그램(harness)·앱 컴파일 확인 | `docs/notes/build-and-tests.md` |
| `tools/test-server/`·`tools/screenshots/` | 가짜 마인크래프트 서버·브라우저 시험 / 에뮬레이터 시험 | `docs/notes/build-and-tests.md` |
| `tools/fastpack-mod/` | PC 모드 FastPack | `docs/notes/build-and-tests.md` |
| `docs/superpowers/specs`·`plans` | 기능마다 설계·계획·대신 정한 것 | |

지난 릴리스의 기록·못 본 것·미뤄 둔 작은 것·사용자가 정한 것: `docs/notes/releases.md`. 무엇을 고치기 전에 그 이름으로 `docs/notes/` 를 찾아볼 것 (`grep -n "AfkReturn" docs/notes/*.md`).

## 어기면 안 되는 것
**엔진 (`core/`)**
- `Body`·`World` 의 움직임·충돌 계산을 고치면 웹 `walk.js` 도 같은 식으로 (다르면 `cloud.yml` 이 릴리스하지 않는다). 실제 게임보다 더 잘 지나가게 만들지 말 것. 초당 20틱을 넘기지 않는다.
- 같은 규칙이 두 곳에 있다 — **한쪽을 고치면 다른 쪽도**: `Pilot`·`Follow`·`CloudWalk` = 웹 `steer.js`·`follow.js`·`move.js`/`map.js` · `GlyphRuns` = `glyphrules.js` · `ChatAuthor` = `author.js` · `FeedbackDesk` = `feedback.js` · `WindowLayout`·`WindowFont`·`WindowZoom`·`WindowAim` = `windowrules.js` · 앱 `WindowView`·`WindowPaint` = 웹 `window.js` · 앱 `MapPanel` = 웹 `move.js`·`map.js` 의 글과 모양.
- `Npcs`: 표시가 없는 사람 모양은 진짜 사람이라 누르지 않고, 몬스터·탈것·액자는 지도에도 안 나온다 — 바꾸지 말 것. `NearShapes`: 블록 이름은 넣지 않고 화면에 그리지도 말 것(벽 속이 보인다).
- 네트워크 스레드는 모든 잠수가 같이 쓴다: 소식 하나의 길이만큼 전부를 다시 훑는 곳을 만들지 말 것. 다른 스레드가 바꾸는 값은 정렬하기 전에 한 번 읽어 둘 것. 서버가 보낸 글은 길이·개수 한도를 두고 읽을 것.
- 접속 직후의 한두 걸음은 입력 녹음으로 바꾸지 말 것, 비밀번호 명령어를 "사용자가 한 일"로 적지 말 것 (둘 다 로비에서 돌아가기 `AfkReturn` 이 틀린다).
- 버전 자동 감지는 1.21.4 로 먼저 들어가 본다 — 최신부터로 바꾸지 말 것. 철문도 늘 우클릭을 보낸다(열지 말지는 서버가 정함).
- 장착 칭호 배지는 계속 숨기고 자리도 차지하지 않게 (사용자 결정 2026-12-23).
- 리소스팩 한도를 바꾸면 `PackFonts.CACHE_VERSION`, 팩을 읽는 법을 바꾸면 서버 `Packs` 의 id 앞 글자(`pack3`)도 올릴 것.
- 팩이 한도에 하나라도 걸리면 그 서버의 창이 모두 그림 대신 버튼 목록이 된다(그림 수가 한도를 넘은 적 있음) → 내기 전에 그때의 도스온라인 팩으로도 그려 볼 것.
- Via 를 올리면 `tools/update-via.sh` → `core/libs/via-replaced.txt` 가 바뀌었는지 → `harness kex26`. MinecraftAuth 를 올리면 `JavaXsts` 우회가 아직 맞는지.
- 규칙 묶음(`AfkReturn`·`Npcs` 등)을 고치면 한 줄씩 망가뜨려 시험이 잡는지 볼 것.
- **정품 계정만.** 비정품 이름 접속은 앱 안 체험 서버에서만. **기록에 비밀 값을 새로 찍지 말 것.**

**클라우드 (`cloud/`)**
- 주고받는 JSON 은 `core/cloud/Wire.kt` 하나로 만들고 읽는다. 키를 바꾸면 웹 js 도. `Wire.API` 1·`LinkCrypto.LINK_VERSION` 4 는 그대로 두고, 예전 앱·접속용 서버·모드가 모르는 것은 무시하게 **더하기만** 한다.
- 새 REST 경로는 `HttpLink.kt` 의 `appMay`·`gameMay` 에 적기 전에는 앱·게임에서 403.
- 이미 나간 모드가 읽는 가벼운 소식(`presence`)의 뜻을 바꾸지 말 것. 끊기는 늘 `CloudClient.leave` 로 (예전 서버로 잘못 알고 `stop` 을 보내면 다른 폰의 잠수까지 꺼진다).
- **`TERMS_VERSION` 을 올리면 연결한 앱·게임도 모두 막힌다** → 올리기 전에 앱·게임 토큰을 빼 줄 것.
- **새로 남기는 기록이 생기면** 방침(`privacy-ko.html`·`privacy-en.html`)·`delete-account.html`·앱 방침(`privacy-policy.md`)에도 적을 것. 운영 화면의 "지금 사용 중"에 채팅·좌표·인벤토리는 넣지 말 것.
- 서버별 자리 수는 본 서버가 센다 — 노드·IP 별로 따로 세게 바꾸지 말 것. 계정마다 IP 를 바꾸는 우회는 만들지 않는다. 허락받은 서버만 연다(`allowedTargets`, 처음 값 `dose.kr`).
- `Feedback` 의 잠금을 쥔 채 `sessions.*`(회원의 잠금)를 부르지 말 것. 건의·문의의 답에 가격·결제 이야기를 적지 말 것(앱에서도 보인다).
- 다른 곳에 들어가 있으면 **묻고 나서** 끊고 시작한다 — 처음 값을 '묻지 않기'로 바꾸지 말 것.
- 웹: 겹을 새로 만들면 `nav.js` 의 `open()` 에, 한 칸/여러 칸 경계 900px 은 `layout.js` 와 `style.css` 둘 다, 실시간 소식으로만 바뀌는 목록은 다시 붙었을 때도 새로 받기, 떠 있는 창을 다시 그릴 때는 `dialog(build, true)`, 테두리 없는 단추는 `.ghost`.
- `cloud/guide/README.txt` 는 로그·화면 문구를 그대로 인용한다 → 그 문구·명령·설정 이름을 바꾸면 같이 고칠 것. 서버가 켜진 채 `installDist` 하지 말 것. 같은 데이터로 두 곳에서 동시에 켜지 말 것.

**앱 (`app/`)**
- 웹과 연결하지 않으면 화면이 예전과 똑같아야 한다.
- **결제 화면·가격·구매 안내를 넣지 않는다.** jamsucraft.com 은 글자로만, 여는 단추는 `delete-account.html` 과 방침뿐. 두 판 모두 (Play 결제 정책).
- Gson 으로 저장하는 클래스를 새로 만들면 `app/proguard-rules.pro` 에 추가할 것. PC 시험과 GitHub 판으로는 R8 문제를 못 잡는다 → `smoke.yml`.
- 약관을 고치면 `Terms.VERSION` 을 올린다(모두 다시 동의). 글 칸이 있는 화면은 `ScrollView` 가 먼저 초점을 받게(안드로이드 8).
- Play 에 보내는 정보가 달라지면 `docs/store-listing.md` 2번(데이터 보안)을 고치고 사용자에게 누를 곳을 글로 준다.

**시험·이 PC**
- **게임은 이 PC 에서 띄우지 않는다** (모드는 CI 가 본다). **시험에서 dose.kr 을 시작하지 말 것** — 비정품 이름으로 진짜 접속한다.
- `.superpowers/windows-preview/`(도스온라인 그림·다른 사람 닉네임)는 커밋하지 않는다. 스토어 그림에 실제 서버 이름·다른 사람 닉네임을 쓰지 않는다.
- 만들지 않기로 한 것: 학교 와이파이 차단 우회, 상자(인벤토리 창)로 뜨는 메뉴를 게임처럼 그리기(2027-01-02 "그냥 놔둬도 될듯"). 미룬 것: 웹 자동결제(사용자가 다시 꺼내기 전에는 안 함).

## 내는 법
- **`main` 에 푸시하면 나간다** → 그때마다 사용자에게 묻는다(앞선 승인은 이어지지 않음). 문서만 바뀐 커밋은 `[skip ci]` 로 적어 두고 다음 진짜 변경과 함께 푸시. 푸시하는 맨 끝 커밋에 `[skip ci]` 가 있으면 아무것도 안 나간다.
  - 앱: `build.yml` → 릴리스 `build-N`(APK + R8 맵핑, Latest) + 아티팩트 `jamsuham-play-aab`. versionCode = 실행 번호. `cloud/**`·`docs/**`·맨 위 `*.md` 등만 바뀌면 안 돈다.
  - 클라우드: `cloud.yml` → `cloud-N`(zip + sha256, latest 아님). 시험이 하나라도 실패하면 안 나간다. 모드: `jamsu-mod.yml` → `mod-N` 과 늘 같은 주소의 `mod` (시험만 하려면 `mod-test` 브랜치에 푸시).
- **버전(주.부.수 — 구조 변경 / 큰 기능 / 버그·작은 변경)과 패치노트를 함께**: 앱 `gradle.properties` 의 `jamsuham.version` = `app/src/main/assets/patchnotes.json` 맨 위(날짜까지), 클라우드 `cloud/version.properties` = `web/patchnotes.js` 맨 위. 안 맞으면 릴리스가 멈춘다.
  날짜는 내는 날로(내일로 적지 말 것), 방침에 날짜 줄이 있으면 그것도. 글은 이용자용, 줄마다 [한국어, 영어], 웹 글에서 앱 이야기는 "잠수크래프트 앱"으로 시작, 앱 글에는 결제 이야기 없음. 쓰는 법(`how`)은 새 버전의 글로 옮긴다. 이미 나간 글의 말만 고칠 때는 버전을 올리지 않는다.
- 내고 나서: 릴리스 zip 의 sha256·버전, AAB 의 서명(업로드 키)·versionCode·권한·DEX 10MB 아래를 확인 → AAB 를 `C:\Users\User\Downloads\jamsuham-v<버전>-play\` 에. 노트북 업데이트는 사용자가 `sudo /opt/jamsu-cloud/bin/update.sh` → `https://jamsucraft.com/api/info`.
- 문서: 이 파일의 "다음 세션", `docs/notes/releases.md` 맨 위, `docs/HANDOFF.md` 의 "지금 버전".

## 시험 돌리는 법 (자세한 것은 `docs/notes/build-and-tests.md`)
- 빌드: `./gradlew -p tools/corebuild :harness:installDist :cloud:installDist` → `tools/corebuild/harness/build/install/harness/bin/harness <모드> [포트]`. 서버 없이 도는 모드의 목록은 `.github/workflows/cloud.yml` 의 시험 단계.
- 앱 컴파일: `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github` (그리고 `play`). 출력이 없으면 성공.
- 장면이 있는 것: `node tools/test-server/server.js 1.21.4 <포트> <장면>` 을 띄우고 harness 모드. 브라우저: `node tools/test-server/cloud/web-*.js` (클라우드 18787, 띄우는 법은 파일 머리말).
- 에뮬레이터: `gh workflow run smoke.yml --ref <브랜치> -f only=smoke|versions|insets|link|window` — R8 을 거친 Play 판을 눌러 본다.

## 다음 세션에서 이어서 할 일 (지난 것은 `docs/notes/releases.md`)
- **연동이 다시 붙기 (2027-01-02): 클라우드 3.16.1 = `cloud-32` · 앱 2.14.1 = 빌드 #105 · 모드 1.0.2 = `mod-9` — 릴리스함** (`docs/notes/cloud.md` 의 3.16.1). 노트북은 3.16.1 로 업데이트됨(2027-01-02 확인). 남은 차례(사용자): 모드 파일 바꿔 넣기 → Play Console 은 2.14.0 심사가 끝난 뒤. 그래도 "다시 연결이 안 된다"고 하면 어느 화면에서 무엇을 하던 중인지부터 물을 것.
- **귓말·사망 알림 · 서버 창을 게임 화면처럼 (2027-01-02): 클라우드 3.16.0(3.15.0 포함) = `cloud-30` · 앱 2.14.0(2.13.0 포함) = 빌드 #104 — 릴리스함**. 노트북은 3.16.0 으로 업데이트됨(2027-01-02 확인). Firebase 파일도 넣어 클라우드 잠수의 귓말 알림이 뜸(사용자 확인). 남은 차례(사용자): Play Console 에 AAB(2027-01-02 올리는 중)와 "기기 또는 기타 ID"(`Downloads\플레이콘솔_2.14.0_바꿀것.txt`). 못 본 것은 `docs/notes/releases.md` 맨 위, 대신 정한 것은 설계 문서 둘(`2027-01-02-whisper-notification-design.md`·`2026-12-29-ingame-windows-design.md`).
- **건의·문의 창 · NPC 누르기 (2027-01-02): 클라우드 3.14.0 = `cloud-28`(3.13.0 포함), 앱 v2.12.0 = 빌드 #102 — 릴리스함**: `docs/notes/cloud.md` 의 3.13.0·3.14.0.
  Play Console 은 2.12.0 을 안 올렸으면 2.14.0 만 올리면 된다(데이터 보안의 "사진"도 같이 — 2.14.0 안내문에 있음).
  못 본 것 → 사용자가 한 번씩: 폰 앱의 지도에서 NPC 누르기, 실제 폰에서 사진을 골라 보내기, 한글 키보드로 쓰는 도중 답이 올 때.
- FastPack: 게임 안 설정 창(Mod Menu), 로그를 나만 보이는 채팅으로 (`docs/notes/releases.md` 의 "FastPack 다음 작업").
- 접속자 전체 목록 버튼: 사용자가 도스온라인에서 `/list`·`/glist` 결과를 보내 주면.
