# 빌드·배포·시험·PC 모드

이 글은 2027-01-02 까지 `CLAUDE.md` 에 있던 것을 그대로 옮긴 것이다 ("위"·"아래"는 그때의 차례 — 못 찾으면 `docs/notes/` 에서 이름으로 찾을 것). 어기면 안 되는 것은 `CLAUDE.md` 에 모아 두었다.

## 빌드·배포
- 빌드 종류(productFlavors): **github**(GitHub 릴리스 배포, 앱 안 업데이트·배터리 예외 직접 요청·프리미엄 테스트 토글 있음)
  / **play**(Google Play 용, 위 기능 없음). 판별은 `Flavor.PLAY` (`app/src/<flavor>/kotlin/.../Flavor.kt`),
  github 전용 권한·UpdateReceiver 는 `app/src/github/AndroidManifest.xml`
- `main` 에 푸시하면 GitHub Actions(`.github/workflows/build.yml`)가 GitHub 판 APK 를 릴리스 `build-N` 으로 올리고(`cloud/**`·`docs/**`·`tools/test-server/cloud/**`·`tools/corebuild/**`·`.github/workflows/cloud.yml`·맨 위 폴더의 `*.md` 만 바뀐 푸시는 `paths-ignore` 로 앱 빌드·릴리스를 만들지 않는다 — `app/src/main/assets/legal/*.md` 는 APK 에 들어가므로 빌드한다. 클라우드 서버는 `cloud.yml` 이 `cloud-N` 으로 따로 — 아래 "클라우드 v3". main 에서만. v2.5.0~ Play 판의 R8 맵핑 `play-mapping.txt` 도 같이 — 아티팩트 `jamsuham-play-mapping` 은 모든 빌드에),
  Play 판 AAB 는 아티팩트로 만든다. versionCode = 실행 번호. 다른 브랜치는 workflow_dispatch 로 빌드만 시험 가능(릴리스 게시 안 함)
- **버전 규칙(주.부.수)**: 보이는 버전은 `gradle.properties` 의 `jamsuham.version` 을 직접 고친다. 변경을 올릴 때 함께 올릴 것 (클라우드 서버는 따로 `cloud/version.properties` 의 `jamsucloud.version` = 3.0.0~, 서버를 고칠 때 함께 올림 — `cloud/` 안이라 버전만 올려도 `cloud.yml` 이 돌고 앱 빌드는 안 돈다)
  - 주(맨 앞): 엔진·구조 변경 / 부(가운데): 큰 기능·대규모 패치(수는 0) / 수(맨 뒤): 버그 수정·작은 변경
  - versionCode 는 GitHub Actions 실행 번호(자동). 릴리스 제목 "잠수함 vX.Y.Z (빌드 #N)" 에서 앱이 버전을 읽어 업데이트 배너에 표시
- 서명: GitHub 판은 저장소의 `app/debug.keystore`(공개). Play 판 release 는 Secrets 업로드 키(`docs/RELEASE_KEY.md`), 없으면 디버그 키
- **R8 (v2.4.1~)**: release 빌드(= Play 판 AAB)만 R8 로 안 쓰는 코드를 덜고 이름을 줄인다 (`isMinifyEnabled = true`, 규칙 `app/proguard-rules.pro`). GitHub 판은 debug 빌드라 R8 을 거치지 않는다
  → **PC 시험(harness)과 GitHub 판으로는 R8 문제를 못 잡는다. R8 을 거친 것을 실제로 돌려 보는 것은 smoke.yml 뿐** — 규칙이나 라이브러리(ViaVersion·Netty·MinecraftAuth·Gson) 버전을 바꾸면 돌릴 것.
  - 왜: Play Console 의 "DEX 코드 최적화가 기준점 미만" 경고. 2027년 2월부터 DEX 가 10MB 를 넘는 앱은 난독화·최적화·축소가 각각 25% 이상이어야 한다 (R8 을 꺼 둔 v2.4.0 은 DEX 13.7MB, 난독화 0%)
  - 규칙: ViaVersion·Netty·MinecraftAuth(+lenni0451 commons)는 통째로 둔다. Netty 는 규칙 없이 돌리면 바로 죽는다(채널 클래스의 생성자 `NoSuchMethodException`, 누수 감지기의 메서드 이름 `Can't find 'toLeakAwareBuffer'`),
    로그인은 자동 시험을 할 수 없어서 건드리지 않게 했다. Gson 으로 저장하는 클래스(`ServerEntry`·`Waypoint`·`Account`·`Blocked`·`PackFonts.CacheIndex`·`Glyph`)는 필드 이름·생성자를 둔다
    — **Gson 으로 저장하는 클래스를 새로 만들면 규칙에 추가할 것** (안 하면 R8 이 필드 이름을 바꿔 업데이트한 사용자의 저장 내용이 안 읽힌다)
  - 결과 (AAB 안 `BUNDLE-METADATA/com.android.tools/r8.json` 의 `stats`, Play 가 보여 주는 비율 = 100 − no…Percentage): DEX 13.7MB → 7.64MB, 난독화 13.5%·최적화 13.4%·축소 13.5%.
    **비율은 25% 를 못 넘는다 — DEX 가 10MB 아래로 내려가 요건 대상에서 빠지는 것에 기대는 방식이다** (줄이고 남은 코드의 대부분이 통째로 둔 ViaVersion 이라서. Netty 까지 풀어도 20%)
  - 2단계(안 했음, DEX 가 다시 10MB 에 가까워지거나 Play 가 계속 경고할 때): ViaVersion 도 R8 이 처리하게 하면 약 50%. 보호 없이 돌려도 PC 에서 5개 버전 접속은 되지만 ViaVersion 안에 든 Gson
    (`com.viaversion.viaversion.libs.gson`, jar 의 gson.pro 는 옮기기 전 이름이라 안 맞음)의 `TypeToken` 오류가 로그에 난다 → 이름으로 찾는 곳을 모두 찾아 규칙을 좁혀야 하고, 시험이 못 밟는 변환 경로가 조용히 깨질 수 있다
  - PC 에서 재 보는 법 (안드로이드 SDK 없이): AGP 의 `builder-8.13.2.jar`(Gradle 캐시)에 R8 8.13.19 가 들어 있다 → `R8Command` 에 `:appcheck` 가 만든 앱 클래스 + harness 설치 폴더의 라이브러리(구아바는 android 판) + `android.jar`(플랫폼 36 zip) 를 넣고
    `setBuildMetadataConsumer` 로 `R8StatsMetadata` 를 읽으면 AAB 와 같은 숫자가 나온다. harness 를 클래스 파일 모드로 줄여 돌려 볼 수도 있는데, 그때는 `ArchiveConsumer(out, true)`(자료 파일 포함)로 쓰고
    `io/netty/channel/ChannelHandlerMask$Skip.class` 를 원본으로 되돌려야 한다 (R8 의 클래스 파일 출력이 InnerClasses 를 public 으로 적어 JVM 이 프록시를 못 만듦 — DEX 와 무관)
- 출시 문서: `docs/PLAYSTORE_PLAN.md`(전체 과정), `docs/store-listing.md`(Play Console 입력 초안), `app/src/main/assets/legal/privacy-policy.md`, 앱 "정보" 화면 `AppInfo.kt`
- 로컬: `./gradlew :app:assembleGithubDebug` / `:app:bundlePlayRelease` (JDK 17, Android SDK 필요)
- **스토어 스크린샷 (2026-11-27)**: `.github/workflows/screenshots.yml` (직접 실행 또는 `screenshots` 브랜치에 푸시) 가 에뮬레이터에서 찍는다 — 폰 1080×1920(pixel_2), 태블릿 2560×1600(Nexus 10, 아래 작업 표시줄 120px 을 잘라 2560×1480). 약 10분, 아티팩트 `store-screenshots-phone`·`-tablet`
  - 빌드: `JAMSUHAM_SCREENSHOTS=true` 로 Play 판 디버그 → `Screenshots.kt` 가 시험 계정(비정품 이름 접속)·시험 서버 3개(10.0.2.2:25565~7)·한국어 고정. **배포판에서는 항상 꺼져 있다** (매니페스트 meta-data `kr.jamsuham.SCREENSHOTS`)
  - 장면: `tools/test-server/showcase.js` (`server.js 1.21.4 <포트> showcase`) — 지어낸 서버 "바다마을 야생"·지어낸 닉네임만. 채팅·접속자·인벤토리·작은 마을 월드, 메뉴는 `SHOWCASE_MENU_FILE` 파일이 생기면 연다. 서버 목록용 `MOTD`·`ONLINE`·`MAX_PLAYERS`·`FAVICON` 환경 변수. 확인: `harness showcase <포트> <메뉴 파일>`
  - 촬영: `tools/screenshots/shoot.sh`(화면 글자를 찾아 누름 `ui.py`, 상태 줄 데모 모드, 기기 시계 19:30, 밝은 화면·어두운 화면) → `finish.py`(투명도 없는 PNG, 태블릿 작업 표시줄 자르기)
  - 받아 둔 그림은 `docs/store/screenshots/` (저장소에는 넣지 않음). 화면이 바뀌면 다시 돌려서 바꿔 올릴 것. 실제 서버 이름·다른 사람 닉네임이 보이는 그림은 스토어에 쓰지 않는다

## 테스트 (PC)
- `tools/test-server/server.js <버전> <포트>` — node-minecraft-protocol 가짜 서버 (`npm install` 후).
  리소스팩 요청, 강제 텔레포트, 상자 메뉴(13번 칸 = 적용), 인벤토리, 1.21.6+ 대화창 등을 보낸다.
  주의: 대화창(show_dialog)은 node 쪽 라이브러리가 첫 바이트를 가끔 쓰레기 값으로 보내 가끔 실패한다(앱 문제 아님)
  시나리오: `full`(이미 접속 킥 → 소켓 끊김 → 밴), `stay`(유지), `dupe`(중복 로그인 킥 → 앱이 멈춰야 함), `authkick`(정품 인증 실패 킥 → 2번 재시도 후 멈춤), `vitals`(1.21.4: 체력 31.5/최대 40/흡수 4 → 좀비에게 사망), `click`(누를 수 있는 채팅: [수락] 명령어 버튼 + 설명, 링크), `pack`(그림 글자 채팅, `PACK_URL=` 로 시험용 팩 서버 지정), `walk`(1.21.4 평평한 땅 청크만 보냄 → 접속 걷기 확인, 받은 위치를 로그로. `npm install --no-save prismarine-chunk` 불필요, 손으로 만든 청크), `drop`(인벤토리만 보내고 받은 창 클릭을 채팅으로 돌려줌 → `harness drop`, 1.8.8·1.12.2·1.21.4 확인), `knock`(1.21.4: 청크보다 먼저 온 속도 → 남의 속도 → 내 속도 → 넉백 없는 폭발 → 넉백 있는 폭발 → 속도가 실린 텔레포트, 차례를 채팅으로 알림 → `harness knock`), `sneak`(받은 웅크림을 채팅으로 돌려줌 → `harness sneak`, 1.8.8·1.12.2·1.21.4·1.21.8·26.1 확인), `sneakroof`(1.21.4: 머리 위 1.5칸에 천장이 있는 땅, 채팅 "relogin" = 로그인 패킷을 다시 보냄·"die" = 체력 0 → `harness sneakroof`),
  `course`(`tools/test-server/course.js`. 1.21.4: 평평한 땅에 블록을 놓아 가며 걷기를 재는 장면. 채팅 명령 `set x y z 블록[;…]`·`tp x y z`·`vel vx vy vz`(내 속도)·`die`·`clear`·`stat`(받은 이동 패킷 수·어느 1초에든 가장 많이 온 수·마지막 자리)·`walker x z 칸`(다른 사람 하나가 동쪽으로 걸어감)·`farm x y z`(0.1초마다 모양이 바뀌는 블록 줄, `clear` 까지) → `harness tapewalk`, 웹 `web-walk-test.js`),
  `lobby`(`tools/test-server/lobby.js`. 잠수 자리에서 로비로 옮겨지는 서버 흉내 — 무엇을 할지는 닉네임(숫자 뺀 앞부분: World·Proxy·Down·Kick·Quick·Skin·Own·Login·Again·Relog·Back·Hand)이 정함, 곳은 auth·lobby·queue·afk·farm. 채팅 명령 `go <곳> [respawn|double|login|config]`·`die <곳>`·`skin` → `harness lobby`),
  `door`(`tools/test-server/door.js`. 1.21.4: 평평한 땅 + 북쪽을 보는 나무 문 A(10, 64~65, -6)·철문 B(16)·벽 뒤 문 C(4), 주 손에 돌. 받은 회전 `LOOK yaw pitch n=우클릭 뒤 이동 패킷 수`·우클릭 `USE …`·팔 `SWING`·든 칸 `HELD` 를 채팅으로 돌려주고,
  나무 문은 여닫고 철문은 `DOOR denied`(채팅 `lock` 뒤에는 열어 줌 = 잠금 플러그인 흉내). 채팅 명령 tp home|iron|wall|far·fill·offhand·reset·menu·reach N·relogin·count·tpnext·breaknext·doors·menugive·menucontent·menuempty(메뉴를 열고 닫으며 그 창으로 인벤토리를 보냄)
  ·fillall(핫바·가방 가득)·lockinv(인벤토리 클릭을 막고 전체를 다시 보냄)·muteinv(답 안 함)·inv(서버 쪽 핫바 0·가방 9)·menuonuse(다음 우클릭에 메뉴 열기)·tponswap(다음 바꾸기 뒤 텔레포트) → `harness door`.
  인벤토리 창 클릭은 `CLICK window=… slot=… button=… mode=…`, 창 닫기는 `CLOSE 창` 으로 돌려주고 숫자 키 바꾸기는 실제 서버처럼 적용해 바뀐 두 칸을 다시 보낸다.
  다른 버전은 이 서버가 청크를 못 만들어서 받은 우클릭·팔만 돌려줌 → `harness doorvia`, 1.8.8·1.12.2·1.21.8·26.1 확인),
  `npc`(`tools/test-server/npc.js`. 1.21.4: 평평한 땅에 엔티티를 세우고(`put 종류 번호 x y z [이름]` — 주민·`citizen`·`fancy`·진짜 사람 `person` 등) 움직이고(`walk`·`jump`·`hop`·`dodge`) 받은 우클릭을 `AT …`·`USE …` 로 돌려준다. 그 누르기가 서버가 아는 눈과 고개에서 곧게 본 바로 그 엔티티면 "ok"(핵 방지 플러그인이 보는 것).
  누르는 도중에 일어날 일은 `onlook 명령`·누르면 할 일은 `onuse 명령`(메뉴·거래 창), 나머지 명령은 파일 머리말 → `harness npc`. 다른 버전은 주민 하나만 → `harness npcvia`),
  `window`(`tools/test-server/window.js`. 1.21.8·26.1.2: 서버 창을 도스온라인처럼 그림 글자로 만들어 0.45초마다 다시 보냄 — 상점·메인 메뉴·진짜 단추·입력칸·닫을 수 없는 창 등, 채팅 명령은 파일 머리말. `PACK_URL=` 에 `pack/window.zip`. 받은 누르기를 `CLICK 무엇 새것|옛것 N` 으로 돌려줌 → `harness windowline`, 웹 `web-window-test.js`.
  `file N` = 환경 변수 `WINDOW_DIR` 폴더의 N 번째 창을 그대로 한 번 — 실제 서버에서 받아 둔 창을 눈으로 볼 때. 그 폴더는 커밋하지 말 것)
- core 는 JVM 에서 `AfkSession(...)` 을 직접 만들어 테스트 서버에 붙여 보는 식으로 검증해 왔다
- 클라우드(Claude Code 웹) 환경은 dl.google.com 이 막혀 안드로이드 플러그인을 못 받는다 → 루트 빌드 대신 **`tools/corebuild/`**
  (core 만 include 한 별도 Gradle 설정)을 쓴다. app 코드는 Maven Central 의 `org.robolectric:android-all:16-robolectric-13921718`(API 36)
  을 compileOnly 로 두고 Kotlin 컴파일만 확인 (APK 빌드는 GitHub Actions)
  - 앱 컴파일 확인: `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=github` (그리고 `-Pflavor=play`). 출력이 없으면 성공
  - 시험 프로그램: `./gradlew -p tools/corebuild :harness:installDist` → `tools/corebuild/harness/build/install/harness/bin/harness <모드> [포트]`
    모드: dupe, authkick, vitals, click, drop, walk, stick, miny, world, deathparse, packtest, packnet, overlay, report, prune, spaces, png, msa, demo, blockmatch, lockkey, pingpong, shapes(서버 없이 42: 블록 충돌 상자), physics(서버 없이 52: 걷기·문·넉백·뚫지 않음·웅크리기), knock(12), sneak(8), sneakroof(9),
    chatsearch(서버 없이 52: 채팅 검색의 찾기 규칙·조각별 하이라이트 자리·개수 글자·찾은 줄과 고른 줄(새 줄·빠진 줄·다시 채우기·같은 내용의 다른 줄)·읽던 자리 계산·1만 줄 검색 시간),
    version(서버 없이 19: 버전 때문에 거절당하면 맞는 버전으로 다시), goback(서버 없이 127: 로비로 옮겨진 것 알아내기·다시 보내는 간격·그만두기), lobby(40, 장면 `lobby` 1.21.4: 잠수 여러 개를 함께 돌려 약 65초. 다른 버전은 `harness lobby <포트> <버전>` 17), steps(7, 장면 `course`: 접속 직후의 한두 걸음이 제자리로),
    npcs(서버 없이 180: NPC 알아보기·이름·고르기·가림·악의적인 서버), npc(88, 장면 `npc`), npcvia(5, 다른 버전), doors(서버 없이 67: 문 판별·고르기·리치·가림·빈손 규칙·가방 빈칸), door(141, 장면 `door` 1.21.4: 여닫기·철문·잠금·핫바 가득 → 가방 빈칸(막는 서버·답 없는 서버·메뉴·텔레포트·걷는 중·누르는 동안 멈춤)·핫바와 가방 가득·웅크림·메뉴·메뉴로 받은 아이템·리치 밖·벽 너머·줄인 리치·다시 로그인·걷는 중·연타·텔레포트 취소·없어진 문), doorvia(6, 다른 버전에 낮은 단계 우클릭),
    dialog(64, 바닐라 26.4.1 + `tools/test-server/dialog-pack` — 다이얼로그가 메뉴 창으로·서버 메뉴)·서버 없이 dialognote(8: 다이얼로그를 못 열었을 때의 채팅 안내)·dialogclicks(27: 본문의 누르는 글을 버튼으로 — `<json>` 을 주면 그 창의 버튼),
    window(서버 없이 161: 서버 창을 읽기·놓는 자리·누른 것 찾기 — `<파일>` 을 주면 웹의 규칙과 견줄 무작위 창 1만 개를 적음), windowline(52 + 안 보는 창 닫기 11, 장면 `window` 1.21.8·26.1.2: 실제 접속에서 창 소식·누르기·닫기·진짜 상자·월드 이동),
    서버 없이 playupdate(22: Play 업데이트 알림 판단)·patchnotes(26: 앱 패치노트의 글과 팝업 판단, 저장소 맨 위에서 실행)·errorreport(59: 오류 글 만들기·비밀 값 가리기·꺼진 기록 보관)·hardening(35: 누르는 채팅·스킨 주소·비밀번호 명령어·팩 주소 수·못 받는 팩 다시 받기)·packlimits(16: 악의적인 리소스팩 한도)·packfix(44: 숨긴 pack.mcmeta·공급자 차례·오버레이 한도)·glyphrun(59: 겹쳐 그리기·빈칸이 묶음을 나누지 않음·숨기는 칭호는 자리도 안 차지함·배경 띠는 그대로·악의적인 줄) …
    (테스트 서버를 먼저 띄움: `node tools/test-server/server.js 1.21.4 <포트> <시나리오>`, 팩은 `node tools/test-server/pack/serve.js <포트> <zip>`,
    시험 팩은 `cd tools/test-server/pack && python3 make.py`. `EN=1` 이면 영어 모드, 임시 폴더는 `HARNESS_TMP`)
- 지원 버전 확인됨: 1.8.8, 1.12.2, 1.20.x, 1.21.4, 1.21.8, 26.1 (테스트 서버 기준), 26.3·26.4·26.4.1 (실제 바닐라 서버 — 아래 `vanilla`)
- 실제 바닐라 서버 시험 (2026-12-22): `harness vanilla <포트> offline|online [기대 버전]` = 접속·버전 감지·채팅·op 명령으로 놓은 문 열기·흙 버리기·걷기·접속 유지, 마네킹·주민·거래 창(3.14.0) (23개, 정품 모드는 세션 서버 값까지 하나 더).
  서버는 모장의 server.jar(JDK 25 필요), `ops.json` 에 Tester 두 UUID(오프라인 f3d28cb0-…·가짜 인증 6a0f1e2d-…) 를 op 로. 정품 모드는 가짜 모장 인증 서버 `node tools/test-server/fake-session.js <포트>` 를 띄우고
  서버를 `-Dminecraft.api.discovery.host=http://127.0.0.1:<포트>/minecraft/client` 로, harness 를 `JAVA_OPTS=-Djamsuham.sessionServer=http://127.0.0.1:<포트>` 로 (정품 시험 둘을 동시에 돌리면 세션 값 확인이 서로 섞임).
  서버 없이 `harness kex26`(28: X25519 RFC 7748 값·JDK 와 200쌍·잘못된 키 거절·`SessionKeys26_4` 양쪽 대칭·원본 값(GOLDEN)·`LongArrayType`·대신하는 클래스의 멤버·ViaSetup — 저장소 맨 위에서 실행, `cloud.yml` 에도)

## PC 모드 (tools/fastpack-mod)
- FastPack 0.3.0: ⓪ 게임을 다시 켜도 — `FastPackState` 가 마지막 서버 팩(UUID·경로·서버 주소)을 config/fastpack-lastpack.properties 에 저장,
  `DownloadedPackSource.<init>` TAIL 에서 그 팩을 packSource 에 넣어 첫 로딩에 포함 → 같은 서버 접속 시 건너뜀 (config/fastpack.properties keepAcrossRestart=false 로 끔)
- ① 재접속 때 같은 서버 팩이면 다시 적용 안 함 — `DownloadedPackSourceMixin` 이 `startReload` 에서
  나갈 때 팩 내리기·같은 팩 다시 올리기를 건너뛰고 `onReloadSuccess` 로 성공 처리, 다른 서버(주소 비교)·싱글 월드면 정리.
  루나 클라이언트(ichor)에서 도스온라인 재접속 확인됨. 루나는 SLF4J 로그가 안 보여서 System.out 으로 찍음
- ② 처음 받을 때: 서버 리소스팩을 HTTP Range 로 6개 연결·4MB 조각으로 나눠 받고
  바닐라와 같은 해시 검사·같은 경로로 넘김(팩 바이트는 그대로). 실패하면 바닐라 다운로드로. `HttpUtil.downloadFile` 에 Mixin(공식 매핑).
- 빌드는 GitHub Actions `.github/workflows/mod.yml` 만 (이 클라우드 환경은 Fabric·Mojang 서버가 막힘). 산출물 `fastpack-mod`
