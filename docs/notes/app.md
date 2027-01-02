# 앱 (`app/`) — 구조와 까닭

이 글은 2027-01-02 까지 `CLAUDE.md` 에 있던 것을 그대로 옮긴 것이다 ("위"·"아래"는 그때의 차례 — 못 찾으면 `docs/notes/` 에서 이름으로 찾을 것). 어기면 안 되는 것은 `CLAUDE.md` 에 모아 두었다.

아이콘은 배너의 바닷속 노란 잠수함 그림(`res/drawable-nodpi/ic_launcher_bg.png` 432×432, 적응형 아이콘 배경 레이어, Play 용 512 는 `docs/store/icon-512.png`).
테마(단색) 아이콘·알림 아이콘은 예전 픽셀 잠수함 벡터(`tools/icon/gen.py`). 메인 배너는 디자인별 `assets/banner_*.webp`

## 구조
- `app/` — 안드로이드 UI (XML 없이 코드로 화면 구성, `Ui.kt` 도우미). minSdk 26, target/compile 36.
  모든 안드로이드 버전에서 화면 끝까지 그리고 바·화면 구멍·키보드만큼 띄운다(`Ui.setupWindow` — `WindowCompat.enableEdgeToEdge`, v2.8.2. Play Console 의 "일부 사용자에게는 더 넓은 화면이 표시되지 않을 수 있습니다" 때문. 호출을 R8 이 합치지 않게 `proguard-rules.pro` 에서 둔다)
  - 알림 (2.13.0, `cloud.md` 의 3.15.0): `WhisperNotifier`(귓말, 보낸 사람마다 하나)·`DeathNotifier`(사망)·`MenuNotifier`(메뉴) 모두 앱을 안 볼 때만(`JamsuApp.inForeground` = onStart~onStop. 홈으로 나간 직후 onStop 이 오기 전의 것은 알리지 않는다 — 에뮬레이터에서 0.3~1.6초. `link.sh` 의 `home` 이 그때까지 기다린다). 귓말은 묶음(setGroup)으로 모이고 그 안에서 사람마다 따로. 클라우드 잠수의 귓말·사망은 `Push`(구글 푸시 — 앱을 켤 때마다 등록을 다시 묻고, 구글이 1분 안에 답하지 않으면 설정 화면에 까닭을 적는다). 스위치는 설정 → 알림(`AppSettings.whisperAlerts`·`deathAlerts`)
  - 서버 창 그림 (2.14.0. 까닭·주고받는 것은 `cloud.md` 의 3.16.0, **모양과 규칙은 웹 `window.js`·`windowrules.js` 와 같다 → 한쪽을 고치면 다른 쪽도**): `WindowPaint`(창 하나를 비트맵으로)·`WindowView`(놓기·손가락·누르기)·`WindowFrame`(꽉 찬 창과 단추 줄), 크기·키우기는 core `window/WindowZoom`, 무엇을 보고 눌렀나는 `window/WindowAim`.
    그리는 스레드 하나가 가장 새것만 그리고(0.45초마다 새 창이 온다), 그림과 누르는 자리는 **함께** 바뀐다. 손가락이 닿기 0.35초 전에 보이던 창에서 고른다(`aimed`) — 막 밀렸거나 떼는 사이에 바뀌어도 다른 상품이 안 눌리게.
    무엇으로 보여 줄지는 `ChatPanel.planMenu` 하나가 정한다(그림 / 버튼 목록과 그 까닭). 그림 글자는 `Glyphs.windowCell`(오른쪽 빈 열을 뺀 폭)·`windowTile`(색을 입힌 칸) — 앱이 뒤로 가면 다른 그림 글자와 함께 메모리에서 내린다.
    내가 연 창을 둔 채 그 서버의 채팅 화면이 2분 동안 안 보이면 닫는다(`SessionHub.watching` → 엔진 `closeUnseenWindow`, 폰 잠수만) — 도스온라인의 창은 열어 두면 한 시간에 30MB. 서버가 스스로 띄운 창과 ESC 로 안 닫히는 창은 그대로.
  - `SessionHub` 서버별 세션 상태(메인 스레드 콜백), `AfkService` 포그라운드 서비스(알림, 화면 꺼져도 유지)
  - `MainActivity` 서버 목록(태블릿은 두 칸), `ChatPanel` 채팅/지도/인벤/접속자/상태 5페이지 + 사망 알림 줄 + 💾 채팅 기록 저장,
    🔍 채팅 검색(v2.7.0, 설계 `docs/superpowers/specs/2026-12-04-chat-search-design.md`): 채팅 목록 위의 검색 줄 [검색 칸][개수][▲ 더 예전][▼ 더 최근][✕], 화면에 남은 줄(`text.plain`)에서 대소문자 무시로 찾아 그 줄로 이동(목록 위 1/3),
    찾은 글자·지금 보는 줄에 강조색, 검색 줄이 열려 있는 동안은 새 줄을 따라 내려가지 않음(`TRANSCRIPT_MODE_DISABLED`), 닫으면(✕·뒤로 가기) 맨 아래로. 판단은 core `text/ChatSearch.kt`(`ChatSearch`·`SearchHits`).
    뒤로 가기는 넓은 화면(두 칸 — 태블릿, 가로로 돌린 폰)에서도 검색부터 닫는다(`MainActivity.onBackPressed` → `closeSearchIfOpen`, 안드로이드 13+ 새 방식은 검색 줄이 열려 있는 동안만 거는 콜백 `syncSearchBack`).
    화면 채팅은 서버마다 1만 줄(`SessionHub.MAX_LINES`, 예전 500 — 한 줄 약 0.5KB) + 오른쪽 스크롤 막대(fast scroll — **손으로 스크롤하는 동안과 그 뒤 1.5초만 켠다**: 늘 켜 두면 막대가 안 보여도 오른쪽 끝 48dp 가 막대 자리로 잡혀서 그쪽에서 시작한 스크롤·탭 넘기기가 목록을 엉뚱한 곳으로 뛰게 하고 링크가 안 눌린다).
    위로 올려 읽는 동안 앞의 줄이 빠지거나 목록을 다시 채워도 읽던 줄을 제자리에(`ReadingAnchor` + `pendingSpot` —
    `ListView` 는 목록이 바뀌면 맨 위 줄의 번호를 지켜서 글이 밀려 올라가고, `notifyDataSetChanged`·목록 크기 변화(검색 줄·키보드)가 다음 그리기 전에 정한 자리를 덮어쓴다 → 정한 자리는 `layoutChildren` 바로 전에 다시 건넨다),
    `StatusPanel`(체력·최대 체력·흡수·허기·데이터 사용량·리소스팩 그림 글자 상태(팩 주소·실패 이유)·마지막 사망), `ChatLog`(채팅을 files/chatlogs/<서버>/날짜.txt 로 30일 보관, SAF 로 .txt 내보내기), `MapPanel` 미니맵·이동(조이스틱·점프·눌러서 켜고 끄는 웅크리기 버튼·문 버튼)·웨이포인트 (다른 플레이어 점과 "주변 N명"은 내 발 높이에서 위아래 5칸 안에 있는 사람만, v2.5.1.
    문 버튼(v2.6.0): 웅크리기 옆에 반씩 나란히(아래 줄에 두면 16:9 폰에서 지도가 약 30% 작아져서 옮김, 안내 글도 짧게. 2.12.0 부터 NPC 도 이 버튼으로 — 아래 클라우드 3.14.0), 대상에 따라 문 열기·문 닫기·철문 열기·철문 닫기, 손이 닿는 문이 없으면 흐리게. 0.1초마다 `doorTarget()` 을 다시 보고 지도의 그 칸에 강조색 테두리.
    거절은 짧은 알림, 보냈는데 1.5초 뒤 열림이 그대로면 "서버가 막았을 수 있어요"(철문이면 "서버가 허락할 때만" 덧붙임), 가방으로 옮기지 못해 안 눌렀으면 그것을 알림. 클라우드 잠수의 지도·이동·문도 2.9.0 부터 같은 화면 — 아래 3.11.0),
    `InventoryPanel`(사용·버리기 — 버리기는 창 0 THROW 클릭, 서버 메뉴가 열려 있으면 거절), `PlayerPanel`, `ServerEditActivity`(서버별 설정·메뉴 자동 클릭 규칙), `LoginActivity`(MS 로그인 WebView),
    `Store`(서버·웨이포인트·기록, Gson+SharedPreferences),
    `SettingsActivity`(메인 ⚙ 설정: 계정 관리(`AccountsSection`, AccountsActivity 는 서버 설정의 계정 고르기용), 디자인 3종·밝기·언어·글자 크기, 채팅 글자 크기·시간·화면 켜 두기,
    새 서버 기본값(리소스팩·이어서 잠수), 알림 데이터 줄, 저장 공간) — 값은 `AppSettings`(jamsuham_settings), 바뀌면 version 이 올라 BaseActivity 가 화면을 다시 만듦.
    디자인은 `Palette(dark, theme)` 색표 + radius(픽셀=0)·stroke(픽셀 테두리). 영어는 앱 `tr("한국어", "English")`(AppSettings), 엔진은 `kr.jamsuham.core.tr`(`Lang.english`, 앱이 설정에 맞춰 바꿈).
    사망 메시지·킥 사유·아이템 이름도 영어 표(ChatText.Translations.EN, DeathMessages.CAUSES_EN, ItemNames.titleCase). 로그·매칭용 문자열·법률 문서는 한국어 그대로.
    PC 테스트 하네스는 한국어 문구로 확인하므로 기본 Lang.english=false (EN=1 환경 변수로 영어 확인),
    데이터 사용량은 `SessionHub.ratePerHour`(AfkService 가 1분마다 refreshRates) 하나를 알림과 상태 탭이 같이 씀,
    `AccountStore`(MS 토큰은 files/accounts/ 에 Keystore AES-GCM 으로 암호화 저장 `TokenCrypto`, 예전 평문도 읽음. 백업·기기 이전에서 제외 `res/xml/data_extraction_rules.xml`), `Plan`(무료 동시 잠수 1개 / 프리미엄), `Updater`(GitHub 릴리스로 앱 안 업데이트)

## 체험 서버 · 약관 · 차단/신고 · 버리기 잠금 (v2.3.0, Play 심사 대비)
설계 `docs/superpowers/specs/2026-11-27-play-review-readiness-design.md`. Play 심사자가 마이크로소프트 로그인(처음 보는 기기의 메일 코드, 끌 수 없음)에 막히지 않게 하고, 채팅 앱에 요구되는 약관 동의·차단·신고를 넣은 것.
- **체험 서버**: `core/demo/DemoServer.kt` 가 앱 안에서 **127.0.0.1 의 임의 포트로만** 여는 네티 서버 (밖에서 못 붙음). `DemoScene.kt` 가 녹화해 둔 1.21.4 패킷
  (`core/src/main/resources/jamsuham/demo/scene-ko.bin.gz`·`scene-en.bin.gz`)을 그대로 다시 보내고, 채팅 되돌림·`/메뉴`(`/menu`)·`/잠수`(`/afk`)·메뉴 누르기·아이템 버리기·사용만 그때그때 답한다. 언어는 접속할 때의 `Lang.english`.
  앱: `Demo.kt`(서버 항목 id `demo`, `ServerEntry.demo`), 빈 목록의 "로그인 없이 체험해 보기"·설정의 "체험 서버 추가". **비정품 이름 접속은 `AfkService.begin` 의 체험 분기(이름 `Jamsu_Diver`)에서만** — 실제 서버에는 여전히 정품 계정만.
  - 다시 녹화 (장면 `tools/test-server/showcase.js` 를 바꿨거나 앱이 말하는 프로토콜(지금 769)을 올렸을 때):
    `cd tools/test-server && DEMO=1 [SCENE_LANG=en] SHOWCASE_MENU_FILE=<파일> node server.js 1.21.4 <포트> showcase` 를 띄우고 `node tools/demo/record.js <포트> <메뉴 파일> <출력.bin.gz>` (한국어·영어 한 번씩).
    파일 형식: gzip 안에 `[구간 1바이트][기다릴 ms varint][길이 varint][패킷 번호 + 내용]` 반복, 구간 0 로그인·1 설정·2 플레이·3 메뉴·4 인벤토리 칸. `DEMO` 없이 띄운 showcase 는 스토어 스크린샷용 그대로다
- **이용 약관**: `Terms.kt` (`VERSION`, prefs `jamsuham_settings` 의 `terms_accepted`), 글은 `assets/legal/terms.md`·`terms-en.md`. 동의하기 전에는 어느 화면을 열어도 `BaseActivity` 가 첫 화면 `StartActivity` 로 보낸다(v2.10.0~ — 단추 하나 [시작하기] = 두 문서에 동의, 뒤로 가면 앱이 닫힘. 그 전에는 닫을 수 없는 긴 동의 창). 정보 화면에서 다시 볼 수 있다.
  약관을 고치면 `Terms.VERSION` 을 올린다 → 모두 다시 동의. 스크린샷 모드는 자동 동의
- **차단**: `BlockList.kt` (prefs `jamsuham_blocks`, 앱 전체에서 하나). 차단한 사람의 채팅 줄은 `SessionHub.publishLine`·`remoteLine` 에서 걸러 화면에도 채팅 기록 파일에도 남기지 않는다.
  누가 쓴 줄인지는 글자로 판단 — `core/text/ChatAuthor.kt` (줄 앞쪽 "쓴 사람 자리"에 닉네임이 낱말로 있는지. 닉네임이 흔한 낱말이면 다른 줄도 숨는 한계가 있음). 접속자 탭 줄마다 [차단]·[신고] (내 줄 제외), 설정 → 차단한 사용자
- **신고**: `Reports.kt` — 내용을 채운 **메일 작성 화면**을 연다 (`AppInfo.CONTACT_EMAIL`, 앱이 직접 보내는 것은 없음. 메일 앱이 없으면 복사 + 주소 안내). 채팅 줄 길게 누르기 = 이 채팅 신고 / 숨기기 / 쓴 사람 차단 / 그림 글자 정보
- **아이템 버리기 잠금**: `DropLocks.kt` (prefs `jamsuham_locks`, 서버별). 열쇠 `ItemNames.lockKey` = 아이템 종류 + 서버가 붙인 이름 (기본 이름은 뺌 → 앱 언어를 바꿔도 유지). `SessionHub.dropItem` 에서도 막는다. 사용은 안 막음
- **왕복형 이름**: `Ui.pingPong` (접속자 탭 이름만. 끝까지 갔다가 되돌아옴). 다른 곳은 `Ui.marquee` 그대로. 글씨를 담은 칸(`PingPongBox`)이 그릴 때 옆으로 밀어 보여 주고, 얼마나 밀지는 `core/text/PingPongMotion.kt`.
  애니메이터를 쓰지 않고 그려질 때마다 다음 그림을 부탁하므로 탭을 떠나거나 앱이 뒤로 가면 저절로 멈춘다 (기기의 "애니메이션 없애기"와도 상관없음)
- 체험 서버의 메뉴 항목 창에는 "자동 클릭 규칙" 버튼이 없다 (체험 서버 설정에는 규칙을 지우는 칸이 없으므로)
- Play 판에는 v2.3.0~2.9.0 동안 클라우드 잠수·웹과 연결을 숨겼다. **v2.10.0 부터 두 판이 같다** → Play 데이터 보안 신고가 "수집함(선택 기능)"으로 바뀌고 계정 삭제 URL 이 필요하다 (`docs/store-listing.md` 2번)
- 시험: 서버 없이 `harness demo`(12: 핑·접속·장면·채팅 되돌림·메뉴·버리기·다시 켜기·언어·127.0.0.1 만)·`harness blockmatch`(26)·`harness lockkey`(15)·`harness pingpong`(13).
  앱 화면은 `.github/workflows/smoke.yml` (직접 실행 또는 `play-review` 브랜치에 푸시) → `tools/screenshots/smoke.sh` 가 **스크린샷 모드가 꺼진** Play 판 release 빌드(R8 을 거친 것 = Play 에 올리는 AAB 와 같은 코드, v2.4.1~)를 에뮬레이터에서 눌러 본다
  (업데이트: R8 을 거치지 않은 debug 빌드로 체험 서버·차단을 저장 → release 로 덮어 설치 → 그대로 보이는지 → 다시 처음 설치 상태로 → 첫 화면(두 문서 열기·뒤로 가면 닫힘·[시작하기]) → 체험 → (v2.7.0) 채팅 검색(찾은 수·▲·없음·닫기) → 잠금 → 왕복형 이름이 움직이는지 → 차단 → 신고 → 체험 메뉴 → 화면 끄기 → 설정의 차단 해제 → 체험 서버 설정·삭제·다시 추가
  → (v2.7.0) 다시 추가한 체험 서버에서 채팅 40번(화면 네 장 넘게) → 검색으로 위로 갔다 닫으면 맨 아래 → 오른쪽 끝을 끌어도 목록이 뛰지 않는지 → 가로로 돌린 두 칸 화면에서 뒤로 가기는 검색만 닫는지
  → (v2.5.0) 정보 창의 오류 보내기 → `adb shell am crash` 로 **일부러 죽임** → 다시 켜면 "The app closed unexpectedly last time" 배너 → View → Send by email(오류 전체를 실은 메일 화면이 열리는지) → 배너가 사라지는지 → 오류 보내기 창을 다시 열면 보낸 기록이 그대로 있는지). 아티팩트 `smoke-shots` 의 그림과 `log.txt`.
  업데이트 단계에서는 스토어가 없는 에뮬레이터라 Play 업데이트 배너("A new version is available")가 **안 뜨는지**도 본다.
  끝에 `tools/screenshots/smoke-verdict.sh` 가 판정해서 못 누른 것(`찾지 못함`)·기대와 다른 것(`실패`)·앱 충돌이 있거나 `isForeground=true` 가 없으면 작업이 실패한다
  (앱 충돌은 일부러 죽이기 **전까지의** 기록 `crash.txt` 로 본다. 일부러 죽인 기록은 `crash-induced.txt`).
  같은 워크플로의 `versions` 작업(`tools/screenshots/smoke-versions.sh`, 아티팩트 `smoke-versions`)은 스크린샷 모드로 빌드한 release 를 PC 쪽 시험 서버(25565 = 1.8.8, 25567 = 26.1, `sneak` 장면)에 붙여
  "서버에 들어갔습니다"와 서버 채팅 `READY` 가 보이는지 본다 — 체험 서버는 1.21.4 라 버전 변환을 타지 않아서 따로 본다.
  `insets-apk`·`insets` 작업(v2.8.2, `tools/screenshots/insets.sh`, 아티팩트 `insets-<API>`)은 화면 끝까지 그리기를 API 26·28·29·30·33·34·35·36 에뮬레이터에서 본다 — 상태바·내비게이션바·키보드만큼 띄우는지(세로·가로),
  밝게·어둡게에서 바 아이콘이 보이는지, 판정은 각 `log.txt`.
  `link` 작업(v2.9.0, `tools/screenshots/link.sh`)은 웹·게임 연결(위 3.11.0·3.11.2)과 NPC 누르기(3.14.0)·건의·문의(3.13.0) — v2.10.0 부터 R8 을 거친 Play 판 release 로. 하나만 돌리려면 `-f only=smoke|versions|insets|link|window`.
  `link (window)` 작업(2.14.0, `tools/screenshots/window.sh`)은 서버 창의 그림 — 시험 장면 `window`(폰 잠수와 클라우드 잠수)를 그림에서 눌러 보고 서버가 받은 것으로 확인. 누르는 자리는 `window.py` 가 화면의 그림 자리에서 셈한다. 두 스크립트가 함께 쓰는 것은 `link-lib.sh`, PC 쪽은 `link-host.sh <기록 폴더> [window]`.
  insets 에서 에뮬레이터 탓으로 보는 것: API 28 은 처음 얼마 동안 내비게이션 바 아이콘이 회색으로 흐림(앱이 준 플래그는 맞음), API 26 은 채팅에 들어가면 키보드가 저절로 뜸(8.0 은 첫 입력칸에 초점을 줌 — 예전부터로 봄)

## Play 앱 안 업데이트 · 오류 보내기 · 보안 다지기 (v2.5.0)
설계 `docs/superpowers/specs/2026-12-03-play-in-app-update-design.md`·`2026-12-03-error-report-design.md`·`2026-12-03-security-hardening-design.md`, 계획 `docs/superpowers/plans/2026-12-03-play-in-app-update.md`·`2026-12-03-error-report-and-hardening.md`.
- **Play 판 앱 안 업데이트**: Google Play 의 in-app updates (`com.google.android.play:app-update:2.1.0`, **유연(flexible) 방식** — 받는 동안 앱을 계속 쓰고, 다 받으면 "다시 시작"). Play 판에만 들어간다(`playImplementation`). GitHub 판은 예전 그대로 `Updater`(GitHub 릴리스).
  - `app/src/play/.../PlayUpdate.kt` = Play 를 부르는 얇은 층(`attach`·`detach`·`prompt`·`install`), `app/src/github/.../PlayUpdate.kt` = 같은 이름의 빈 구현. 무엇을 보여 줄지는 `core/update/UpdatePrompt.kt` 의 `decide`·`available` 이 정한다 → `harness playupdate`(22)
  - 동작: 메인 화면이 앞에 올 때마다 Play 에 묻는다 → 새 버전이면 메인 화면에 배너("새 버전이 있어요 (빌드 N)"), 그리고 **빌드 번호마다 한 번만** Play 의 업데이트 창을 자동으로 띄운다(`Store.playUpdatePrompted`).
    받는 중 = 배너에 퍼센트, 다 받음 = "다시 시작" 배너·창. 약관 동의 전·스크린샷 모드에서는 아무것도 없다.
    받는 중에 다시 물으면 Play 는 "새 버전 있음"이 아니라 "받는 중"이라고만 답한다 → 그것도 새 버전이 있는 것으로 본다(`UpdatePrompt.available` — 안 그러면 받다가 실패했을 때 배너가 사라진다).
    [업데이트]를 눌렀는데 창을 띄울 수 없는 상태(새 버전이 없어짐·이미 받는 중)면 지금 상태를 다시 알려 배너를 바로잡는다. 보여 줄 것이 그대로면 배너를 다시 만들지 않는다(받는 동안 소식이 줄줄이 온다).
    `PlayUpdate.detach(activity)` 는 그 화면이 붙인 듣기만 푼다 Play 가 답하지 않으면(스토어 없음, Play 로 설치하지 않음, 통신 오류) 조용히 넘어간다
  - 이것 때문에 `android.useAndroidX=true` (라이브러리가 끌고 오는 play-services 가 AndroidX 에 기댄다. v2.8.2 부터는 앱 코드도 androidx.core 1.17.0 을 쓴다 — 화면 끝까지 그리기, 두 판 모두. 그 밖의 AndroidX 는 GitHub 판에 들어가지 않는다). 권한은 늘지 않는다.
    Play 판은 이 라이브러리가 끌고 오는 fragment(1.0.0 — Play Console 의 '오래된 SDK' 경고)를 1.8.9 로 올려 둔다(v2.8.2, 앱 코드는 fragment 를 안 씀).
    `tools/corebuild` 는 `:appcheck` 때 Google 저장소에서 androidx.core(두 판)와 이 라이브러리(Play 판)만 받는다(`includeGroup` 으로 좁힘 — 그래서 v2.8.2 부터는 GitHub 판 확인도 dl.google.com 에 닿아야 한다). 버전을 바꾸면 `app/build.gradle.kts` 와 `tools/corebuild/appcheck/build.gradle.kts` 를 함께
  - **실제 Play 스토어에서만 동작한다** — 에뮬레이터(smoke)는 "스토어가 없는 기기에서 배너가 안 뜨고 앱이 안 죽는지"만 본다.
    확인하는 법: 테스트 트랙에서 받은 앱(빌드 번호 낮은 것)이 깔린 폰 → 더 높은 빌드를 같은 트랙에 올려 게시 → 앱을 켠다 (Play 가 새 버전을 알기까지 시간이 걸린다. Play 스토어 앱의 캐시를 지우면 빨라짐)
- **오류 보내기**: 앱이 스스로 보내는 것은 없다 — 기기에 남겨 두고, 이용자가 내용을 보고 **자기 메일 앱으로** 보낸다(신고와 같은 길 `Reports.send`, 받는 주소 `AppInfo.CONTACT_EMAIL`). 그래서 Play 데이터 보안 신고는 "수집 안 함" 그대로.
  - `CrashLog.kt`: 잡히지 않은 예외를 `files/errors/crash.txt` 에 적고 **원래 처리기를 그대로 부른다**(앱은 예전처럼 꺼지고 Play Console 의 비정상 종료 통계도 그대로). 최근 경고·오류 150줄은 메모리에만(`SessionHub.log` 의 WARN/ERROR 와 채팅 창의 오류 줄).
    `JamsuApp.onCreate` 맨 앞에서 `CrashLog.init`. 꺼진 기록 머리 줄은 언어와 상관없이 영어 고정(`Build N (vX, Play|GitHub)`·`Time`·`Thread`)
  - `core/report/ErrorReport.kt`: `scrub`(메일 주소·JWT·Bearer·`token=`/`password=`/`pass=`/`pwd=`/`sessionid=` 같은 이름 붙은 값·주소의 `?code=`·쿠키 줄 전체·숫자가 든 40자 넘는 덩어리를 가림. `bypass=`·`error code=404` 는 그대로), `describe`(원인 6단계·단계마다 14줄·메시지 2,000자), `compose`(길이 한도 — 메일은 6,000자, 화면 20,000자, 복사 200,000자. 오류 글을 줄일 때는 앞부분과 **맨 안쪽 원인**을 남기고 가운데를 덜어 낸다), `Ring`, `CrashStore` → `harness errorreport`(59 — 끊기지 않는 긴 글자열을 가리는 데 걸리는 시간 포함: 정규식의 되풀이 횟수를 모두 묶어 둔다. 풀면 16,000자에 5초가 넘는다)
  - 화면: `ErrorReports.show` (내용을 그대로 보여 주고 [메일로 보내기]·[복사]·[지우기]). 여는 곳 = 정보 창의 "오류 보내기", 그리고 지난번에 꺼졌으면 메인 화면의 배너 "지난번에 앱이 갑자기 꺼졌어요" [내용 보기].
    메일로 보내기를 누르면 배너는 다시 안 뜨지만 꺼진 기록은 **7일 동안 남겨** 오류 보내기 창에서 다시 보낼 수 있다 (메일 앱에서 취소했을 수 있어서 — `core/report/CrashStore`: `crash.txt` → `crash-sent.txt`, 기한이 지난 것은 앱을 켤 때 지움). `files/errors/` 는 기기 이전에서 뺀다(`data_extraction_rules.xml`). 개인정보처리방침 "2-3. 오류 보내기"에 적어 둠 (이용 약관은 안 바꿈 → `Terms.VERSION` 그대로)
  - 가리는 것은 흔한 모양만이다 — **기록에 비밀 값을 새로 찍지 말 것** (토큰·비밀번호는 지금도 로그에 안 찍는다)
- **보안 다지기** (2026-12-03 별도 에이전트의 점검 18건 가운데, 쓰던 사람에게 달라지는 것이 거의 없는 다섯 가지. 나머지는 설계 문서 5절):
  - S1 누르는 채팅: `run_command` 가 "/" 로 시작하지 않으면 **보내지 않고 입력창에 넣는다**(`core/text/ClickRules.commandToRun` — 서버가 내 이름으로 채팅을 치게 하지 못하게). 1.21.5+ 의 `click_event.command`(슬래시 없이 옴)에는 읽을 때 "/" 를 붙인다
  - S2 리소스팩 읽기의 한도 (`PackFonts`, `harness packlimits` 17): 받는 양 64MB(2.14.0 전에는 40MB — 도스온라인이 31.5MB 가 되어 늘림, 목록에 파일 밖 위치를 적어 상한을 풀던 구멍을 막음) · 그림 합계 48MB · 그림 한 장 4096×4096 화소(한 변 16,384) ·
    글꼴 설정 합계 8MB + 읽어 두는 항목 400,000개(촘촘한 json 은 읽으면 원래의 스무 배 넘는 메모리를 쓴다) · 그림 글자 250,000개 · 글꼴 참조 따라가기 20,000번 + **일의 양 5,000만**(공급자·글자 하나를 훑을 때마다 1 — 참조 한 번이 큰 글꼴을 통째로 다시 훑는다) · zip 목록 200,000개.
    넘으면 **팩 전체를 버리지 않고 읽던 것까지만** 쓰고 상태 탭에 이유를 적는다(기본 글꼴부터 읽음). **한도 값을 바꾸면 `CACHE_VERSION` 도 올릴 것** (일부만 읽은 결과도 저장된다).
    메모리에 올려 두는 팩의 합계는 96MB(`pack/PackBudget`, 무게 = 그림 파일 + 글자당 96바이트 — 넘으면 그 팩은 올리지 않고 이유를 알림. 앱이 뒤로 가면 모두 내리므로 다시 센다).
    한 접속에서 서로 다른 팩 주소는 16개까지만 그림 글자를 받으러 간다(`pack/PackLimiter`, 서버에 하는 답은 그대로).
    앱 `Glyphs`: 그림을 풀기 전에 가로세로를 먼저 보고, 풀어 둔 그림·잘라 낸 글자는 **풀어 둔 크기의 합**(64MB·24MB)으로 보관하며, 글자 한 칸이 2048×2048 화소를 넘으면 그리지 않고, 메모리가 모자라면 그 그림만 포기한다
    (이 `Glyphs` 쪽은 PC 시험이 없다 — 컴파일과 에뮬레이터의 기존 흐름으로만 확인. 실제 서버의 칭호 그림으로 확인 필요).
    받는 데 **세 번 이어서 실패한 팩은 10분 동안 다시 받으러 가지 않는다**(`pack/PackAttempts`, 앱 `Glyphs.load` — 서버가 못 받는 팩을 되풀이해 보내면 그때마다 수십 MB 를 받던 것. 한 번 성공하면 처음부터 센다.
    '와이파이에서만'이라 건너뛴 것과 메모리 한도 거절은 세지 않는다). 기본 글꼴 밖의 글꼴은 이름 순서로 읽는다(글자 수 한도에 걸릴 때 어느 글꼴이 잘릴지 정해지게). 통째로 받은 zip 도 목록을 잘랐으면 상태 탭에 알린다.
    풀어 둔 그림의 보관 열쇠에는 **팩 번호**가 들어간다(`FontSet.id`·`imageKey` — 경로만 쓰던 때에는 서로 다른 서버의 팩에 같은 경로의 그림이 있으면 먼저 풀어 둔 남의 그림이 나왔다. 여러 팩을 겹친 결과(`FontSet.merge`)는 그림이 온 팩의 열쇠를 그대로 쓴다 — 겹칠 때마다 열쇠가 바뀌면 팩이 둘 이상인 서버에서 그림을 매번 다시 푼다).
    남은 것: 통째로 받는 길(Range 를 지원하지 않는 서버, 와이파이)은 팩 하나에 150MB 까지, 모바일 데이터에서는 접속마다 16개 × 64MB 까지 받을 수 있다 (받는 데 성공한 팩은 기기에 두고 다시 받지 않는다).
    안 고친 것: 주소가 매번 바뀌는 팩 주소(서명 주소)를 쓰는 서버 — 17번째부터 그림 글자를 못 받는다. 해시로 세게 바꾸는 것만으로는 안 된다(앱이 주소마다 팩을 하나씩 더 겹쳐 올린다 → `SessionHub` 의 팩 목록과 `Glyphs.loaded` 까지 해시로 묶어야 함). 실제로 그런 서버를 본 적이 없어 미룸
  - S3 접속자 얼굴: 스킨 주소는 `textures.minecraft.net/texture/<16진수>` 만 받고 https 로 고쳐 쓴다(`net/SafeUrls.skin`). 리디렉션 안 따라감, 256KB 까지. 다른 스킨 서버를 쓰는 비정품 서버에서는 얼굴 대신 글자 아이콘
  - S4 비밀번호 명령어: `/login`·`/register`·`/l`·`/log`·`/cp`·`/로그인` 등과 `/authme register 이름 …`·`/email setpassword …`(`core/text/CommandPrivacy`) 뒤의 글을 화면("나: …")·채팅 기록 파일·자동 명령어 줄에서 `****` 로 가리고, 입력 기록(↑)에는 남기지 않는다. **서버에 보내는 것은 그대로**
  - S5 로그인 화면: 켤 때와 닫힐 때 마이크로소프트 웹 로그인의 쿠키·웹 저장소를 지우고(닫힐 때는 열려 있는 로그인 화면이 더 없을 때만 — 닫자마자 다시 열었을 때 예전 화면의 늦은 종료 처리가 새 로그인을 끊지 않게)(다음에 계정을 추가할 때는 메일 주소부터 다시 입력), `FLAG_SECURE`(화면 캡처·녹화·최근 앱 미리보기에 안 찍힘)
  - 시험: `harness hardening`(35: S1·S3·S4·팩 주소 수·못 받는 팩 다시 받기)·`harness packlimits`(16, 시험 안에서 zip 을 손으로 만들어 Range 서버로 내줌 — 한도를 넣기 전 코드에서는 1/9)
  - **사용자가 정한 것 (2026-12-03: 서명 키는 Play 정식 출시 뒤 GitHub 판 사용자를 Play 로 안내, 자동 클릭 규칙은 일단 그대로)**: GitHub 판이 공개된 `app/debug.keystore` 로 서명되고(누구나 같은 서명의 APK 를 만들 수 있음) debug 빌드라는 것 — 키를 바꾸면 기존 GitHub 판 사용자는 지우고 다시 깔아야 한다.
    자동 클릭 규칙이 메뉴 제목·아이템 이름의 "포함"으로 맞추는 것(서버가 같은 이름의 메뉴를 꾸며 누르게 할 수 있음)
