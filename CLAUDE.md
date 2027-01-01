# 잠수크래프트(잠수함) — 작업 인수인계 메모 (Claude Code 용)

마인크래프트 잠수(AFK) 안드로이드 앱 (폰·태블릿). 챗크래프트 같은 채팅 클라이언트.
앱 이름은 **잠수크래프트**(2026-11 에 '잠수함'에서 변경). 저장소·패키지 이름(`kr.jamsuham.app`)과 코드 안 이름은 jamsuham 그대로 (패키지를 바꾸면 기존 설치본이 업데이트되지 않음).
아이콘은 배너의 바닷속 노란 잠수함 그림(`res/drawable-nodpi/ic_launcher_bg.png` 432×432, 적응형 아이콘 배경 레이어, Play 용 512 는 `docs/store/icon-512.png`).
테마(단색) 아이콘·알림 아이콘은 예전 픽셀 잠수함 벡터(`tools/icon/gen.py`). 메인 배너는 디자인별 `assets/banner_*.webp`
사용자는 한국어로 대화하며 **존댓말(~합니다/~입니다)** 로 답한다. 코드 주석·UI 문구도 한국어.

사람이 읽는 전체 정리(저장소·등록해 둔 값·만든 것·남은 일·CLI 에서 이어가기)는 **`docs/HANDOFF.md`**. 2026-11-27 부터 사용자는 CLI 에서 이어서 작업한다.

## 구조
- `core/` — 순수 Kotlin/JVM. 마인크래프트 프로토콜 클라이언트 (안드로이드 의존 없음, PC에서 바로 테스트 가능)
  - 앱은 항상 **1.21.4(프로토콜 769)** 로 말하고, ViaVersion 5.13.2 + ViaBackwards 5.13.2 + ViaRewind 4.2.1 이
    서버 버전(1.8 ~ 26.4.1)으로 변환한다. `core/libs/*-android.jar` 는 `tools/ViaPatcher.java` 로 안드로이드용 패치한 것
    (`tools/update-via.sh` 로 다시 만든다). 패치는 Runtime.version 등 안드로이드에 없는 API 를 `kr.jamsuham.compat` 로 돌림.
    고칠 곳이 많은 클래스는 jar 에서 빼고(`ViaPatcher.REPLACED`) core 의 같은 이름 클래스가 대신한다: `LongArrayType`(VarHandle, API 33)·`SessionKeys26_4`(XDH, API 33 → 순수 자바 `compat/X25519`).
    뺀 클래스의 공개 멤버는 `core/libs/via-replaced.txt` — Via 를 올려 이 파일이 바뀌면 대신하는 클래스도 고칠 것 (`harness kex26` 이 맞춰 보고, `VIA_ORIGINAL=<원본 ViaVersion jar>` 면 원본과 같은 값인지도 봄)
  - **26.4 로그인 (v2.8.1 / 클라우드 3.9.1, 2026-12-22)**: 26.4 부터 서버와 X25519 키 교환 → 방향마다 다른 AES/CFB8 키·IV, 세션 인증 값은 `authenticationDigest`(base32hex 40자, 같은 join 주소).
    ViaBackwards 가 로그인 단계를 바꾸고 키 교환·암호화·압축 켜기는 공급자(`KeyExchangeProvider`·`ConnectionOptionsProvider`)에 맡긴다 → 앱 것(`ViaSetup.AppKeyExchangeProvider`·`AppConnectionOptionsProvider`)이 채널의 `LoginHooks`(`McConnection.LoginHooks26`)를 부른다.
    ViaBackwards 5.13.2 버그 우회: 26.4.1 서버에서 압축을 켤 때 다시 보내는 로그인 확인을 남은 변환기(26.4.1→26.4)가 "설정 끝"으로 읽어 클라이언트 상태를 PLAY 로 바꿈 → `applyOutbound` 에서 되돌린다.
    26.4 서버는 틱 끝 알림(`CLIENT_TICK_END` 0x0B, 1.21.2+ 패킷) 사이에 위치 패킷이 두 번 오면 끊는다(`invalid_player_movement`) → 틱마다 보낸다(틱 안의 패킷은 모아 두었다가 함께 — `batching`).
    Via 5.12.3+ 의 `ignore-1_20_5-1_21_4-click-items`(1.21.5+ 서버에 창 클릭을 "바뀐 칸 없음"으로 보냄)는 끈다(`AppViaConfig`). 세션 서버 주소는 시험용으로 `-Djamsuham.sessionServer` 로 바꿀 수 있다
  - `AfkSession.kt` 접속·재접속·대기(서버 꺼짐 핑 대기, 모장 장애 대기, 백오프), 자동 명령어(메뉴 열려 있으면 미룸), 접속 중 로비로 옮겨지면 다시(`AfkReturn.kt`, 클라우드 3.8.0 항목)
  - **버전 자동 감지 (`VersionKick.kt`, 클라우드 3.11.1 / 앱 2.9.0)**: 벨로시티·번지코드는 목록 핑에 **물어본 쪽의 번호를 그대로** 돌려준다 — 앱은 769(1.21.4)로 물으므로 늘 1.21.4 로 보인다 (도스온라인, 핑의 이름은 "Velocity 1.7.2-26.4.1").
    뒤의 서버가 받는 버전은 들어가 봐야 안다 → 1.21.4 로 먼저 들어가고(받아 주는 서버에서는 변환이 가장 적다 — 최신부터로 바꾸지 말 것), 들어가기 전에 버전 때문에 거절당하면 1초 뒤 맞는 버전으로 다시:
    거절한 글에 적힌 버전 → 핑 이름의 가장 높은 버전 → 앱이 아는 가장 새 버전 (ViaVersion 이 막은 버전은 "You are using an unsupported Minecraft version!" 뿐이라 글에 버전이 없다). 이어서 세 번까지만 바꾸고 안 되면 여느 킥처럼 기다린다.
    서버 설정에 버전을 적었으면 바꾸지 않는다. 고른 버전은 프로그램이 도는 동안 서버마다 기억한다(핑의 번호가 달라지면 잊음). 시험 `harness version`(19, CI), 바닐라 26.4.1 앞에 번호를 되돌려주는 중계를 두고 `harness vanilla` 12/12 (2026-12-24)
  - `net/McConnection.kt` 실제 패킷 처리 (네티 파이프라인: timeout → decrypt/encrypt → frame → (de)compress → via-codec → handler).
    1.21.4 패킷 번호는 파일 아래쪽 `PlayIn`/`PlayOut`/`ConfigIn` 상수. 상태 전환은 ACK 보내기 **전에** 바꿔야 함.
    메뉴가 열려 있는 동안 서버는 내 인벤토리 변화도 메뉴 창 번호로 보낸다(닫을 때 창 0 으로 다시 보내지 않음) → 그 창 아래쪽 36칸(크래프터는 9번 칸부터)에 들어온 **아이템만** 창 0 에도 적는다(`mirrorMenuSlot`, v2.6.0).
    빈칸은 옮기지 않는다 — 시험·체험 서버와 일부 메뉴 플러그인이 그 자리를 비워서 보내서, 믿으면 손에 든 블록을 빈손으로 알고 철문 앞에 놓는다. 메뉴로 빠져나간 아이템이 인벤 탭에 남아 보이는 것은 예전과 같다
  - `text/ChatText.kt` 채팅 JSON/NBT → 색 있는 글자 + 클릭 동작(clickEvent/click_event)·설명(hoverEvent), 글 속 http 주소 자동 링크 (리소스팩 전용 글꼴 글자는 숨김), `text/ItemNames.kt` 아이템 한국어 이름,
    `text/DeathMessages.kt` 사망 메시지(death.* 번역 키) → 누구·원인·무기. 체력은 SET_HEALTH + 속성 0x7C(max_health=18) + 엔티티 정보 0x5D(흡수=15번)
  - `pack/PackFonts.kt` 서버 리소스팩의 그림 글자(비트맵 글꼴)만 읽음: zip 끝 목록 + 글꼴 json + png 만 HTTP Range 로 골라 받고(안 되면 전체, 상한),
    pack.mcmeta 오버레이(팩 형식 46 이상용 폴더)도 겹쳐 읽음, json 은 너그럽게(BOM·주석) 읽음. files/packfonts/<sha1>-v7/ 에 캐시(그림 글자 0개면 저장 안 함). 보호된 팩 대응: 목록 위치를 자바처럼 계산·엉터리 크기 무시·망가진 PNG 는 `repairPng`.
    **목록에 "이름/"(폴더처럼)로 숨긴 파일**도 이름으로 바로 찾는다(`ZipSource.has` — 자바 `ZipFile.getEntry` 가 그렇게 찾아서 게임은 숨긴 pack.mcmeta 로 오버레이를 적용한다. 도스온라인 26.4 팩은 `pack.mcmeta/`(앞 머리 이름 `PACK.MCMETA`)·그림을 숨김, 앱 2.8.2 / 클라우드 3.9.2. 목록(`names`)에서는 게임처럼 뺀다).
    한 글꼴 안에서 글자 하나는 **먼저 나온 공급자**가 정한다 — 그림과 빈칸 사이도(예전에는 따로 셌다). 그림을 못 읽은(없음·너무 큼·한도) 그림 공급자는 통째로 건너뛰어 그 글자는 뒤의 공급자가 정한다(바닐라와 같음 — 예전에는 글자를 먼저 차지한 뒤 그림을 못 읽으면 아무것도 아니게 됐다).
    글꼴 설정(json)은 목록에 보이는 파일을 읽는다(`ZipSource.readListed` — 바닐라도 목록에서 찾은 그 파일을 읽어서, 오버레이에 같은 이름을 숨겨 두어도 목록의 것을 쓴다. 그림은 숨긴 것도 이름으로 찾음). 오버레이는 64개까지(같은 폴더는 한 번, 넘으면 뒤에 적힌 것만 + 상태 글 — 악의적인 pack.mcmeta). 여러 팩을 겹칠 때(`FontSet.merge`)는 뒤의 팩이 정한 것(그림 또는 빈칸) 하나만. 그릴 그림은 `FontSet.glyphFor`(글꼴에 없는 개인 사용 영역 글자만 다른 글꼴에서 — 그 글꼴이 빈칸으로 정한 글자는 남의 그림으로 바꾸지 않음. 예전에는 "1칸 띄우기" 자리에 남의 그림이 나와 칭호가 검은 막대로 깨졌다).
    시험 `harness packfix`(32, 숨긴 pack.mcmeta·그림, 옛 오버레이, 공급자 차례, 겹치기, 오버레이 64개·목록의 글꼴 설정·못 읽는 그림의 공급자 건너뛰기, 악의적인 pack.mcmeta 가 3초 안 — 부분 다운로드·통째로 받기 둘 다). 묶어 받기(간격 64KB)+동시 6개. 배경 띠 건너뛰기: 뒤로 당기는 빈칸(space 공급자 음수 이동 `FontSet.spaces` 또는 **높이가 음수인 1×1 그림 글자** — 도스온라인 방식, U+F80x h-130 등)이 이어지면 그 합이 바로 앞 그림 폭의 절반 이상일 때 그 그림을 `Glyphs.backgroundMarks` 로 건너뜀(음수 높이 그림은 안 그림), 예비로 꽉 찬 5배 긴 띠만(**이 띠 규칙이 도스온라인의 장착 칭호 배지도 숨긴다 — 사용자 결정 2026-12-23 "예전처럼 숨기고 빈칸 없애기": 칭호는 계속 숨기고 자리도 차지하지 않게**, 3.9.4). 채팅 줄 길게 누르기 = 그림 글자 진단 창(복사). ChatText 는 전용 글꼴·개인 사용 영역 글자를 버리지 않고 `ChatSpan.glyphs`(+`font`)로 보관 → 앱 `Glyphs.kt` 가 ImageSpan 으로 그림
  - `world/World.kt` 청크·충돌, `BlockColors`(미니맵 색), 리소스 `core/src/main/resources/jamsuham/`.
    충돌은 **블록마다 실제 게임의 충돌 상자**(v2.4.0, `Collision.boxes`): 열린 문은 얇은 판, 계단은 두 단, 울타리는 1.5칸 기둥. 예전에는 블록을 "칸 전체를 채운 기둥"으로만 알아서 열린 문도 한 칸을 통째로 막았다.
    자료 `shapes-1.21.4.bin` 은 `node tools/gen-shapes.js` 가 minecraft-data 에서 만든다 (시험이 쓰는 상태 번호 `shape-states.properties` 도 같이 나옴. 앱이 말하는 프로토콜을 올리면 스크립트의 VERSION 을 바꿔 다시 만든다).
    그대로 둔 것: 청크가 없는 곳은 벽, 표에 없는 상태 번호는 한 칸 블록, 비계는 통과
  - `world/Body.kt` 내 몸의 위치·속도와 한 틱 (v2.4.0, 서버 없이 시험할 수 있게 연결에서 떼어 냄). 실제 게임 값: 입력으로 가속(땅 0.098 / 공중 0.0196) → 속도만큼 이동 → 마찰(땅 0.546 / 공중 0.91).
    그래서 걷기는 틱당 0.2158칸까지 짧게 가속·감속하고, 서버가 준 속도대로 밀려난다 (`knock` = 엔티티 속도 0x5F·텔레포트 0x42 에 실린 속도, `push` = 폭발 0x21 의 넉백. 축마다 ±3.9, 숫자가 아니면 무시).
    빠른 속도로 얇은 문·유리판·천장을 건너뛰지 않게 0.25칸(위로는 0.5칸)씩 나눠 옮긴다 — **실제 게임보다 더 잘 지나가게 만들지 말 것**(서버가 되돌리고 핵으로 보임).
    올라서기(0.6칸)는 한 틱에 한 번뿐(빠르게 밀려도 계단 여러 단을 한꺼번에 오르지 않음). 이미 몸과 겹쳐 있는 상자(문간에 서 있는데 닫힌 문)는 옆 이동을 막지 않는다
    (`World.blocksMove` — 실제 게임과 서버가 이동을 받아 주는 규칙이 그렇다. 안 그러면 갇혀서 못 움직임. 청크가 없는 곳은 겹쳐 있어도 막는다).
    웅크리기(`sneaking`): 키 1.5, 가속 ×0.3, 땅에서는 발밑 0.6칸 안에 바닥이 없는 쪽으로 안 감. `McConnection` 은 패킷과 틱 예약만 맡는다: 발밑 청크가 없을 때 받은 속도는 버리고,
    웅크리기는 플레이어 입력 0x29(shift)와 엔티티 동작 0x28 을 함께 보낸다(1.21.6+ 서버에는 입력만, 그 전 서버에는 동작만 ViaVersion 이 넘김), 풀려는데 머리 위가 막혀 있으면 켜진 채로 두고 죽으면(막힌 자리여도) 끈다.
    서버에 마지막으로 알린 웅크림은 `sneakTold` — 로그인을 다시 받거나(프록시가 다른 서버로 옮김) 리스폰하면 꺼서 다음 틱에 다시 알린다.
    내 속도·폭발 패킷은 틱이 쉬고 있을 때만 깨운다(`wakeIfIdle`) — 올 때마다 틱을 당기면 초당 20번보다 많이 움직여 서버에 핵처럼 보인다.
    없는 것: 물·용암·사다리 오르기·거미줄·얼음, 다른 엔티티와 몸이 부딪혀 밀리는 것, 달리기.
    **`Body`·`World` 의 움직임·충돌 계산을 고치면 웹의 `cloud/…/web/walk.js` 도 같은 식으로 고칠 것** (클라우드 3.7.0 — 다르면 `cloud.yml` 이 릴리스하지 않는다)
  - `world/Doors.kt` 문 우클릭 (v2.6.0, 설계 `docs/superpowers/specs/2026-12-04-door-interaction-design.md`): `Doors.of(상태)` = 문 21종(자료 `doors-1.21.4.txt`, `node tools/gen-doors.js` 가 만듦 — 시험 상태 번호 `door-states.properties` 도 같이)의 손으로 열림(철문만 아님)·열림·윗칸,
    `DoorTargeting` = **서바이벌 리치** min(4.5, 서버의 `block_interaction_range` 속성 6 — 크리에이티브여도 4.5 를 넘지 않음, 로그인마다 4.5) 안에서 눈(1.62, 웅크림 1.27) → 누르는 점이 충돌 상자에 가리지 않는 가장 가까운 문 칸
    (상자 가운데를 향한 광선의 입구 점, 안 되면 눈에 가까운 쪽으로 한 번 더. 3.14.0 / 앱 2.12.0 부터 여럿이 닿으면 바라보는 쪽(좌우 60도) 것 먼저, 그 안에서 가까운 것 — `aimBefore`. 눈이 그 상자 안이면 그 칸은 빼고, 청크가 없는 곳은 막힘),
    `DoorRules` = 빈손 규칙(철문·웅크림은 빈 핫바 칸으로 바꿔 들고 — 안 그러면 손의 블록이 문 앞에 놓임, 웅크린 채 왼손에 아이템이면 거절.
    핫바가 가득이면 손의 아이템을 **가방 빈칸으로 잠깐 옮긴다** — 1.17 이상 서버에서만(1.16 이하는 받아들인 클릭의 결과를 보내지 않아 빈손이 됐는지 모름 → `NO_EMPTY_HOTBAR`), 이동 입력이 없을 때만(`MOVING`), 가방도 가득이면 `NO_EMPTY_SLOT`).
    `McConnection.useDoor` 는 판단은 부른 스레드에서, 보내기는 틱에서(`DoorJob`): 바꿔 들기 → 고개(그 틱의 이동 패킷에 실림, 가만히 있으면 ROT 0x1E) → 다음 틱에 다시 확인하고 `USE_ITEM_ON 0x3C`(+ 나무·구리 문이면 `SWING 0x3A`, 철문은 팔 안 휘두름, 왼손 패킷 없음)
    → 바꿔 들었으면 2틱 뒤 되돌림. 우클릭하는 틱의 이동 패킷까지 걷기가 바라보는 방향을 덮지 않는다(`lookHold`). 텔레포트·리스폰이면 그만두고 되돌림, 우클릭 뒤 200ms 는 받지 않음(`BUSY`).
    가방을 쓸 때(v2.6.0, 사용자 결정): 창 0 숫자 키 바꾸기 `CONTAINER_CLICK`(SWAP, 바뀐 칸 없음) + `CONTAINER_CLOSE 0` → 서버가 바뀐 두 칸을 보내 손이 빈 것을 본 뒤에만 고개·우클릭(1초 안에 답이 없거나
    창 0 전체를 그대로 다시 보내면(Paper 가 막을 때) 누르지 않고 알림 + `doorStashFailedAt`) → 2틱 뒤 같은 클릭으로 처음 든 칸에 되돌림. 그동안 이동 입력은 무시(인벤토리를 연 사람처럼).
    되돌릴 때 서버 메뉴가 열려 있으면 닫히고 걷지 않을 때로 미룸(`pendingUnstash`), 답을 기다리는 사이 텔레포트·리스폰이면 답을 받은 뒤 누르지 않고 되돌림(`cancelDoorJob`), 다시 로그인이면 되돌리지 않음.
    **철문도 늘 우클릭을 보낸다** — 사용자의 서버는 잠금 표지판 플러그인이 철문을 우클릭으로 열어 준다(열지 말지는 서버가 정함). 앱은 문 상태를 바꾸지 않고 서버가 보낸 블록 갱신만 반영.
    가림은 충돌 상자로만 본다(풀·횃불·표지판 너머의 문도 누를 수 있음, 드묾). 1.8~1.12 서버의 문 열림 상태는 ViaVersion 이 만든 것이라 버튼 글자가 틀릴 수 있다
  - `world/Npcs.kt` NPC 알아보기·누르기 (클라우드 3.14.0 / 앱 2.12.0, 설계 `docs/superpowers/specs/2027-01-01-npc-interaction-design.md` — 화면과 주고받는 것은 아래 클라우드 3.14.0).
    NPC 로 보는 것 (`Npcs.add`): 마네킹(변환기가 사람 모양으로 바꾼 것 — `isMannequin`) · 사람 모양 + UUID 버전 2(Citizens) · 사람 모양 + 계정 이름에 `§`(FancyNpcs) · `interaction`(보이지 않는 누르는 상자) · 주민·떠돌이 상인 · 이름표가 늘 보이는 온순한 생물.
    종류·크기는 자료 `entities-1.21.4.txt`(39종, `node tools/gen-entities.js` 가 만듦)에 있는 것만 기억한다.
    **표시가 없는 사람 모양은 진짜 사람이라 누르지 않고, 몬스터·탈것·액자는 지도에도 안 나온다 — 바꾸지 말 것** (남에게 거래 신청이 가거나 몹 탐지기가 된다). NPC 로 본 사람 모양은 처음부터 `World.players` 에 안 들어가서 "주변 N명"·움직임 소식에서도 빠진다.
    이름 = 이름표(`interaction` 은 늘 보이게 한 것만 — 숨긴 것은 플러그인이 적어 둔 번호) → 접속자 목록의 이름 → 얹혔거나 머리 위(옆 0.7칸·발에서 3.5칸까지)에 뜬 글자의 맨 위 줄(사람에게 얹힌 이름표는 뺌 — 그 사람이 떠나도 적어 둔 자리는 그대로라 남의 닉네임이 된다) → "NPC" (24자. 색 코드·그림 글자·`CIT-…`·`Mannequin` 은 뺌). 옆 0.5칸·위아래 2칸 안에 겹친 것은 하나로. 종류마다 500개까지.
    `NpcTargeting`: 눈에서 3칸(서버가 보낸 `entity_interaction_range` 속성 9 가 더 작으면 그것) 안에서, 몸의 점 11곳 가운데 벽(충돌 상자)·다른 사람·다른 생물에 가리지 않는 곳을 겨눈다. 문과 NPC 가 함께 닿으면 `aimBefore` 하나로 정한다: 바라보는 쪽(좌우 60도) → 가까운 것 → 덜 도는 쪽.
    `McConnection.useNpc`: 고개를 돌림 → 다음 틱에 **보낸 고개 그대로 곧게 보아 아직 닿을 때만** `INTERACT 0x18` 둘(누른 점 + 그냥, 주 손. 26.1+ 서버에는 변환기가 하나로 보냄), 주민·반응하는 `interaction` 이면 `SWING` 도. 그사이 움직였으면 다시 겨눈다(세 번까지 → `MOVED`, 빈 곳은 누르지 않음).
    누른 뒤 0.2초 쉬고(`BUSY`), 손에 든 것은 그대로, 문과 같은 잠금(`doorJobActive`)이라 둘을 한꺼번에 누르지 않는다. `npcTarget()` 은 문이 먼저면 null. 다시 로그인하면 주변 사람·NPC 를 비운다(엔티티 번호는 서버마다 따로).
    주민의 거래 창(메뉴 종류 19)은 아직 못 보여 드려서 바로 닫고 안내 줄. 변환기의 `always-show-original-mob-name` 은 끈다(`AppViaConfig` — 1.21.9+ 의 구리 골렘이 이름표 달린 개구리로 바뀌어 NPC 로 보였다).
    적는 것은 네트워크 스레드, 읽는 것은 화면 스레드다 → **늘어놓을(정렬) 값은 먼저 한 번 읽어 둘 것**(정렬하는 도중에 자리가 바뀌면 자바가 오류를 내서 앱이 꺼졌다). 소식 하나의 길이만큼 전부를 다시 훑는 곳도 만들지 말 것(네트워크 스레드는 모든 잠수가 같이 쓴다). 고르기는 상자 30만 개까지만 맞춰 본다(`WORK`).
    찾아보기용: `-Djamsuham.npcDump=<폴더>` 면 내 둘레 6칸의 엔티티를 5초마다 적는다(`NpcDump.kt` — 진짜 사람은 `(사람)` 으로만) → 어떤 서버의 NPC 가 위 표에 안 들면 이것으로 본다.
    **규칙을 고치면 한 줄씩 망가뜨려 시험이 잡는지 볼 것** (2027-01-01: 규칙 143곳·누르기와 연결 25곳. 남은 것은 있으나 없으나 답이 같은 것)
- `app/` — 안드로이드 UI (XML 없이 코드로 화면 구성, `Ui.kt` 도우미). minSdk 26, target/compile 36.
  모든 안드로이드 버전에서 화면 끝까지 그리고 바·화면 구멍·키보드만큼 띄운다(`Ui.setupWindow` — `WindowCompat.enableEdgeToEdge`, v2.8.2. Play Console 의 "일부 사용자에게는 더 넓은 화면이 표시되지 않을 수 있습니다" 때문. 호출을 R8 이 합치지 않게 `proguard-rules.pro` 에서 둔다)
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

## 클라우드 잠수 (cloud/, v2.0.0~)
- 구조: **`cloud/`** = 서버 컴퓨터에서 도는 JVM 프로그램(core 의 `AfkSession` 을 그대로 씀) + 웹 화면(`cloud/src/main/resources/web/` index.html·app.js·style.css, 빌드 도구 없는 순수 JS).
  웹·앱은 REST + SSE(`/api/events`)로 같은 잠수를 보고 조작한다. 웹 서버는 자바 기본 `com.sun.net.httpserver` (추가 라이브러리 없음 — Jetty 는 이 환경에서 메이븐 429 로 못 받았음). 설치·운영 문서 `docs/CLOUD.md`
- 주고받는 JSON 은 **`core/cloud/Wire.kt`** 하나로 서버가 만들고 앱이 읽는다(웹 app.js 는 같은 키를 손으로 맞춤 — 키를 바꾸면 함께 고칠 것, `Wire.API` 번호).
  앱 쪽 통신은 `core/cloud/CloudClient.kt`(`CloudStream` 재연결 포함) → PC 하네스 `cloud` 모드로 실제 서버에 붙여 검증한다 (앱은 이 환경에서 못 돌리므로)
- 서버 파일: `Http.kt`(라우팅·인증: 웹=HttpOnly 쿠키+`X-Jamsu` 헤더, 앱=Bearer / SSE / 정적 파일), `Sessions.kt`(계정별 `AccountHub`·`SessionBox`, 시작·끊기·재시작 시 이어 접속, `Presence`),
  `MsAuth.kt`(웹=기기 코드 로그인, 앱=로그인 정보 넘겨받기 `login/transfer` — v3 에서는 `publicUrl` 이 비었을 때만 기기 코드, `login/transfer` 는 410 `use_web`, 접속 때 토큰 갱신), `DataStore.kt`(JSON 파일·`Premium` = data/premium.txt 무료 이용권 명단), `NetGuard.kt`(내부망 주소 차단), `Util.kt`(`Vault` AES-GCM)
- **중복 접속 규칙 (2.9.0 / 3.11.0 에서 없어짐 — 지금은 아래 "앱 연동" 의 자리 규칙. 이 줄은 예전 앱의 이야기)** (계정 UUID + `Wire.addressKey(주소)` 기준): 클라우드 잠수 중 → 폰 직접 잠수 차단(앱 `BaseActivity.startServer` 가 `CloudHub.elsewhere` 확인) /
  폰 직접 잠수 중(`AfkService` 가 1분마다 `CloudHub.reportLocal`, TTL 150초) → 클라우드 시작 409 `in_use` / PC 게임이 들어와 밀려남(`SessionListener.onDuplicateLogin`) → 30분 동안 "other" 표시, 다시 시작하면 확인(`force`).
  PC 게임 자체는 막을 수 없음(FastPack 이 접속 전에 클라우드에 묻게 하면 가능 — 미구현)
- **같은 IP 문제**: 프록시로 계정마다 IP 를 바꾸는 우회는 만들지 않기로 함(서버 규칙 회피). 대신 `maxAccountsPerTarget`(기본 3, **한 회원이 한 서버에 넣는 계정 수 — 회원마다 셈**, 3.6.4)·`targetLimits`(그 서버의 **클라우드 전체 상한**, 적은 서버만)로 제한하고, 운영진 허용을 받은 서버는 `targetLimits` 를 허용받은 수로 적는다
  **3.11.1 부터는 허락받은 서버만 연다** (`allowedTargets`, 처음 값 `dose.kr` — 아래 클라우드 3.11.1)
- **접속용 서버 = 멀티 노드 (v2.1.0)**: 같은 프로그램을 `jamsu-cloud worker [worker.properties]` 로 띄우면 본 서버(`workerPort`)에 **먼저 연결해** 잠수를 대신 돌린다. 운영 안내 `docs/CLOUD.md` 16번, 설계 `docs/superpowers/specs/2026-11-27-cloud-multinode-design.md`
  - `Runner.kt`: 실행 경계 `Runner`/`RunHandle`/`LaunchHooks`, `LocalRunner`(본 서버 내장 = id `local`, 접속용 서버도 이것으로 돌림), `Scheduler`(배정: 같은 MC 서버에 가장 적게 들어간 곳 → 남은 자리 비율 → 내장), `ReplaceBudget`(잠수마다 다시 배정 10분에 3번)
  - `link/LinkCrypto.kt`(비밀키 `data/worker.key` 로 서로 확인(HMAC) + 연결마다 HKDF 키, AES-256-GCM, 프레임 번호는 보내지 않음), `link/LinkNet.kt`(네티, 프레임 4MB(인증 전에는 16KB), 5초 ping·15초 무응답 끊김, 실패(버전이 다른 hello 포함) 10번/분 → 10분 차단, 거절은 본 서버 로그에도 `[노드] 거절`. 받은 내용 하나를 처리하다 난 오류로는 연결을 끊지 않음 — 끊는 것은 풀 수 없는 프레임뿐),
    `link/MasterLink.kt`(`RemoteRunner`: 자기에게 배정된 실행의 소식·토큰 요청만 받음, `bye` 뒤의 소식은 버림, 붙이다 오류가 나면 실행기 목록에서 뺌), `link/Worker.kt`(접속용 서버: 로그인 정보·자리는 접속 때마다 본 서버에 되묻고 디스크에 안 둠, **본 서버 연결을 잃으면 잠수를 모두 끊음**.
    접속자·체력·인벤토리는 올 때마다 보내지 않고 최근 값만 모아(`snaps`) 1초(접속자는 2초)마다 보냄 — 상태 소식 앞에서는 먼저 비움. **끄는 중(`stopping`)에는 소식을 보내지 않음**: 엔진이 내는 "끊었습니다" 가 본 서버에 가면 사용자가 끊은 것으로 처리돼 다른 곳으로 옮겨지지 않는다. 본 서버의 `주소:workerPort` 는 접속 대상으로 받지 않음)
  - `Sessions.kt`: 접속용 서버가 끊기면 `runnerLost` → 30초 뒤(`-Djamsu.replaceDelayMs`) 다른 곳에 2초 간격으로 다시 배정(`placeQueued`), 자리 없으면 10초마다(`queueRetryMs`) 다시 보고 10분(`queueMaxMs`) 뒤 보류(`parked`, "잠수 중" 표시 유지 → 접속용 서버가 붙거나 다시 켜면 이어서).
    대기 중(`queued`)은 잠수 수에 세지 않음. 직접 시작은 자리가 없으면 기다리지 않고 거절.
    끊기를 시켰는데(`stopAsked`) 그 말이 닿기 전에 접속용 서버가 끊기면 다시 배정하지 않고 멈춤. 정상 종료(`bye`)로 옮긴 것은 `ReplaceBudget` 에 세지 않음. 끊긴 잠수 정리는 잠수마다 따로(`lostRun`, 하나가 실패해도 나머지 계속). 로그인 정보는 지금 도는 실행(`box.gen` 일치 + 활성 상태)에만 줌
  - **원칙: 서버별 자리 수는 노드를 늘려도 본 서버가 센다** — `targetLimits` 는 모든 노드의 합계, `maxAccountsPerTarget` 은 회원마다(3.6.4 사용자 결정 — 그 전에는 회원까지 합친 전체 합계였다). 노드·IP 별로 따로 세게 바꾸지 말 것 — IP 를 나눠 제한을 피하는 용도가 됨. 사용자·잠수를 특정 노드에 고정하는 설정도 없음
  - core·app·웹은 그대로 (`Wire.API` 변화 없음). 설정을 안 바꾸면 한 대짜리 설치는 전과 같게 동작 (`localWorker=true`, `workerPort=0`)
  - 시험: `harness sched`(13)·`harness linkcrypto`(12)·`harness linknet`(10, 접속용 서버 포트의 인증 전 방어: 프레임 한도 16KB → 인증 뒤 4MB, 잘못된 접속·버전이 다른 접속 차단, 처리 중 오류에도 연결 유지, 15초 무응답 끊김)·`harness nodeunit`(46, 가짜 실행기 `FakeRunner` 로 본 서버 `SessionManager`·접속용 서버 `Worker` 의 판단만: 조작(3.1.0 — 웅크리기 유지·사용·버리기·잠금·문·미끄러지는 동안 위치), 닿지 않은 끊기, 정리 중 오류, 다시 배정 횟수, 로그인 정보, 모아 보내기, 끌 때) 는 서버 없이. `harness cloudnode <jamsu-cloud 설치 폴더> <stay포트> <walk포트>`(35, 약 6분, `NODE_VERBOSE=1` 이면 각 프로세스 로그)는
    본 서버 1(18790, 링크 18791) + 접속용 서버 2 를 스스로 띄우고 프로세스를 강제로 죽여 본다. **한 PC 안에서만 확인함 — 실제 다른 컴퓨터·다른 IP 로는 아직 안 돌려 봄.** 본 서버를 정상 종료(Ctrl+C)할 때의 순서는 시험이 없음(윈도우에서 신호를 못 보냄)
- 앱: `CloudHub`·`CloudSection`·`ServerEntry.cloud` 는 2.9.0 에서 새로 썼다 — 아래 "앱 연동 (3.11.0)".
  `SessionHub.activeIds()/anyActive` 는 **폰 잠수만**(서비스·알림·이어서 잠수·무료 동시 제한), `isActive` 는 둘 다.
- **웹 이동 (v2.0.1 — 3.7.0 부터 웹은 입력 녹음으로 걷는다. 아래 방식은 새로고침하지 않은 예전 화면과 `CloudClient.move` 만)**: `POST /api/servers/{id}/move {east, south, jump}` → `SessionManager.move` 가 `setStick`·`setMovement(16)`. 입력은 1.5초만 유효(`MOVE_HOLD_MS`) → 화면이 누르는 동안 0.45초마다 다시 보냄,
  끊기면 `moveTick`(0.25초)이 멈춤. 위치는 `pos` 이벤트(`Wire.Pos`, 소수 1자리). 웹은 이동 탭(조이스틱·점프·WASD), 메뉴 창의 "＋ 자동 클릭에 추가"(`addRule`). 앱 쪽은 `CloudClient.move` 만 있고 화면에는 안 붙임
- 시험: 시험 MC 서버 2개(`stay`, `dupe`) + 클라우드 서버(`JAVA_OPTS=-Djamsu.devLogin=true`, 설정 `premiumMode=open allowPrivateTargets=true maxAccountsPerTarget=2`)를 띄우고
  `harness cloud http://127.0.0.1:<포트> <stay포트> <dupe포트> [walk포트] [door포트]` (walk 까지 41개, `door` 장면 포트까지 52개 항목), 서버 없이 `harness wire`(JSON 왕복 15개)·`harness chatlimit`(악의적 채팅 한도 10개).
  웹은 `node tools/test-server/cloud/web-test.js <스크린샷 폴더> [walk포트]` (Playwright, 주소 127.0.0.1:18787 고정, 닉네임 시험 로그인 — `-Djamsu.devLogin=true` 일 때만 보임. walk 까지 27개 항목).
  폰·태블릿 터치는 `node tools/test-server/cloud/web-touch-test.js <스크린샷 폴더> <walk포트>` (Galaxy S9+·Galaxy Tab S4 흉내, 조이스틱+점프 동시 터치. 2026-12-08 3.1.0 에서 다시 돌려 36/36 —
  웅크리기 버튼·문 버튼 포함). 실제 폰 브라우저에서는 아직 안 봄 — 주소창 때문에 아래쪽 입력창이 가려지면 `#main` 높이를 `100dvh` 로
- 보안 검토(2026-11-27, 별도 에이전트)에서 고친 것: 채팅 해석 한도(`ChatText` Budget: 노드 2만·글자 6만·깊이 48, 400KB 넘는 JSON 은 해석 안 함), 메뉴 칸 256·접속자 2000·청크 상한(`World.maxChunks`, 클라우드는 200),
  줄 24KB·이벤트 600KB 상한, 접속자 IP 는 설정한 헤더 하나만(`clientIpHeader`, IPv6 는 /64 로 묶음), 기기 코드 로그인은 시작한 브라우저에 쿠키로 묶고 결과 확인을 POST 로,
  안 쓰는 로그인 요청 45초 뒤 정리, 실시간 연결 깨우기·강제 닫기·전체 450개 상한, 로그인 정보 넘겨받을 때 갱신 토큰부터 전체 재발급 + 접속 때 UUID 대조, 새 기기 알림·기기별 로그아웃,
  프리미엄 종료 7일 뒤 정보 삭제, NetGuard(자기 주소·같은 IPv6 대역·주소 글자 검사·실제 IP 기준 자리 수).
  남은 약점(문서에 적음): 기기 코드 방식 자체의 피싱 가능성(인증 코드+PKCE 로 바꾸려면 Azure 앱에 웹 리디렉션 주소 등록 필요), 닉네임으로 준 프리미엄은 닉네임을 넘겨받은 사람에게 넘어감, 윈도우에서 data 폴더 권한
  빌드: `./gradlew -p tools/corebuild :cloud:installDist` → `cloud/build/install/jamsu-cloud/bin/jamsu-cloud <설정파일>`. 주의: 서버가 켜진 채 installDist 하면 jar 가 바뀌어 응답이 깨진다(끄고 빌드)
- 실제 마이크로소프트 로그인(기기 코드·넘겨받기)은 이 환경에서 시험 못 함(MS 서버 막힘) → 사용자가 서버를 띄운 뒤 확인 필요
- CI (v3~): 클라우드는 `.github/workflows/cloud.yml` 이 `cloud-N` 릴리스(`--latest=false` + `jamsu-cloud.zip.sha256`)로 올린다 — **`build.yml` 은 `jamsu-cloud.zip` 을 더 만들지 않는다**. 앱이 붙는 주소는 저장소 변수 `CLOUD_URL`, 없으면 `https://jamsucraft.com` (2.9.0~)
- **zip 안의 안내문 (v2.1.1)**: 원본은 `cloud/guide/README.txt`(처음 설치하는 운영자용 순서 안내 + 자주 겪는 문제)·`cloud/guide/ASK-CLAUDE.txt`(클로드에 붙여 넣는 질문지의 머리말).
  `cloud/build.gradle.kts` 의 `writeGuide` 가 CRLF + UTF-8 BOM 으로 바꾸고(옛 메모장 대비) `@VERSION@` 을 채워 zip 에 `README.txt`·`ASK-CLAUDE.txt`(머리말 + README + docs/CLOUD.md 전문)·`docs/CLOUD.md` 로 넣는다.
  README 는 로그·화면 문구를 그대로 인용하므로 **그 문구·명령·설정 이름을 바꾸면 `cloud/guide/README.txt` 도 같이 고칠 것** (docs/CLOUD.md 는 자동으로 따라 들어감)
- **v1.7.1 로그인 버그(수정됨 v2.0.0)**: `JavaAuthManager.create(client).login(msaToken)` 에 `.msaApplicationConfig(msaConfig)` 를 안 넘겨 자체 client ID 토큰이 공식 런처 설정으로 처리됨 → 새 계정 추가 실패 가능. 지금은 넘김 (클라우드 `MsAuth` 도 동일)

## 클라우드 v3 웹 서비스 (cloud/, `jamsucloud.version` 3.0.0~, 2026-12-08 앱 v2.7.1 과 함께 main 에 합침 — 설계 `docs/superpowers/specs/2026-12-05-web-version-design.md`)
- 웹 전용 Azure 앱 "Jamsucraft Web"(client ID·진행 상황은 `docs/MS_LOGIN.md` 웹 절): 2026-12-08 Mojang 승인, 내 PC(`localhost:18800`)에서 실제 로그인이 끝까지 됨 — 비밀값 없는 공개 클라이언트로 된다(Task 5b 는 만들지 않음). 2026-12-08 노트북 운영 시작: `https://jamsucraft.com`(Cloudflare 에서 산 도메인 + Cloudflare 터널, 포트포워딩 없음), 노트북 `/opt/jamsu-cloud` + systemd `jamsu-cloud`, 같은 플랫폼에 https 돌아올 주소를 넣어 실제 주소에서도 로그인됨.
  **앱과 웹의 연동(앱의 서버 목록·설정)은 앱 단계에서 따로 설계해 함께 한다** (2026-12-08 오전 "그냥 이대로 내자. 연동하지 말고" → 같은 날 오후 사용자가 다시 정함: "앱에 추가할때 아까 그냥 건너뛰었는데 웹 연동도 걍 같이하자. 앱에서 들어가있으면 웹에서 연결끊고 들어가게 할 수 있게 하거나, 기본적 설정으로 되어있게 하거나.. 결제는 웹에서만 가능하고, 앱에서는 안되게 해서 유료화 정책은 피하고". 순서(2026-12-08 저녁 사용자가 다시 정함 — "1번은 웹 6단계 설정 끝나고 진행하고 2번부터 5번까지 진행 완료되면 1번 -> 6번 진행하는식으로 할까?"): 웹 자동완성(3.0.1) → 노트북 백업 → 웹 2~6단계(3.1.0 조작 → 3.2.0 3단 화면·새 버전 알림 → 3.3.0 채팅 → 3.4.0 지도 → 3.5.0 칭호 그림 → 3.6.0 설정) → 앱 단계(연동 포함 — 웹 설정이 생긴 뒤라 무엇을 맞출지 한 번에 정함) → 자동결제. 웹 3.2.0~3.6.0 은 한 브랜치(`web-layout`)에서 이어서 만들고 **끝에 한 번만 릴리스**(`cloud-5` = 3.6.0, **2026-12-09 릴리스함**(3.6.1 메뉴 창 고침 = `cloud-6`, 3.6.2 지도 이어 그리기·4칸 화면 = `cloud-7`, 3.6.3 가로 태블릿 지도·서버 머리 줄 = `cloud-8`, 3.6.4 같은 서버 자리 수를 회원마다 = `cloud-9`, 3.7.0 누르는 즉시 걷기·채팅 밑줄·얇은 글씨 = `cloud-10` 2026-12-12, 3.8.0 로비에서 돌아가기·패치노트·폰 확대 막기 = `cloud-11` 2026-12-13, 3.9.0 자잘한 불편·운영 화면·관리자 = `cloud-12` 2026-12-17, 3.9.1 26.4·26.4.1 서버·마이크로소프트 로그인 고침(`JavaXsts`) = `cloud-14` 2026-12-22 — `cloud-13` 번호는 브랜치에서 돌린 시험 실행이 썼다, 3.9.2 칭호 앞 그림 겹쳐 그리기 = `cloud-15` 2026-12-23, 3.9.3 칭호 앞 그림과 칭호 사이·진단 글 끝까지 = `cloud-16` 2026-12-23, 3.9.4 숨기는 칭호가 남기던 빈칸 = `cloud-17` 2026-12-23, 3.9.5 서버 메뉴(☰) = `cloud-18` 2026-12-23, 3.9.6 도스온라인 서버 창 = `cloud-19` 2026-12-23, 3.11.0 게임·앱 연결(3.10.0 포함) = `cloud-22` 2026-12-24 — `cloud-20`·`cloud-21` 번호는 브랜치에서 돌린 시험 실행이 썼다, 3.11.1 허락받은 서버만·버전 자동 감지·모드는 누구나 = `cloud-23` 2026-12-24, 3.11.2 Play 판에도 연결·앱에서 게임 코드·첫 동의 창·대신 탈퇴 = `cloud-24` 2026-12-24, 3.12.0 폰마다 들어가고 나가기 = `cloud-25` 2026-12-25, 3.12.1 웹에 이용권 남은 날 = `cloud-27` 2026-12-29, 3.14.0 건의·문의 창(3.13.0 포함)과 NPC 누르기 = `cloud-28` 2027-01-02) **→ 앱 단계(연동)와 마인크래프트 모드는 3.11.0 에서 함께 했다. 웹 자동결제는 사용자가 미뤘다(2026-12-24)** — 2026-12-08 밤 사용자: "3.6.0 설정까지 그냥 한번에 진행해봐 … 한번에 바꿔도 문제 없을것같은데?" → 물음에 "끝에 한 번만 릴리스"), 그 밖에는 단계마다 내보낸다. 그동안 앱에 급한 수정·Play 일이 생기면 중간에 끼운다. 앱에는 결제 화면·가격·웹 결제 안내를 넣지 않고, Play 데이터 보안 신고·개인정보처리방침이 바뀐다). 약관·방침 4쪽은 초안 그대로 냄(법률 검토 없음, 사용자 결정)
- 24시간 노트북(리눅스)에서 도는 유료 웹 서비스. **회원**(`MemberRec`, `data/members/`)이 마인크래프트 계정 여러 개(`maxAccountsPerMember`)를 연결하고, 서버 목록·이용 기간은 회원의 것. 설정 이름: `publicUrl`·`admins`·`maxSessionsPerMember`·`maxServersPerMember`(예전 `…PerAccount` 도 읽음, 새 이름이 이김)·`maxAccountsPerMember`·`lapseDeleteDays`.
  **`Wire.API` 1·`LinkCrypto.LINK_VERSION`·`CloudEntry` 는 그대로**(3.0.0 때 — `LINK_VERSION` 은 3.1.0 에서 2, 3.4.0 에서 3, 3.7.0 에서 4. 서버별 계정은 `CloudEntry` 밖). 예전 앱(2.8.3 이하)의 클라우드 연결은 v3 에서 안 됨(`login/transfer` 410 `use_web`) — 2.9.0 부터는 웹에서 만든 코드로 연결한다(3.11.0)
- 새 파일: `CloudApp.kt`(부품 조립·켜기 순서: `Migration.run` → `license.recover` → `deposits.recover` → 웹 → 링크 → `resumeAtBoot`, `Main` 과 하네스가 같이 씀), `Migration.kt`(v2→v3, `data/backup-v2-*` 남김), `Members.kt`(로그인·계정 연결·옮기기·해제·탈퇴·약관),
  `LoginFlow.kt`·`HttpLogin.kt`(돌아오는 방식 로그인: 인증 코드+PKCE+state, 공개 클라이언트), `Site.kt`(판매 설정 `site.json`), `Ledger.kt`(`ledger.jsonl` 덧붙이기+fsync)·`Keys.kt`(`keys.json`)·`License.kt`(기간 판단·변경, 잠금 하나)·`Deposits.kt`(`deposits.json`),
  `HttpLicense.kt`·`HttpAdmin.kt`(이용권·입금 / 운영자 API). 웹은 ES 모듈로 나눔(`web/*.js`: ui·state·api·login·chat·move·session·account·main·terms·license·admin·legal) + 약관·방침 html 4개.
  로그 줄 `로그인: 이름 (uuid)` 의 UUID 를 `admins=` 에 넣어 운영자(3.9.0 부터 '주인')가 된다 — 도와줄 관리자는 화면에서 추가한다. 켜는 로그 순서: 버전 줄 → (v3 데이터 옮기기·이어서 접속) → 설정 파일/데이터 폴더/웹 주소 → 경고 → `계정 N개` (README.txt 가 이 문구를 인용 — 바꾸면 같이 고칠 것)
- 새 하네스 모드(서버 없이): `members`(16)·`license`(44)·`webapi`(192: 회원·로그인·약관·키·입금·운영자·관리자·조작·채팅 기록·차단·지도·웨이포인트·화면 설정 경로)·`chatlog`(19, 3.3.0)·`mapgrid`(29, 3.4.0)·`packweb`(36, 3.5.0)·`tape`(27, 3.7.0)·`near`(20, 3.7.0). `cloud.yml` 이 `wire chatlimit sched linkcrypto linknet nodeunit members license feedback feedbackapp webapi gamelink applink phonelink chatlog mapgrid packweb packfix glyphrun tape near npcs goback version kex26 dialognote dialogclicks` 와 걷기 견주기(`harness walktrace` → `walk-test.mjs` → `steer-test.mjs`·`follow-test.mjs` → `harness pilot`, 3.11.0)·웹 그림 글자 규칙(`glyphs-test.mjs`, 3.9.2 부터)이 모두 통과해야 릴리스한다. 웹: `tools/test-server/cloud/web-admin-test.js`(70, `stay` 포트를 둘째 인자로)·`web-ui-test.js`(54)·`web-login-test.js`(17, 가짜 마이크로소프트를 다녀오는 돌아오는 로그인 — 띄우는 법은 파일 머리말)
- **채팅 자동완성 (3.0.1, 설계 `docs/superpowers/specs/2026-12-08-web-autocomplete-design.md`)**: 치다가 0.25초 멈추면 저절로 — `/` 로 시작하면 마인크래프트 서버의 명령어 추천(`POST servers/{id}/suggest`, 저절로일 때는 오류를 알리지 않음), 그 추천이 비었고 글에 공백이 있으면(인자 자리) 접속자 닉네임(1글자부터), 일반 채팅은 마지막 단어를 접속자 닉네임으로(2글자부터). Tab = 떠 있는 첫 추천 적용, 없으면 바로 묻기(0글자부터, 한글 조합 중에는 무시). 늦게 온 답은 요청 번호·입력값·고른 서버로 버린다. 판단은 `web/complete.js`(`playerCompletion`·`applyCompletion`, 범위 규칙은 엔진 `CommandSuggestions.apply` 와 같음) → `node tools/test-server/cloud/complete-test.mjs`(21, CI 에는 없음), 화면은 `web-test.js` 의 자동완성 항목(전체 43 — 바닥글 버전 둘·조작(3.1.0) 포함, 0.25초 안에 보내기·▲▼·Tab 을 했을 때 기다리던 자동 추천을 버리는 것 포함, `cancelSuggest`). 앱의 닉네임 자동완성은 앱 단계에서
- **버전 표시 (3.0.2)**: 웹 화면 바닥글 줄(공식 제품 아님 안내)의 오른쪽 끝에 작게 `v<서버 버전>`(`.foot-ver`, 로그인 화면·본 화면 바닥글 둘 다, `GET info` 의 version — 3.0.2 는 화면 구석에 따로 띄웠고 바닥글 안으로 옮긴 것은 다음 릴리스부터, 사용자 요청 "이 배너에 오른쪽 끝에 박아놓으라는 소리였는데"). Cloudflare 앞에서는 대시보드의 Browser Cache TTL 을 **Respect Existing Headers** 로 둘 것: 기본값 4시간이면 서버가 보내는 `no-cache` 를 `max-age=14400` 으로 덮어써서 업데이트 뒤에도 브라우저가 옛 js·css 를 쓴다 (2026-12-08 jamsucraft.com 에서 확인, `docs/CLOUD.md` 6번·README 8번·자주 겪는 문제)
- **조작 (3.1.0, 계획 `docs/superpowers/plans/2026-12-08-web-phase2-controls.md` — 스펙 2단계를 사용자 결정으로 조작 3.1.0 / 3단 화면 3.2.0 으로 나눔)**:
  REST: `POST servers/{id}/move` 에 `sneak`(켜 둔 동안 화면이 0.45초마다 다시 보내고, 1.5초 소식이 없으면 서버가 풂 — 따로 된 sneak 경로는 만들지 않음),
  `POST servers/{id}/door` → `{result, check, iron}`(엔진 `DoorUse` 이름 + `NOT_ONLINE`·`NO_ANSWER`. 보냈으면 1.5초 뒤 확인 `stash_failed`·`not_opened`·`not_closed` — 앱 `MapPanel.checkDoorLater` 와 같은 판단, 내장 실행기 `LocalHandle.useDoor`),
  `POST servers/{id}/inventory/use|drop|lock {slot, item[, all|on]}`(화면이 본 아이템 id 와 지금 칸이 다르면 409 `changed`, 잠근 아이템 버리기 `locked`, 메뉴가 열려 있으면 버리기 `menu_open`, 접속 중이 아니면 `not_online`, 없는 서버 404).
  버리기 잠금 열쇠는 서버가 `ItemNames.lockKey` 로 만들어(256자를 넘으면 `#`+SHA-256 — `boundedLockKey`, 이름은 마인크래프트 서버가 정해 수만 자도 됨. 읽을 때 넘는 열쇠는 버림) 회원의 서버 파일 `locks`(서버마다 200개, 서버를 지우면 같이 지움)에 두고, 화면은 인벤토리 소식·스냅샷의 `locked`(칸 번호)로만 안다.
  SSE `door {sid, door}` = 손이 닿는 문(`open`·`close`·`ironOpen`·`ironClose`·null, 움직이는 동안 0.25초·그 밖에는 구독자가 있을 때 1초마다 봄, 스냅샷에도 `door`).
  실행 경계 `RunHandle` 에 `setSneak`·`doorAim`·`useDoor`·`useItem`·`dropItem` → **`LinkCrypto.LINK_VERSION` 2** (접속용 서버도 3.1.0 으로 같이 올려야 붙는다). `Wire.API` 는 그대로 1.
  손을 뗀 뒤에도 몸이 미끄러지는(관성·공중) 동안은 위치를 0.25초마다 알린다(`moveTick` 이 위치가 그대로일 때 뺌 — 예전에는 바로 빼서 마지막 위치가 1초 주기로만 보였다).
  웹: 키는 어느 탭에서든·글자가 아니라 자리(`ev.code`)로(맥 한글 입력 상태에서도 WASD·F, 입력칸·창·한글 조합 중 제외, 채팅 칸 Esc = 빠져나오기, 탭을 바꿔도 안 멈춤, 창을 떠나거나 서버를 바꾸면 모두 뗀 것으로), 마우스·키보드 기기(`(hover: hover) and (pointer: fine)`)는 조이스틱·점프 대신 키 안내 + Shift 웅크리기(누르는 동안)·F 문,
  이동 탭 [웅크리기](눌러서 켜고 끔)·[문 버튼](앱과 같은 글자·결과 문구), 새 탭 [인벤토리](`web/inventory.js`, 앱 `InventoryPanel` 과 같은 묶음·문구). 끊기면 엔진이 인벤토리를 비우므로 탭에는 빈 안내만 남는다.
  시험: `nodeunit` 46·`webapi` 123·`cloud` 52(문 장면 `door.js` 가 웅크림을 `SNEAK on/off` 로 돌려줌)·`web-test.js` 43(데스크톱 = 키보드 방식이라 조이스틱 끌기 대신 W 키, 한글 입력 상태의 키 자리)·`web-touch-test.js` 36
- **3단 화면·새 버전 알림 (3.2.0, 계획 `docs/superpowers/plans/2026-12-08-web-phase2-layout.md`, 결정 `…-layout-decisions.md`)**: 760px(3.6.2 부터 900px) 보다 넓으면 서버 목록 | 채팅 | 오른쪽 칸(지도 자리 = 이동 패널 / 상태 / 아래 탭 [접속자][인벤토리]), 위 탭 줄은 좁은 화면에서만.
  DOM 은 하나 — 좁은 화면은 `#rightcol`·`#right-low`·`.side-box` 를 `display: contents` 로 풀어 예전 한 칸 + 위 탭. 보이는지는 `session.js` `shown(name)`(실시간 소식의 그리기 조건도 이것 — 넓은 화면은 접속자·인벤토리 칸이 늘 보이므로 상태 소식에도 다시 그림), 화면 모양이 바뀌면 `showTab(state.tab)` 만(채팅은 다시 그리지 않아 읽던 자리 그대로).
  칸 사이 막대 셋(`layout.js` — 끌기 = 잡은 때 크기 + 움직인 거리, 두 번 누르면 기본값, 오른쪽 칸은 170px 밑으로 밀면 접힘 → `#reopen` "◀ 지도·상태", 한도는 설계 6.6 의 시안 값). 크기는 `localStorage['jamsu_layout']` {side,right,map} → `#main` 의 CSS 변수 `--side`·`--right`·`--map`(좁은 화면은 지움, 숫자가 아니거나 음수면 기본값, 창에 안 맞으면 보여 주는 크기만 줄임). 창·알림 줄로 칸 높이가 바뀌면 ResizeObserver 가 다음 그림에서 다시 맞춘다.
  새 버전 알림(`version.js`): 처음 받은 `GET info` 의 version 을 `state.version` 에 두고 SSE hello·창으로 돌아올 때(visibilitychange) 다시 물어 다르면 위 줄 아래 `#update-bar` [새로고침](저절로는 안 함, 실패하면 조용히). 인벤토리는 고른 서버·언어·접속 여부·인벤토리·잠금이 그대로면 다시 그리지 않는다.
  서버(Kotlin)는 그대로. 시험: `web-test.js` 61·`web-touch-test.js` 54(세 번째 기기 = 가로 태블릿, 3단 터치)
- **채팅 (3.3.0, 계획 `docs/superpowers/plans/2026-12-08-web-phase3-chat.md`, 결정 `…-chat-decisions.md`)**: 웹 검색 칸은 만들지 않았다 — 찾기는 브라우저의 Ctrl+F (사용자 결정: "근데 웹 채팅검색은 CTRL + F로도 되는거 아니야? 그러면 만들 필요 없을것같은데?").
  채팅 기록 `ChatLogs.kt`: `data/chatlogs/<회원 id>/<서버 id>/<yyyy-MM-dd>.txt`(한국 날짜, 줄 모양은 앱 `ChatLog` 와 같은 `[HH:mm:ss] ` + 안내 `* `·오류 `! `), 서버마다 켬(`ServersFile.chatLog`, 기본 꺼짐), 30일·서버마다 하루 10MB(넘으면 멈춤 안내 한 줄)·회원 합계 300MB(한 시간마다 하는 정리에서 넘었으면 가장 오래된 날짜부터 — 정리 사이에는 넘을 수 있음).
  줄은 모아 두었다가 전용 스레드 `jamsu-chatlog` 가 1초마다 적고 1시간마다 정리한다. 서버 지우기·기간 끝 7일 정리(`wipeServers`)·탈퇴 때 밀린 줄까지 지운다. REST `GET|POST|DELETE servers/{id}/chatlogs`·`GET servers/{id}/chatlogs/{date}`(읽을 때 밀린 줄을 먼저 적음).
  차단은 회원 단위 `ServersFile.blocks`(`BlockRec` 이름·uuid·시각, 500명, 서버를 지우거나 기간 끝 정리에도 남고 탈퇴하면 지움): `GET blocks`·`POST blocks {name, uuid?}`·`POST blocks/remove {name}`, SSE `blocks`·`hello.blocks`.
  서버가 새 채팅 줄을 거르고(`addLine` — 보내지도 버퍼·채팅 기록에 남기지도 않음, 쓴 사람 판단은 엔진 `ChatAuthor`) 차단하는 순간 버퍼의 그 사람 줄도 지운다. 이미 적은 채팅 기록 파일은 그대로.
  웹이 보낸 채팅은 `나: …` 안내 줄로 남고(비밀번호 명령어는 `CommandPrivacy.mask`), 답의 `sensitive` 면 웹이 입력 기록(↑)에 안 남긴다. 접속자는 500명까지 엔진 순서대로(웹이 다시 정렬하지 않음). 서버 기록에는 채팅 내용·차단한 닉네임·기록 날짜를 찍지 않는다(`routeForLog`).
  웹: 브라우저에 서버마다 1만 줄(`chat.js` `MAX_LINES`) + 읽던 자리 고정(앞 줄이 빠질 때·창 크기·화면 모양·다시 연결), 누르는 채팅(`run_command` 는 "/" 로 시작할 때만 확인 창 뒤 보냄, 아니면 입력칸 — 엔진 `ClickRules` 와 같음),
  줄 메뉴 `linemenu.js`(오른쪽 클릭·0.5초 길게 누르기: 복사·이 채팅 신고·이 채팅 숨기기·쓴 사람 차단. 길게 누른 손가락을 뗄 때 `preventDefault` 하지 않으면 크롬이 뗀 자리 — 방금 연 창 — 에 클릭을 보낸다), `author.js`(엔진 `ChatAuthor` 를 그대로 옮김),
  `blocks.js`(접속자 줄 [차단]/[해제]·[신고], 계정 창 '차단한 사용자'), `report.js`(신고 = 내용을 채운 mailto 메일 창, 받는 주소는 판매 설정의 사업자 이메일 → 없으면 jamsucraft@naver.com, 서버는 받지 않음), `chatlog.js`(머리 줄 [기록]: 켜기·날짜별 보기(앞 2백만 자)·.txt 내려받기·모두 지우기).
  개인정보처리방침 2판 + **`TERMS_VERSION` 2** → 업데이트하면 모든 회원이 다음 접속 때 다시 동의한다(나이도 다시 고른다). 방침의 시행일은 릴리스한 날 2026-12-09(`cloud-5`).
  시험: `chatlog` 19(CI)·`webapi` 128·`license` 43·`nodeunit` 57, `web-test.js` 83·`web-touch-test.js` 57(길게 누르기)·`node tools/test-server/cloud/author-test.mjs` 26(CI 에는 없음). 시험 MC 서버 `stay` 장면에 채팅 명령 `flood N`·`say 이름 글`·`click2`(3.6.1 에 `menu [제목]`·`menuclose`).
  마지막 검토(별도 검토자)에서 고친 것: 쓴 사람 판단은 줄 앞 256자만 본다(`ChatAuthor` 의 `AUTHOR_SCAN` — 악의적으로 긴 줄이 네트워크 스레드를 붙잡지 않게. 폰 엔진의 `insideBrackets` 는 앱 단계에서), 약관 버전이 오른 뒤 열려 있던 창은 실시간 연결이 403 `terms_required` 로 닫히면 `GET me` 를 보고 새로 불러와 동의 창(예전에는 1.5초마다 다시 붙기만 되풀이 — 업데이트하는 순간 열려 있는 3.1.0 이하 화면에는 이것이 없으므로 **릴리스 글에 "열려 있던 웹 창은 새로고침해야 약관 동의 창이 뜹니다"**), 받은 줄을 지우는 기준은 실시간 소식(hello·blocks)으로만(`applied` — 차단의 답이 그 사람의 줄보다 먼저 오면 뒤에 온 줄이 남던 것), 채팅 기록 하루치 내려받기는 글 그대로 흘려 보내고 회원마다 한 번에 하나(`busy`). 결정 문서의 "미뤄 둔 작은 것" 7개는 그대로
- **지도·웨이포인트 (3.4.0, 계획 `docs/superpowers/plans/2026-12-08-web-phase4-map.md`, 결정 `…-map-decisions.md`)**:
  서버 `MapView.kt`: `TopView.grid` = 앱 `MapPanel.onDraw` 와 같은 계산(칸마다 위에서 찾은 첫 블록의 `BlockColors` 색 + dy = 그 높이 − 발 높이, 빈칸·안 받은 청크는 dy −128, `shade` = 발밑이 기본·벽 ×1.3·낮은 곳은 0.4배까지 어둡게), 반경 4~162(`MIN/MAX_RADIUS`).
  `MapCache`(잠수마다, 창이 여럿이어도·반경이 달라도 같이 씀): 자리(월드 이름·칸·발 높이·반경)를 최근 3개까지 두고, 같은 World·자리면 다시 만들지 않고, 블록만 바뀐 것(`World.version`)은 그 자리를 만든 지 1초 안이면 옛 지도(옛 key) — 바쁜 서버에서도 자리마다 1초에 한 번까지. 화면이 보낸 key 와 같으면 만들지도 않는다(3.4.0 마지막 검토). `MapView` = 내 위치·yaw·월드·주변 플레이어(발 높이 ±5칸, 보내는 것은 200명 — 받는 쪽 한도는 500명)·손이 닿는 문·격자(화면이 보낸 key 와 같으면 뺌).
  실행 경계 `RunHandle.mapView`: 내장 실행기는 지도 전용 스레드 하나(기다리는 줄 64개, 가득이면 거절), 접속용 서버는 link `map` → `mapR`(같은 rid, 끊기면 기다리던 요청은 바로 null) → **`LinkCrypto.LINK_VERSION` 3** (접속용 서버도 3.4.0 으로 같이 올려야 붙는다). `SessionManager.map` 은 반경을 자르고 접속 중일 때만 묻고 3초 안에 답이 없으면 `no_answer`.
  REST `POST servers/{id}/map {r, k}` → `{ok, view|null}` 또는 `{ok, error: "no_answer"}`(분당 300번, `Accept-Encoding: gzip` 이면 줄여서. 격자 `cells` 는 base64, 칸마다 r·g·b·dy).
  웨이포인트: 회원의 서버 파일 `ServerFile.waypoints`(서버 id → `WaypointRec` id·이름·월드·x·y·z·색. 서버마다 100개, 이름 30자(제어 문자 뺌)·월드 64자, x·z ±3천만·y ±2048, id `[A-Za-z0-9_-]{1,32}` — 읽을 때도 같은 규칙으로 거름). REST `GET|POST servers/{id}/waypoints`(id 가 있으면 고치기 — 없거나 모양이 틀린 id 는 404, 좌표·색은 소수 없는 숫자만, 이름이 비면 `bad_name`, 100개 넘으면 409 `limit`)·`POST servers/{id}/waypoints/remove {id}`(분당 120번), SSE `waypoints {sid, waypoints}`·스냅샷 `waypoints`. 서버를 지우면(기간 끝 7일 정리 포함) 함께 지움.
  웹 `map.js`: canvas 도트 지도(바탕 → 격자(다른 월드의 격자는 안 그림) → 손이 닿는 문 테두리(실시간 `door` 소식도 있을 때만) → 웨이포인트(마름모, 화면 밖이면 가장자리에 "이름 Nm", 월드가 다르면 안 그림) → 다른 플레이어(파란 점 + 접속자 목록의 이름) → 나(화살표) → "N ↑"). 문서가 보이고·지도 칸이 보이고(오른쪽 칸을 접으면 안 물음)·접속 중일 때만 1초마다, 앞 요청이 끝나야 다음 요청. 칸 크기 2~16px(`jamsu_map_cell`, 기본 6, −·+·휠), 반경은 칸을 다 덮게(4~160) + 2. 실패하면 마지막 지도를 두고 "다시 시도합니다".
  `waypoint.js`: 만들기·고치기 창(앱 `openWaypointDialog` — 이름 처음 "웨이포인트 N"·비우면 "웨이포인트", 월드, X·Y·Z, [지금 내 위치로], 색 8개, 거절은 서버의 글), 목록 창(앱 `openWaypointList` — 다른 월드 것은 뒤로·이름 순, 거리는 블록 가운데까지, 비었으면 만들기 안내 + [+ 지금 위치에 추가]). 지도를 누르면 22px 안의 웨이포인트는 고치기, 아니면 그 칸(`mapCellAt` — 땅 위 높이)에 새로. 지도 오른쪽 아래 [웨이포인트] = 목록.
  화면: 넓은 화면 지도 칸 기본 420(예전 330), 좁은 화면 위 탭 '이동' → '지도', 조이스틱 줄을 앱처럼 [조이스틱 150px][점프·웅크리기·문], 위치는 두 줄(좌표 / 월드 · 주변 N명), 세로 820px 이하면 터치 안내를 뺌(폰에서도 지도가 160px 넘게). 방침 2판의 1번·바뀐 점에 웨이포인트(시행일·`TERMS_VERSION` 2 그대로).
  시험: `mapgrid` 23(CI)·`nodeunit` 65·`webapi` 137·`license` 44·`cloud` 54(walk 장면의 실제 격자)·`cloudnode` 36(원격 지도), `web-test.js` 98·`web-touch-test.js` 60·`web-admin-test.js` 21·`web-login-test.js` 17·`author-test.mjs` 29·`complete-test.mjs` 21
- **칭호 그림 (3.5.0, 계획 `docs/superpowers/plans/2026-12-09-web-phase5-glyphs.md`, 결정 `…-glyphs-decisions.md`)**: 리소스팩은 **본 서버가** 받는다(접속용 서버는 지금처럼 `pack` 소식만 넘김 → `LINK_VERSION` 3·`Wire.API` 1·`CloudEntry` 그대로).
  엔진에 더한 것은 `PackFonts.load(…, net: PackNet = PackNet.OPEN)` 하나(`pack/PackNet.kt` — 연결 직전 `check(url)`(처음 주소와 리디렉션마다)·받은 바이트 `received(n)`·연결 만들기 `open(url)`(마지막 검토에서 더함 — 기본 = `check` 뒤 그 주소), 기본값이면 예전 그대로 → 앱 그대로).
  서버 `Packs.kt`: 팩 id = SHA-1(`"pack2\n" + url + "\n" + hash`)(hash 만으로 캐시하지 않음 — 남의 서버가 같은 hash 로 다른 그림을 넣지 못하게. **팩을 읽는 법이 바뀌면 앞 글자를 올린다** — 브라우저가 팩 주소를 1년 캐시하므로. 3.9.2 에서 pack1 → pack2), 받는 스레드 2개·기다리는 줄 32개, 같은 팩을 동시에 부르면 한 번만 받고(받는 양은 처음 부른 회원에게), `PackAttempts`(3번 실패 → 10분, 받는 양·밀림 실패는 안 셈), **회원마다 하루(한국 날짜) 300MB**, 통째로 받기 150MB, 주소는 `NetGuard.checkPackUrl`(http·https 만, 호스트 글자, 80·443·1024 이상, 모든 IP 가 공개 주소 — `allowPrivateTargets` 면 스킴·호스트 글자만, 이름은 묻는다). 평문 http 는 확인한 IP 로 바로 붙고 원래 이름을 `Host` 머리로 보낸다(DNS rebinding — `Main`·하네스가 맨 먼저 `sun.net.http.allowRestrictedHeaders=true`, 머리가 빠지면 받지 않음), https 는 인증서가 이름을 확인하므로 그대로.
  **마지막 검토(악의적인 MC 서버)에서 더한 한도**: 회원마다 하루에 새로 받기 시작하는 팩 100개·동시에 받거나 기다리는 팩 4개(둘 다 쉬는 횟수에 안 셈), 한 팩 2분(연결·받을 때마다 확인 — 넘으면 실패로 셈), 팩 하나의 그림 파일 4,096개(넘는 그림과 그 글자는 빼고 상태 글에 한 줄).
  캐시는 `data/` 밖 `<data 의 부모>/pack-cache/<id>/`(`meta.json`·웹용 표 `fonts.json` = `{images:[[w,h]], fonts:{글꼴:[[cp,img,col,row,cols,rows,height,ascent]]}, spaces:{글꼴:[[cp,advance]]}}`·저장할 때 줄여 둔 `fonts.json.gz`·고친 PNG `img/<n>.png`(`repairPng`)·`used`), 받는 동안 `<id>.work` → `<id>.new` → 이름 바꾸기. 그림 글자가 0개인 팩도 ready 로 저장(서버에서는 재접속마다 다시 받지 않게), 메모리 상태표는 1,024개(LRU), 정리는 켠 지 한 시간 뒤부터 한 시간마다(7일 안 쓴 것·합계 2GB·팩 4,000개 — 파일 하나는 적어도 4KB 로 셈). 백업에 안 들어감.
  세션: `ServerFile.packOff`(그림 글자를 끈 서버, 서버를 지우면 같이), 세션 JSON 의 `packGlyphs`·`packs`(`[{id,url,hash,state(loading|ready|failed|off),glyphs,fonts,note,report,gen}]`), SSE `pack {sid, packs}`(예전 `{sid,url,hash}` 를 바꿈 — 쓰는 곳이 없었음), SYSTEM 줄은 앱 문구 그대로("리소스팩 그림 글자 N개를 불러왔습니다" 등 — 받기가 끝났을 때, 바로 돌아온 것은 이번 실행에서 처음 온 주소일 때만). 한 접속에서 그림 글자를 받게 하는 서로 다른 팩(주소+hash)은 16개까지(`MAX_RUN_PACKS`·`SessionBox.packTried` — 엔진의 `PackLimiter` 는 주소만 셈), 지금 보이는 것과 같은 팩을 다시 보내면 아무것도 안 하고, 예전 hash 로 되돌아가면 보이는 것만 바꾼다. `PUT servers/{id}` 의 `packGlyphs`(잠수 중에도 바로). REST `GET pack/{id}/fonts`(gzip 이면 저장해 둔 `fonts.json.gz` 를 그대로)·`GET pack/{id}/img/{n}` = 그 팩이 그림 글자를 켠 이 회원의 서버에 있을 때만(아니면 404), 파일은 디스크에서 흘려 보내고 회원마다 8개·전체 64개까지 동시에(넘으면 429 `busy`), `Cache-Control: private, max-age=31536000, immutable`(웹 주소에 `?g=<gen>`).
  웹: `glyphrules.js`(순수 함수 — 앱 `Glyphs.kt` 규칙: 겹치기·`glyphOf`(개인 사용 영역은 아무 글꼴에서)·높이 clamp(0.95·h/8, 0.4, 2.5)em·오른쪽 투명 열 자르기·꽉 찬 긴 띠·물들이기·배경 띠(`backgroundMarks`, 아직 그림을 모르는 글자는 폭 0 이라 띠로 안 봄)·`describe`) → `node tools/test-server/cloud/glyphs-test.mjs`(35, CI 에는 없음).
  `glyphs.js`: 서버마다 표를 받아 겹치고 `drawSpans`(채팅·접속자·인벤토리·메뉴가 같이 씀) — canvas 로 잘라 물들인 data URL `<img class="glyph">`(픽셀 그대로·기준선), 그림이 늦게 오면 그 줄만 다시(`glyphHooks.keep` = 읽던 자리 그대로), 풀어 둔 그림 64MB·만든 글자 24MB·칸 2048² 한도(앱 그대로), 동시에 그림 4개, 못 받은 그림은 60초 뒤 다시. `glyphStamp()` 로 접속자·인벤토리도 다시 그림.
  화면: 줄 메뉴 마지막 "그림 글자 정보"(진단 글 + [복사]), 상태 칸 끝 "리소스팩 그림 글자"(앱 `StatusPanel.showPacks` 그대로 — 사용 중 글자 수는 ready 팩만, 읽지 못한 그림은 `<팩 id 8자>/img/<n>`), 서버 설정 "리소스팩 그림 글자(칭호·아이콘) 표시"(기본 켜짐). 방침은 그대로(리소스팩은 이용자 정보가 아님).
  시험 MC 서버: 기본 `PACK_URL` 이 `http://127.0.0.1:9/pack.zip`(바깥으로 받으러 가지 않게), `pack` 장면에도 stay 채팅 명령 + `glyph`(그림 글자 줄 다시). 시험 팩은 그림 글자 5개·글꼴 2개(기본 글꼴 U+E001·鱗, `server:rank` U+E100 + 참조).
  시험: `packweb` 36(CI — 엔진 4·팩 저장 19·세션·REST 13)·`webapi` 137·`nodeunit` 65·`cloud` 58(pack 장면 4 — 6번째 인자 = pack 포트, `node pack/serve.js 25580 pack/pack.zip` + `PACK_URL=http://127.0.0.1:25580/pack.zip node server.js 1.21.4 25574 pack`), `web-test.js` 109(4번째 인자 = pack 포트)·`web-touch-test.js` 63·`glyphs-test.mjs` 35. 엔진 `packlimits` 16·`hardening` 35·`spaces` 그대로
- **설정 (3.6.0, 계획 `docs/superpowers/plans/2026-12-09-web-phase6-settings.md`, 결정 `…-settings-decisions.md`)**: 회원별 화면 설정 `MemberRec.settings`(회원이 바꾼 키만 든 JsonObject). 키·기본값: `theme` classic|pixel|clean · `night` system|light|dark · `lang` system|ko|en · `textScale` small|normal|large|huge(배율 0.9·1·1.15·1.3) · `chatSize` 10~24(14) · `timestamps`(true) · `newPackGlyphs`(true).
  서버 `WebSettings.kt`(`merge` = 바꾼 키만 덮음, 모르는 키·틀린 값은 400 / `clean` = 디스크 값에서 틀린 것을 버림), REST `POST settings`(바꾼 키만 → 합침), `me`·hello 의 `member.settings`, SSE `settings`. 저장과 소식 보내기는 회원 잠금 하나 안에서(hello 도 그 잠금 안에서 회원을 다시 읽음 — 거의 동시의 두 POST 가 거꾸로 알려지지 않게).
  웹: `look.js`(`<head>` 의 일반 스크립트 — 그리기 전에 `localStorage['jamsu_settings']` 로 `<html data-look="디자인-밝기">`·`--ts`·`--chat-size`·`.no-time`, 약관 페이지도), `settings.js`(쓰는 값 = 기본값 ⊕ 이 브라우저의 마지막 값 ⊕ 서버 값, 예전 `jamsu_lang` 은 처음 한 번 옮김. 서버 값은 me·hello·소식으로만 받고 POST 답은 쓰지 않음.
  저장은 한 번에 하나씩 차례대로 보내고, 보내는 중인 키는 서버 소식이 와도 화면 값을 둠 — 늦게 닿은 저장이 뒤의 저장을 덮지 않게), 색표 6벌 `[data-look]`(앱 `Palette` 그대로, 픽셀은 `--stroke` 안쪽 2px 테두리·모서리 배율 `--rs` 0, 깔끔 ×1.5), "기기 설정 따라" 는 `prefers-color-scheme` 이 바뀌면 바로(채팅의 읽기 좋은 색까지).
  설정 창(위 줄 ⚙, `settingsDialog`): 화면(디자인 견본 3 — 견본마다 `data-look` 으로 그 디자인의 색 · 밝기 3 · 언어 3 · 글자 크기 4)·채팅(글자 −/+ 10~24·시간 표시)·새 서버 기본값(그림 글자 → `editServer(null)` 의 처음 값). 저장 단추 없이 바로 적용, 값이 바뀔 때마다 창을 다시 그림(키보드 초점은 그 단추에, 열 때는 맨 위부터). 위 줄의 언어 단추도 `lang` 을 저장.
  설정이 바뀌어도(다른 기기에서도) 채팅 줄을 다시 만들지 않는다 — 글자 크기·디자인·시간은 CSS 만 바꾸고 읽던 줄을 제자리에(`keepReading`, 늦게 온 그림 글자와 같은 방법), 밝게/어둡게가 바뀔 때만 줄 색을 다시 고른다(`redrawChat`).
  글자 크기 배율은 채팅 밖에만, 채팅은 `chatSize` px 그대로(시간은 0.86배). 방침 2판 1번에 화면 설정(시행일·`TERMS_VERSION` 2 그대로). `Wire.API` 1·`CloudEntry`·`LINK_VERSION` 3 그대로.
  시험: `webapi` 146·`web-test.js` 126(설정 적용·설정 창·빨리 두 번 바꾸기·키보드·설정을 바꿔도 채팅의 읽던 자리 그대로)·`web-touch-test.js` 69(아주 크게에서 설정 창이 화면 안·체크 칸 크기·다시 열면 맨 위)
- **메뉴 창 고침 (3.6.1)**: 메뉴 창에서 "＋ 자동 클릭에 추가" → 확인 창을 닫은 뒤에 연 다른 창(서버 설정·⚙ 설정)이, 그 서버의 메뉴가 바뀌면 메뉴 창으로 바뀌고 닫히면 같이 닫히던 것(3.1.0 부터).
  창을 바꾸는 `dialog()` 와 확인 창의 버튼은 메뉴 창의 `onClose` 를 부르지 않아 `openMenu.sid` 가 남았다 → 메뉴 창이 떠 있는지는 제목 요소가 문서에 붙어 있는지(`menuMark.isConnected`)로만 본다(설정 창·차단 목록·웨이포인트 목록과 같은 방법).
  시험: `web-test.js` 128(시험 서버 `stay` 의 채팅 명령 `menu [제목]`·`menuclose` 로 메뉴 소식을 낸다)
- **지도 이어 그리기·4칸 화면 (3.6.2, 설계 `docs/superpowers/specs/2026-12-09-web-map-smooth-and-side-column-design.md`, 계획 `docs/superpowers/plans/2026-12-09-web-map-smooth-and-side-column.md`)**: 사용자 요청 "미니맵 움직이는게 너무 렉걸리는데" + "인벤토리랑 접속자 탭도 그 크기 조절 가능하게" → 시안 A·B·C 가운데 C. 서버(Kotlin)는 그대로.
  (3.7.0 에서 바뀜: 아래 지도 설명 가운데 이어 그리기(`glide.js`·0.3초)는 없어졌고, 격자 여유 10칸·일찍 받기는 그대로다)
  지도: 위치 소식(움직이는 동안 0.25초) 사이를 곧게 이어 그린다 — 판단은 순수 모듈 `web/glide.js`(`glider` = 새 위치가 오면 그때 보이던 자리에서 0.3초(`GLIDE_MS`) 동안, 도중에 또 오면 지금 보이는 자리에서 다시 · 처음 위치·월드 바뀜·16칸(`SNAP`) 넘게 떨어지면 바로 / `gridDrift` = 격자 가운데에서 떨어진 칸 수),
  `map.js` 는 `renderMap`(위치 소식·지도 답·크기 바뀜 때: 목표 넣기·일찍 받기·화면 색 읽어 두기 `m.look`) + `draw`(그림만 — 이어 그리는 동안 `requestAnimationFrame` 으로 다시, 다 따라가면 멈춤, 서버를 바꾼 사이의 그림 주기는 안 그림). 그리기·웨이포인트 거리·지도 누르기는 모두 이어 그린 자리(`shownPos`) 기준. 위치 줄 글자는 실제 위치 그대로, 화살표 방향·다른 플레이어 점은 1초(지도 답) 그대로.
  지형 여유 2칸 → 10칸(`GRID_MARGIN`, 서버의 반경 한도 162 그대로), 실제 위치가 격자 가운데에서 5칸 넘게 벗어나면 1초를 기다리지 않고 바로 묻는다(0.4초에 한 번까지, 앞 요청이 끝난 뒤, 받기에 실패하는 동안은 1초 주기만).
  4칸: 창 1200px 이상(`layout.js` `FOUR`)이면 `layout.js` 가 [접속자][인벤토리] 상자(`.side-box`)를 `#reopen-mid` 앞(채팅과 오른쪽 칸 사이)으로 옮긴다 → 서버 목록 | 채팅 | 접속자·인벤토리 | 지도·상태(상태가 지도 아래를 다 씀 — `#p-status:only-child`). 901~1199px 는 3단(상자는 상태 아래로 돌아감), 900px 이하는 한 칸.
  새 막대 `#h-mid`(기본 260·최소 200·170 밑이면 접힘 → "◀ 접속자·인벤토리" `#reopen-mid`, 두 번 누르면 260, `jamsu_layout.mid` — 0 = 접음). 채팅은 늘 340px: 막대를 끌 때는 그 칸만 바뀌고 서로 밀지 않음(`rightMax`·`midMax`), 창이 좁아지면 접속자·인벤토리 칸이 먼저 준다(고른 값은 그대로). 4칸에서 접어 둔 것도 3단에서는 보인다. `shown()` 은 그대로.
  폰·태블릿 (같은 릴리스, 구현 도중 사용자 요청 "핸드폰 ui랑 패드 ui도 확인좀 해주셈 … 위에 잠수크래프트 클라우드가 지금 아래로 내려가있어서 화면을 많이 차지" — 설계 문서 "추가: 폰·태블릿 화면"): 위 줄은 어디서나 한 줄(제목 `.title b` 말줄임, 이용권 표시·다시 연결 중 표시도 줄어듦 → 단추는 늘 화면 안. 예전에는 폰에서 제목이 두세 줄, 이용권이 있으면 한 글자씩 세로로 서서 위 줄 224px).
  폰(560px 이하): 위 줄 여백·로고를 줄이고 제목은 "잠수크래프트" 만(`.brand-cloud` 숨김), 이용권은 "~월.일"(3.12.1 부터 "D-남은 날". `.lic-short` — `license.js` 가 긴 글 `.lic-long` 과 둘 다 넣음, 동시 접속 수는 뺌), 언어 단추(EN)는 숨김(⚙ 설정에 언어). 한 칸 화면에서 서버를 보는 동안(`body.viewing`)은 바닥글을 숨김(서버 목록·로그인 화면에는 그대로, 이용권(구매)·운영자 화면이 서버 화면을 가리면 다시 보임 — `#main > .layout:not([hidden]) ~ .foot`, 마지막 검토에서 고침).
  한 칸/여러 칸 경계 760 → 900px(`layout.js` `NARROW` 와 style.css 의 `@media (max-width: 900px)` — 둘을 같이 바꿀 것): 세로로 든 태블릿(768~834)은 한 칸 + 위 탭(3단이면 오른쪽 칸이 200~260px 라 웅크리기·문 단추 글자가 잘렸다).
  안 고친 것: 3단(1024~1199)의 낮은 상태 칸. (가로 태블릿의 작은 지도·폰의 서버 머리 줄 세 줄은 3.6.3 에서 고침) · 지도 움직임이 여전히 조금 이상하다(3.6.3 뒤 사용자 "이건 나중에 수정하자" → 3.7.0 에서 고침)
  시험: `web-test.js` 134(기존 3단 막대 시험은 1100px 에서, 4칸·지도 이어 그리기(그림마다 웨이포인트 표시 위치를 잼)·반경 = 화면 반 + 10)·`web-touch-test.js` 82(위 줄 한 줄·이용권이 있을 때(`state.license` 를 바꿔 `renderLicenseBadge`)·서버를 볼 때 바닥글·그때 이용권 화면이 뜨면 바닥글(`renderLicensePane`)·834px 세로 태블릿은 한 칸 — 가로 태블릿 1138px = 3단)·`node tools/test-server/cloud/glide-test.mjs` 31(CI 에는 없음)
- **가로 태블릿 지도·서버 머리 줄 (3.6.3, 3.6.2 를 내고 물은 "안 고친 것" 둘에 사용자 "ㅇㅇ. 1 고치고, 2도 줄여." — 설계 문서 "추가 2")**: 서버(Kotlin)는 그대로.
  터치 기기의 여러 칸 화면(`@media (min-width: 901px) and (hover: none), (min-width: 901px) and (pointer: coarse)` — 가로로 든 태블릿. 마우스·키보드 컴퓨터와 한 칸 화면은 그대로): `#p-move` 를 격자로 바꿔 지도가 이동 칸을 거의 다 쓰고,
  조이스틱(104px, 왼쪽 아래)·점프(52px)·웅크리기·문(오른쪽 아래 — 폭은 글에 맞춰 96px 부터 지도 가운데 30px 앞까지, 글자 13px)을 지도 위 같은 격자 칸에 겹친다(`.pad-row` 는 `pointer-events: none` — 둘 사이의 지도는 눌러서 웨이포인트를 만들 수 있음). 웨이포인트 단추는 위 줄(−·+ 왼쪽)로.
  지도: 1138×712 에서 316×113 → 316×290, 1024×600 에서 1px → 316×178. 처음에는 조이스틱 줄을 지도 오른쪽에 세웠다가(지도 188px 폭, 높이 600 안팎이면 칸이 스크롤됨) 겹치기로 바꿈.
  이동 칸이 낮으면(`#p-move` 가 `container-type: size` → `@container (max-height: 224px)` = 칸 높이 244px 이하. 실제 크롬의 Tab S4 가로는 상태 줄·탭 줄·주소창(+ 아래 버튼 줄)을 빼서 545~590px 높이 → 이동 칸 190~230px) 조이스틱 84·점프 42·단추 28px 로 줄이고 점프를 웅크리기·문 왼쪽에 둔다(버튼 묶음 높이 126 → 62px — 안 그러면 점프가 −·+ 를 덮고 칸이 스크롤됨). 칸 높이를 보므로 위 알림·막대로 바꾼 크기도 따른다.
  −·+·웨이포인트 단추는 `z-index: 2` 로 혹시 겹쳐도 위에서 눌린다. 웅크리기·문 단추 글은 폭 한도를 넘으면 두 줄로(말줄임 대신).
  서버 머리 줄은 어디서나 이름 / 상태 · 계정 두 줄(`.s-meta` 안의 `#s-status`·`#s-acct` 줄, 사이 점은 CSS `::before`), 폰(560px 이하)은 위아래 여백 8px → 79px 에서 폰 57px·그 밖 61px.
  계정 이름은 이 머리 줄에만 나온다(서버 목록은 주소 · 상태) → 폰은 "계정:" 글(`.acct-label`, `session.js` 가 따로 둠)을 숨겨 360px 폰에서 짧은 이름은 다 보이게(시험의 "Touch_1" — "WebAdmin" 같은 긴 이름은 여전히 말줄임, 받아들인 값), 계정이 없을 때의 "계정 연결 필요"(`#s-acct.warn`)는 상태 아래 따로 한 줄(그때만 세 줄).
  마지막 검토(별도 검토자)에서 고친 것: 겹치기 규칙 뒤에 남은 `}` 하나(바로 다음 규칙인 인벤토리 제목의 굵기·색이 모든 화면에서 빠졌다), 낮은 가로 태블릿, 폰 머리 줄의 잘림.
  시험: `web-test.js` 136(style.css 괄호 짝·인벤토리 제목 규칙)·`web-touch-test.js` 99(머리 줄 두 줄·상태 글 안 잘림 — 세 기기, 폰의 "계정:" 숨김과 360px 폰에서 말줄임 없음, 계정이 없을 때 따로 한 줄, 가로 태블릿의 겹친 조이스틱(지도 안·가운데 비움·웨이포인트 단추와 안 겹침)·가장 긴 단추 글(영어 "Close iron door")·그 사이 지도 누르기, 낮은 가로 태블릿(높이 600·550px — −·+·웨이포인트 단추를 안 덮고 스크롤 없이), 한 칸 화면은 지도 아래 조이스틱 줄 그대로)
- **같은 서버 자리 수를 회원마다 (3.6.4, 설계 `docs/superpowers/specs/2026-12-09-target-limit-per-member-design.md`)**: 사용자 버그 신고 "A라는 플레이어가 2개의 계정을 똑같은 가라는 서버에 두개를 접속시키면 그 A라는 사람은 계정 한개를 더 추가해도 못쓰는게 맞는데, B라는 사람이 그 가라는 서버에 접속하려고 하면 계정 한도가 초과되었다면서 안들어가짐" — `maxAccountsPerTarget` 를 회원 구분 없이 클라우드 전체로 셌다. 전체 상한은 사용자가 ① 로 정함(회원마다만 + `targetLimits` 에 적은 서버만 전체 상한, **기본 전체 상한 없음**).
  `maxAccountsPerTarget` = 한 회원이 같은 서버에 넣는 계정 수: 시작할 때는 이 회원의 잠수 중(자리 대기 포함 — 동시 잠수 수와 같은 기준) 서버 가운데 주소 키가 같은 것, 접속할 때는 그 IP:포트에 들어가 있는 이 회원의 잠수(`activeByIp` = IP:포트 → 세션 → 회원 id, 확인과 더하기·빼기를 한 잠금 안에서 — `claimIp`·`releaseIp`). 거절은 noRoom 아님(동시 잠수 수 한도처럼), 문구 "같은 서버에 동시에 잠수할 수 있는 계정은 N개까지입니다. 이 서버의 다른 잠수를 끊고 다시 시도해 주세요".
  `targetLimits` = 그 서버의 클라우드 전체 상한(모든 회원·모든 노드의 합계): 시작할 때 주소 키(`activeByKey`), 접속할 때 IP:포트 — 적어 둔 주소가 가리키는 IP:포트(`listedCap`·`ipKeysOf`: 엔진처럼 SRV 먼저 + 포트 없으면 `:25565` 도, 10분 보관, 못 찾으면 이름으로만)와 같으면 다른 이름(숫자 IP·다른 도메인)으로 적은 접속도 그 상한에 든다(예전에는 기본값이 모든 서버의 전체 상한이라 별칭도 막혔다). 문구는 그대로 "지금 이 서버는 클라우드 자리(N개)가 모두 찼습니다…". `Config.targetLimit()` 은 없앰.
  기본으로는 한 서버에 들어가는 클라우드 계정 합계에 상한이 없다 → 같은 IP 규칙이 엄한 서버는 운영자가 `targetLimits` 에 적는다 (사용자에게 설명함: 많이 받으려면 운영진 허용·다른 회선의 접속용 서버). `Wire.API`·`LINK_VERSION`·`CloudEntry`·웹 그대로(본 서버만 바뀜).
  마지막 검토(별도 검토자)에서 고친 것: 시작하자마자 끊으면 엔진이 그 뒤에 묻는 자리가 남아(끊었다는 소식이 먼저 와서 뺄 것이 없었음) 그 회원이 같은 서버에 계정 하나를 덜 쓰던 것 → 자리는 회원 잠금 안에서, 지금 도는 실행(`gen`)이 잠수 중으로 세어져 있을 때(`activeKey`)만 잡고, 잠수가 끝나면 늘 뺀다. `targetLimits` 는 회원마다의 상한을 늘리지 않는다(문서에 적음).
  시험: `nodeunit` 74(회원마다 시작·접속, 다른 이름으로 적은 셋째, 끊으면 자리, `targetLimits` 전체 상한·다른 이름의 전체 상한 — 고치기 전 67/73, 끊은 뒤에 늦게 온 자리 물음 — 고치기 전 73/74)·`cloud` 의 자리 항목은 "다른 회원은 둘째·셋째도 시작"(설정은 그대로 `maxAccountsPerTarget=2`)·`cloudnode` 는 본 서버 설정에 `targetLimits=127.0.0.1:<stay>=2` 를 넣어 "전체 상한은 노드를 합친 수"를 계속 본다
- **누르는 즉시 걷기·채팅 밑줄·얇은 글씨 (3.7.0, 설계 `docs/superpowers/specs/2026-12-12-web-smooth-move-and-chat-text-design.md`, 계획 `docs/superpowers/plans/2026-12-12-web-smooth-move-and-chat-text.md`, 결정 `…-decisions.md`)**: 사용자 요청 "웹사이트에서 움직이면 화면도 부드럽지 않고, 내가 보고 있는 방향도 정확하게 표시되지 않으며 …" → 방법 A.
  **접속은 늘 노트북(실행기)이 유지한다.** 창을 열어 둔 동안은 브라우저가 걷기를 직접 계산해 먼저 보여 주고, 그동안의 입력을 한 틱(50ms)마다 적어("입력 녹음") 보내면 실행기가 한 틱도 빼거나 더하지 않고 그대로 다시 걷는다. 같은 틱끼리 견주어 다를 때만(밀려남·순간이동·닫힌 문) 화면을 고친다. 앱 연동(3단계)의 이동도 이 방식으로 한다.
  네 단계 가운데 첫째(웹 고치기 → 웹 화면 개편·운영 탭·애니메이션 → 앱·웹 연동 → 마인크래프트 모드, 단계마다 따로 설계·릴리스). **`LinkCrypto.LINK_VERSION` 4**(접속용 서버도 3.7.0 으로 같이), `Wire.API` 1·`CloudEntry` 그대로.
  엔진: `world/InputTape.kt`(녹음 재생기 — 첫 조각 뒤 0.1초 모았다가 틱마다 하나씩, 밀려도 몰아서 하지 않음, 다음 틱이 1.5초 안 오면 버림, 60틱까지 쌓음, 나중에 연 녹음이 이김, 닫힌 번호의 뒤늦은 조각은 무시), `Body.wantSneak`·`advance`(한 틱의 판단),
  `McConnection.offerTape`·`afterTape`(그 틱까지 걸은 뒤에 할 일 = 문 누르기)·`moveState`(마지막 틱이 끝난 몸). 빠른 틱은 "앞 예정 + 50ms" 로 예약한다 — 예전처럼 처리가 끝난 때부터 세면 초당 20번이 안 됐다(윈도우 시험 PC 에서 16번쯤). 깨우기도 앞 틱에서 50ms 는 지난 뒤에 해서 **초당 20틱을 넘기지 않는다**.
  녹음의 다음 틱을 기다리는 동안 몸은 그 자리에 선다(미끄러지거나 떨어지지 않음). `world/NearShapes.kt`(발 둘레 40×32×40칸의 충돌 모양, 8칸 움직일 때마다 새로. **블록 이름은 넣지 않고 화면에 그리지도 말 것 — 벽 속이 보여 광물 찾기가 된다**).
  서버 `Motion.kt`: `POST servers/{id}/move {run, from, f: [[틱 수, 동, 남, 비트]…], end}`(동·남 −100~100 정수, 비트 1 점프·2 웅크리기, 한 번에 60틱까지, 하나라도 틀리면 400), `door {run, tick}`(몸이 없으면 예전처럼 바로), `map {…, nk}` → 답에 `t`·`me`(지금 발 둘레 지형의 열쇠 `nk` 포함)·`near`(열쇠가 다를 때만), 다른 플레이어에 엔티티 번호 `id`,
  SSE `motion {sid, t, me?, o?, g?}`(달라진 것만, 나는 0.1초·다른 플레이어는 0.2초마다(`OTHERS_MS` 는 일부러 150 — 200 이면 차례가 몇 ms 일찍 왔을 때 0.3초로 밀려 점이 멈췄다 뛴다). 지도를 물은 지 3초 안이거나 녹음을 재생하는 동안 + 3초만. `t` 는 실행기의 멈추지 않는 시계 — 큰 쪽이 새것, 줄이 밀린 창은 건너뜀). 이동·지도 요청은 IP 마다 분당 3,000번(`ipmove:`)으로 다른 요청(600번)과 따로 센다.
  녹음이 열려 있는 동안 예전 방식의 이동(`{east, south, jump, sneak}`)은 무시한다. 문은 최대 6초 기다린다.
  웹: `walk.js`(엔진 `Body`·`World` 의 한 틱을 그대로 옮긴 것), `steer.js`(`pilot` = 창의 조종 하나: 0.1초마다 아직 확인받지 못한 틱을 모두 보냄(응답 기다리는 요청 4개까지 — 답이 늦는 인터넷에서는 마지막 답이 걸린 시간의 1/4 마다, 왕복 1.3초까지 매끄럽고 1.5초를 넘으면 되돌아갈 수 있음), 0.001칸 넘게 다르면 0.2초에 걸쳐 고침, 노트북이 2초(40틱) 동안 못 들으면 녹음을 버림, 다른 창에 지면 모두 뗄 때까지 다시 열지 않음),
  `follow.js`(다른 플레이어는 0.3초, 다른 창이 걷는 나는 0.15초 뒤에서 이어 그림, 8칸 넘게 떨어지면 바로), `map.js`(`moved` = 움직임 소식·지도 답의 자리, `shownPos` = 지금 그릴 자리 — 이 화면이 걷는 동안은 `steer.view`, 아니면 따라가기. 화살표는 누른 방향으로 가까운 쪽으로 돎. 둘레 블록이 바뀌면 바로 지형을 다시 묻되 1.2초 안에 또 바뀐 것은 1초 주기에 맡김 `newRegion` — 자동 농장 옆에서 지도 요청이 세 배가 되지 않게), `move.js`(키·조이스틱 → `steer`, 창을 가리거나 닫거나 서버를 바꾸면 녹음을 닫음). `glide.js` 는 지웠다.
  지형을 못 받았거나 모양이 254가지를 넘는 곳·구역을 벗어난 곳에서는 계산하지 않고 기록만 보내며 노트북의 자리를 따라간다.
  채팅: 밑줄은 인터넷 주소(`OPEN_URL`)에만, 그 밖의 누르는 글자는 마우스를 올렸을 때만(앱과 같음). 그림 글자는 화면 화소에 맞춰 원본을 넓이 평균으로 줄이고 불투명도를 1.4배로(`glyphrules.fitRgba`, 원본 화소가 화면에서 2화소보다 크게 그려지면 원본 그대로), 배율·글자 크기가 바뀌면 다시(`glyphs.js` `fitSoon`·`refitGlyphs`).
  사용자가 본 서버의 실제 팩으로는 아직 못 봄. **밝은 화면에서는 흰 그림 글자가 안 보인다**(3.5.0 부터, 앱과 같은 규칙 — 화면 개편 단계에서 정할 것).
  시험: `tape` 27·`near` 20·`walktrace`(35장면) → `walk-test.mjs` 46(이 셋은 CI)·`tapewalk <포트>` 27(새 장면 `course`)·`steer-test.mjs <자취>` 75·`follow-test.mjs` 34·`glyphs-test.mjs` 51·`nodeunit` 100·`webapi` 151·`mapgrid` 29·`cloud` 58·`cloudnode` 37(접속용 서버를 거친 녹음)·`web-test.js` 143·`web-touch-test.js` 99·
  `node web-walk-test.js <스크린샷 폴더> <course포트> <door포트>` 47(클라우드 18787. 사이에 지연을 넣는 중계 `delay-relay.js` 를 스스로 띄워 왕복 0.1초 / 0.3초+흔들림에서 설계의 성공 기준 1~9 를 잼: 누른 뒤 4~21ms 에 첫 움직임, 걷는 동안 고침 0번, 멈춘 자리 차이 0, 어느 1초에든 이동 패킷 21개 이하. 다른 사람의 점이 고르게 걷는지·둘레 블록이 쉬지 않고 바뀔 때의 지도 요청 수도).
  **못 본 것 → 사용자가 한 번씩**: 폰 데이터망에서 걷기, 실제 서버(안티치트)가 되돌리거나 킥하지 않는지, 자기 서버의 칭호 글씨.
  **검토에서 미뤄 둔 작은 것**: 업데이트 전에 열어 둔 창은 새로고침할 때까지 지도 답마다 지형 자료(줄이기 전 68KB)를 받음(`nk` 를 안 보내는 요청에는 `near` 를 빼면 됨, `Runner.kt` `mapView`) · 충돌 모양이 254가지를 넘는 구역에 들어가면 앞 구역의 지형을 계속 쥠(아주 드묾) ·
    실행기가 녹음을 안 받아도 이동 답은 성공 · 다른 사람 점의 빠르기가 조금 출렁임(약 ±2.6화소 — 없애려면 도착 시각을 보내고 0.4초 뒤를 따라가야 함) · `steer`·`follow`·`glyphs` 시험은 CI 에 없음(node 만 있으면 됨) · 새 코드의 `||=` 는 사파리 14·크롬 85(2020년) 이상에서만 돈다
- **폰 화면 확대 막기·밝은 화면의 흰 이름 (3.8.0, 2026-12-13 사용자 요청 "이거 채팅칠때마다 폰이 이게 확대가 되어버려서 그리고, 라이트모드에서 이게 이름이 흰색인경우에 아에 안보여서 테두리를 추가하거나, 라이트모드에서 색을 좀 바꾸는식으로")**: 서버(Kotlin)는 그대로.
  확대: 아이폰은 글자가 16px 보다 작은 입력칸을 누르면 화면을 저절로 키운다(우리 입력칸은 15px 이었음) → 터치 기기(`pointer: coarse`)의 입력칸은 늘 16px 이상. 손가락 확대도 막음(`index.html` viewport `user-scalable=no` + `html { touch-action: pan-x pan-y }` — 아이폰 사파리는 viewport 를 듣지 않음). 약관·방침 쪽은 그대로 확대된다.
  흰 이름: 보통 글자는 전부터 `readable` 로 진하게 바꾸는데 **그림 글자만 빠져 있었다**(팩이 기본 글꼴의 글자를 그림으로 바꾸면 이름까지 그림이 된다). 밝은 화면에서만 `glyphrules.paleKind` 로 그림을 가린다(투명한 곳과 맞닿은 화소의 1/3 이상이 밝은지):
  흰색·회색뿐인 그림 = 'letter' → 보통 글자와 같은 색으로(`inkRgba`, 밝을수록 진하게 — 검은 그림자는 거의 안 보이게 됨), 색이 섞인 것 = 'pale' → 테두리(`img.glyph.pale`, style.css), 색 배지·어두운 바탕은 그대로. 시안 비교에서 흰 글자에 테두리를 두르는 것은 속이 빈 글자가 되어 읽기 어려웠다. 어둡게는 전과 같다.
  **앱(`Glyphs.kt`)의 밝은 화면도 같은 문제가 있다 → 앱 단계에서 같은 규칙으로.** `readable` 의 노랑·하늘 전용 색은 앞의 `lum > 200` 에 먼저 걸려 쓰이지 않는다(앱도 같음, 안 고침 — 모두 진한 회색이 된다).
  시험: `glyphs-test.mjs` 62·`web-test.js` 146·`web-touch-test.js` 105(확대는 실제 터치 두 개로 — CDP `synthesizePinchGesture` 는 아무것도 안 한다). 아이폰의 저절로 확대는 크롬으로 흉내 낼 수 없어 글자 크기로만 본다 → 사용자가 폰에서 한 번
- **로비로 옮겨지면 잠수 자리로 돌아가기 (3.8.0, 엔진 — 앱은 2.8.0 부터. 설계 `docs/superpowers/specs/2026-12-13-return-to-afk-place-design.md`, 계획 `docs/superpowers/plans/2026-12-13-return-to-afk-place.md`)**: 사용자 요청 "잠수서버에서 잠깐 튕기면 그대로 로비로 나가지는데 로비에서 그대로 잠수가 되어버리거든" → 돌아가는 길은 명령어(`/잠수 이동`), 내보내진 것은 저절로 알아냄(버튼·설정 없음, 사용자 결정).
  판단은 core `AfkReturn.kt`(시각과 일어난 일 → 할 일, 서버 없이 시험. 규칙 표는 설계 문서의 "동작"): 접속은 그대로인데 월드나 서버가 바뀐 것(LOGIN 다시·RESPAWN, 1초 안에 이어지면 하나)이 — 자동 명령어를 보낸 그 자리에서 10초 안이면 명령어로 간 것,
  사용자가 명령어·메뉴·아이템·문·걷기를 한 뒤 15초 안(로비가 아닌 곳이면 5분 안, 걷기는 빼고 한 번)이면 직접 간 것, 보낸 지 5분 안에 로비도 보낸 곳도 아닌 데로 간 것은 대기열을 거친 것, 그 밖은 **내보내진 것**.
  **로비로 아는 곳** = 접속해서 저절로 보낸 명령어가 나를 데리고 나온 곳(직접 친 것에서는 배우지 않고, 직접 쳐서 간 곳은 뺀다 — `/잠수` 하나로 들어가고 나오는 서버). 거기서는 나갈 때까지 계속 보내고, 모르는 곳에서는 12번(약 50분)까지.
  같은 곳인지는 월드 이름 + 시드 지문(`Place`, 1.14 이하 서버는 둘 다 몰라서 좌표 8칸). 내보내지면 안내 줄 → 한두 걸음 → 자동 명령어(**`/` 로 시작하고 비밀번호 명령어가 아닌 것만** — 인사말을 되풀이하지 않게), 안 되면 30초 → 1분 → 2분 → 5분마다(사용자가 무엇을 하면 30초 뒤로), 재접속했는데 못 간 것도 같음.
  1시간에 네 번째(로비가 아닌 같은 곳으로는 6시간에 네 번째)로 내보내지면 그만두고 채팅 줄로 한 번 알림(사용자가 무엇이든 하거나 재접속하면 처음부터), 돌아간 지 1분 안에 또 튕기면 30초·1분 쉬었다가. 처음 시작했을 때는 예전처럼 한 번만. 기억은 이 잠수 동안 메모리에만.
  규칙을 고치면 한 줄씩 망가뜨려 시험이 잡는지 볼 것 (2026-12-13 에 73곳 모두 잡힘 — 따로 만든 작업 폴더(`git worktree`)에서 돌리면 도중에 끊겨도 원본이 안 망가진다).
  `McConnection` 은 `onMoved(from, to, died)`·`place`·`walkedAt` 만 알린다. ViaVersion 이 끼워 넣는 것 둘을 걸러야 했다: 1.16 이하 서버의 RESPAWN 앞 체력 20(→ 죽음은 `dead` 로 따로), RESPAWN 뒤 "있던 자리 그대로" 텔레포트(플래그 7 → 새 위치로 보지 않음).
  **함께 고친 예전 버그**: 1.20.1 이하 서버가 LOGIN 을 또 보내면(Velocity 의 서버 이동) ViaVersion 이 설정 단계로 되돌리는 패킷을 만들어 건네는데, 엔진이 그 도중에 바로 답해서 ViaVersion 이 답을 못 보고 그 뒤로 아무것도 오지 않았다(약 30초 뒤 끊김) → 이벤트 루프의 다음 차례에 답한다.
  비밀번호 명령어를 "사용자가 한 일"로 적지 말 것 — 로그인 서버를 거쳐 재접속하면 로비를 잠수 자리로 알게 된다(시험 `Relog`). 접속용 서버도 같은 엔진이라 함께 올려야 거기서도 된다(`LINK_VERSION` 4 그대로라 붙기는 함).
  모자란 점은 설계 문서 끝(처음 시작할 때 잠수 서버가 꺼져 있으면 로비에 남음, 같은 월드 안의 스폰 텔레포트는 모름, 대기열 5분 넘음 등).
  시험: `goback` 127(CI)·`lobby <포트> [버전]`(1.21.4 40, 1.8.8·1.12.2·1.16.5·1.18.2·1.20.1·1.21.8·26.1 17 — **장면을 새로 띄우고** 돌릴 것, 닉네임마다 접속 횟수를 센다)
- **패치노트 (3.8.0, 앱은 2.8.0 — 만들어 두기만 함. 설계 `docs/superpowers/specs/2026-12-13-patch-notes-design.md`)**: 사용자 요청 — 설정(⚙) 옆의 📜, 새 버전이 되고 처음 열면 팝업으로 한 번, 어떻게 닫아도 다시 안 뜸, 컴퓨터·폰·태블릿·앱 모두.
  **버전을 올릴 때 글도 적는다**: 웹 `web/patchnotes.js`(`NOTES` 맨 위 = `cloud/version.properties`), 앱 `app/src/main/assets/patchnotes.json`(맨 위 = `gradle.properties`, 날짜까지) — 안 맞으면 `cloud.yml`·`build.yml` 이 릴리스하지 않는다. 앱의 2.8.0 은 날짜가 비어 있다(= 아직 안 나감) → **앱을 낼 때 낼 날을 적을 것**.
  글의 날짜는 내일로 적지 말 것 — 그 날짜 전에 가입한 사람에게 팝업이 떠서 브라우저 시험이 모두 멈춘다. 오늘로 두고, 내는 날 고친다(개인정보처리방침에 날짜 줄이 있으면 그것도).
  이미 나간 글의 말만 고칠 때는 버전을 올리지 않는다 (사용자 2026-12-25 "잠수함패치라고 생각하고 그냥 글만 바꾸셈" — 본 사람에게 다시 안 뜨고, 같은 버전의 `cloud-N` 이 하나 더 나간다). 웹 패치노트에서 앱 이야기는 맨 앞에 "잠수크래프트 앱" 이라고 적는다 — 안 그러면 웹 이야기로 읽힌다.
  글은 이용자용, 줄마다 [한국어, 영어]. 설정 파일·`update.sh` 이야기는 `cloud-N` 릴리스 글에만. 앱 글에는 결제 이야기를 넣지 않고, 셋째 칸에 `"github"`·`"play"` 를 적은 줄은 그 판에서만 보인다 (남은 줄이 없는 버전은 그 판에서 통째로 빠진다. 연결을 Play 판에 켠 2.10.0 부터 클라우드·웹 이야기도 두 판 모두에 적는다 — 2.9.0 까지의 글은 Play 판에 없던 기능이라 `"github"` 그대로 둘 것).
  웹: 무엇을 띄울지는 `patchnotes.js` `unseen`(마지막으로 본 것 뒤의 것 모두 / 본 적이 없으면 맨 위 하나 / 그 버전이 나온 날 뒤에 가입했으면 없음 — `member.createdAt`), 창은 `notes.js`. 본 버전은 회원 설정 `seenNotes`(`WebSettings`)라 다른 기기에서도 안 뜨고, **띄우는 순간** 적는다.
  서버 값이 이 브라우저의 값보다 예전이면 받지 않는다(`settings.js` `adopt` — 저장을 못 하고 꺼졌어도 그 브라우저에서는 다시 안 뜨게). 약관 창·계정을 연결하고 돌아온 창이 먼저다.
  앱: `Notes.kt`(창·`notes_seen`)·core `update/PatchNotes.kt`(읽기·판단 — json 을 손으로 읽어서 R8 규칙이 필요 없음), 메인 화면 [📜][⚙ 설정][+ 서버]. 새로 설치한 사람(`firstInstallTime == lastUpdateTime`)과 스크린샷 모드에서는 안 뜬다.
  시험: `node tools/test-server/cloud/notes-test.mjs` 19(CI)·`harness patchnotes` 19(저장소 맨 위에서)·`webapi` 152·`web-test.js` 158·`web-touch-test.js` 111, 앱 화면은 `smoke.yml`(업데이트하면 한 번·새로 설치하면 안 뜸·📜)
- **자잘한 불편 고치기·운영 화면·관리자 (3.9.0 = `cloud-12` 2026-12-17, 설계 `docs/superpowers/specs/2026-12-13-web-small-fixes-design.md`, 계획 `docs/superpowers/plans/2026-12-13-web-small-fixes.md`)**: 4단계 가운데 둘째. 사용자 "지금 배치도 좋아서 … 전체적인 틀같은건 놔두고 불편한것들, 그런것만 고친다는 느낌으로 ㄱㄱ" + "운영에서 지금 잠수크래프트를 사용중인사람도 볼 수 있게해줘. 그거까지만" → 항목 18개(설계 문서). `Wire.API` 1·`LINK_VERSION` 4·`TERMS_VERSION` 2 그대로.
  권한은 `Roles.kt` 한 곳에서만: **주인** = `admins=` 에 적힌 계정이 연결된 회원(설정 파일로만 정함), **관리자** = 주인이 운영 → 관리자 탭에서 추가한 회원(`MemberRec.staffSince`·`staffBy`). 관리자는 입금·키·회원만 — 판매 설정과 관리자 추가(403 `owner_only`), 주인·관리자의 이용권(403 `staff_target`, 자기 것도)은 주인만. 정지된 동안이나 연결된 계정이 없으면 관리자 일을 못 한다.
  `of` = 지금 할 수 있는 일, `marked` = 표시와 보호(정지된 관리자도 관리자). 추가·빼기는 `ledger.jsonl` 에 적지 않는다(켤 때 다시 읽어 기간을 맞추는 파일) — 서버 기록 `[운영] …` 에만.
  REST: `GET|POST admin/staff`·`DELETE admin/staff/{id}` · `GET admin/members?q=&filter=using|active|soon|suspended|none`(200명까지 + `total`·`sessions`, 줄마다 `role`·`source`·`daysLeft`(마지막으로 쓸 수 있는 날까지 한국 날짜로)·`now`) · `GET admin/summary`(숫자 다섯) · `GET admin/keys?unused=1` · 처리한 사람 이름 `byName`·`decidedByName`·`createdByName`(`nameOfBy` = 처리한 **계정**의 닉네임). 값이 없는 칸은 JSON 에서 빠진다.
  입금 확인의 답에는 실제로 끝나는 때 `until`(무기한이면 없음).
  SSE `role {admin, owner}`(추가·빼기·정지·계정 해제 때 — [운영] 이 바로 생기거나, 보던 운영 화면이 창까지 닫힘), `deposit {pending, deposit}`(새 입금·취소·처리 → `notifyStaff` = 운영 화면을 쓰는 사람의 모든 화면).
  **지금 사용 중** = `SessionManager.nowOf`: 잠수를 켜 두었거나(자리 대기 포함) 사이트를 열어 둔(SSE) 회원. 서버 이름·주소·상태·접속한 때·계정만 — **채팅·좌표·인벤토리는 넣지 말 것**(개인정보처리방침에 그렇게 적었다). 닫은 화면은 서버가 다음에 보낼 때(15초 ping) 알아서 30초쯤 뒤에 빠진다. 앱만 쓰는 사람은 앱 단계 뒤에.
  웹: `nav.js`(뒤로 가기 — 열려 있는 겹(한 칸 화면의 서버 화면 < 운영 화면 < 창)마다 방문 기록 하나, 화면의 단추로 닫으면 기록도 되돌린다. 겹을 새로 만들면 `open()` 에 더할 것), `fold.js`(누르면 펼쳐지는 줄 — 인벤토리·접속자), `members.js`(회원·지금 사용 중·관리자 탭. `admin.js` 와 서로 import 하므로 맨 위에서 바로 부르지 말 것),
  `ui.js` 의 `actions`(창 아래에 붙는 단추 줄, `.apart` = 왼쪽 끝으로 뗀 위험한 단추)·`loading`·`loadingDialog`(0.2초 넘게 걸릴 때만 보이는 거품)·`placeToast`(알림은 지금 쓰는 단추 8px 위에)·`justOpened`(창이 뜬 뒤 0.35초는 바깥 누름과 [입금 확인]·[관리자로 추가] 를 안 받음 — 두 번 누르기)·`when`·`endDay`·`longDay`(날짜 글, 모두 한국 시각).
  마지막 검토에서 배운 것: 실시간 소식으로만 바뀌는 목록은 **다시 붙었을 때도 새로 받을 것**(지난 소식은 다시 오지 않는다 — `onHello` → `admin.js` `catchUp`), 돈이 걸린 묻는 창은 **열 때 새로 받은 값**으로 그릴 것(`openConfirm`·`openMember`),
  답을 기다린 뒤 탭의 `reload` 를 정하는 곳은 먼저 `body.isConnected` 를 볼 것, 소식이 와서 떠 있는 창을 다시 그릴 때는 `dialog(build, true)`(안 그러면 `justOpened` 가 계속 새로 세어져 바깥을 눌러도 안 닫힌다 — 움직이는 서버 메뉴).
  움직임은 **나타날 때만**(창 0.15초·탭 0.12초·알림 0.15초·폰 화면 0.16초·처리한 입금 줄 0.18초), 소식이 와서 다시 그릴 때는 움직이지 않는다. 끄기 = 설정 `motion`(`html.no-motion`) 또는 기기의 동작 줄이기. 폭을 다 쓰는 줄 단추는 `transform: none`(작아지면 글이 흔들림). 테두리 없는 단추는 `.ghost` 를 붙인다 — 픽셀 디자인이 `.ghost`·`.danger` 가 아닌 모든 단추에 테두리를 두른다.
  보던 서버는 `localStorage['jamsu_last_server']`. 3단(901~1199px)은 지도 아래가 [상태][접속자][인벤토리] 탭 하나(`lowTab`, 컴퓨터는 그 칸이 적어도 250px).
  시험: `webapi` 185·`web-admin-test.js <스크린샷 폴더> <stay포트>` 70(시험 서버 `stay` 가 있어야 한다 — 지금 사용 중)·`web-ui-test.js <스크린샷 폴더>` 54(3.9.0 의 화면: 뒤로 가기·알림 자리·▼·보던 서버·창 단추·움직임·펼치는 줄·3단. 클라우드 18787 을 `admins=50776f19-f0ac-31b6-a819-3ca65b299bb5`(시험 닉네임 WebAdmin) 로 띄움)·`web-test.js` 158·`web-touch-test.js` 111.
  **아이폰(사파리)의 엔진으로도 볼 것**: `npx playwright install webkit` 뒤 `ENGINE=webkit node web-ui-test.js <스크린샷 폴더>`(54). 3.9.0 에서 처음 돌려 실제 문제 하나를 찾았다 — 사파리는 닫은 창을 내려 둔 자리를 되살려서 다음 창이 중간부터 열렸다(`ui.js` `dialog()` 가 새로 뜰 때만 맨 위로, 떠 있는 채 바뀌는 서버 메뉴는 그 자리 그대로 — 3.13.0 부터는 창에서 이어 연 새 창도 맨 위로).
  거의 같은 순간의 `history.back()` 두 번을 사파리는 하나로 친다(한 겹만 닫힘). 업데이트 전에 열어 둔 3.8.0 화면도 새 서버에서 그대로 됨을 3.8.0 의 시험으로 확인함.
  **못 본 것 → 사용자가 한 번씩**: 실제 폰의 뒤로 가기(안드로이드 크롬·아이폰의 옆으로 밀기), 실제 운영에서 관리자 추가와 새 입금 소식. 예전부터 있던 것(안 고침): 이용권이 필요 없는 설정(`premiumMode=open`)의 계정 창에 "이용 기간: 1970. 01. 01." 이 보임(3.12.1 에서 고침) · 4칸 화면에서 키 안내의 "F / 문" 이 두 줄로 나뉨(3.14.0 에서 고침)
- **칭호 앞 그림 겹쳐 그리기 (3.9.2 = `cloud-15` 2026-12-23 — 앱은 2.8.2 = 빌드 #95)**: 사용자 신고 "이런식으로 글씨가 리펙이랑 깨지는 버그가 있는것같아 웹버전이야" — 도스온라인(26.4) 칭호 앞 그림이 검은 막대로. 사용자 결정: "게임처럼 그리기"(웹·앱 둘 다), 앱은 2.8.2 에 넣고 정식 출시 심사는 빌드 #94 그대로.
  원인 둘: ① 엔진이 숨긴 pack.mcmeta 를 못 찾아 26.4 용 오버레이를 안 읽었다(위 `PackFonts` — 숨긴 파일·먼저 나온 공급자·`glyphFor`) ② 웹 `glyphOf` 가 글꼴이 빈칸(+1)으로 정한 U+E000 을 다른 글꼴의 그림(5×22)으로 바꿨다.
  그 팩의 칭호 앞 그림은 8×8 픽셀 그림을 1화소 그림 글자(`dose_atm:ui` 의 `pix_줄_폭` — 1×16 칸에 한 줄만 점, h16 asc6)와 뒤로 당기는 빈칸(−1·−2·−4·−8)으로 점을 하나씩 찍어 그린다 → 하나씩 늘어놓으면 깨진다.
  규칙(웹 `glyphrules.js` 의 `layoutRun`·`planRuns`·`composeRun`·`runPlacement` = 엔진 `pack/GlyphRuns.kt` 의 `layout`·`plan`·`compose`·`placement` — **고치면 둘 다**): 그림 글자·빈칸 글자가 둘 넘게 이어진 곳(글자 부분은 팩이 그림으로 바꾼 글자만, 누르는 동작·설명이 같은 조각끼리만 — 합친 그림은 묶음 첫 조각 자리에 들어가 그 조각의 동작으로 눌린다)을 마인크래프트처럼 놓는다 — 펜 0 에서, 그림은 x 에 그린 뒤 (int)(0.5 + 자른 폭 × 배율) + 1, 굵게 +1·한 칸 옆에 한 번 더, 위 = 7 − ascent, 칸이 투명하면 폭 0, 긴 꽉 찬 띠는 안 그림 — 그 자리 가운데 아무것도 쓰지 않는 곳(그린 그림·앞으로 옮기는 빈칸·이어진 곳의 앞뒤 글이 쓰지 않는 곳)은 줄에서 뺀다(3.9.4 `hiddenCuts` = 엔진 `GlyphRuns.cuts` — 그 위에 겹쳐 쓴 배경 띠는 그대로, 장착 칭호 배지는 자리도 차지하지 않음).
  그림끼리 반 칸 넘게 겹치면 한 장으로 합친다(가까운 화소, 나중 그림이 위, 그림마다 조각의 글자 색을 곱함, 투명한 가장자리를 잘라 냄, 마인크래프트 한 칸에 화소 1~8). 예전처럼 하나씩 그리는 것: 겹치지 않는 묶음, 끝이 그린 범위보다 한참 왼쪽인 묶음(배경 띠 — `backgroundMarks`), 한도(그림 4,096개·칸 넓이 합계 4×1024×1024·원본 화소 합계 1024×1024·한 장의 넓이 1024×1024(마인크래프트 단위) — 악의적인 줄)를 넘는 묶음.
  웹 `glyphs.js` `compositeNode`: `<img class="glyph">` 한 장(`runPlacement`: 왼쪽 여백 = 그린 범위의 시작, 오른쪽 여백 = 펜 끝 − 그린 범위의 끝, `vertical-align` 으로 y 8 = 글자 기준선 — 위아래 2.5em 까지, 높이 2.5em 까지, 밝은 화면은 합친 그림에 `paleKind` 한 번).
  칸 화소는 칸·색마다 보관한다(`rawCell`) — 묶음의 그림 파일들이 한꺼번에 풀려 있지 않아도 합칠 수 있게(큰 그림 파일 둘이 서로를 내리며 끝없이 다시 받던 것: 고치기 전 23초에 708번, 고친 뒤 3번). 받지 못한 그림 파일이 있으면 빼고 그리되 합친 그림을 보관하지 않는다(60초 뒤 다시). 크기를 모르는 그림이 있으면 그 묶음은 다 올 때까지 안 그리되 묶음의 그림 파일은 한꺼번에 받는다(처음 만든 것은 앞 그림이 온 뒤에야 뒤 그림을 받아 웹 시험 "늦게 온 그림"이 실패했다).
  앱 `Glyphs.kt`: 줄마다 `Glyphs.plan`(`LinePlan` = `backgroundMarks` + `GlyphRuns.plan`) → `append(…, plan = …)`, 묶음은 `RunSpan`(ReplacementSpan — 폭 = 펜 끝, 자리는 `GlyphRuns.placement`(위아래 2.5배까지), 줄 높이는 그림이 글자보다 위아래로 나가는 만큼만) 한 장, 합친 그림은 `runImages`(8MB, 열쇠 글자도 셈). 줄 메뉴의 진단 글에 "[겹쳐 그림]"(웹·앱).
  `Wire.API` 1·`LINK_VERSION` 4·`TERMS_VERSION` 2 그대로. 웹 패치노트 3.9.2, 앱 패치노트 2.8.2 는 날짜 없이(= 아직 안 나감 — 2.8.2 에는 Play 경고 두 가지(fragment 1.0.0·edge-to-edge)도 넣기로 함).
  마지막 검토(별도 검토자)에서 고친 것: 오버레이 수(5만 개면 7초 → 0.1초), 누르는 동작이 다른 그림 버튼 둘이 한 장으로 합쳐져 둘째도 첫째의 명령을 보내던 것, 큰 그림 파일 둘의 끝없는 다시 받기, ascent 가 엉뚱한 그림이 줄 높이를 수천 배로, 오버레이에 숨긴 글꼴 설정을 읽던 것, 못 읽은 그림이 뒤의 공급자를 막던 것, 받지 못한 그림으로 만든 합친 그림을 보관하던 것.
    그대로 둔 것: 그림 파일을 받는 동안 그 묶음의 글자가 잠깐 안 보임, 같은 이름의 숨긴 파일이 여럿이면 하나만 봄.
  시험: `packfix` 32·`glyphrun` 31(엔진 `GlyphRuns` — 웹 시험과 같은 표·기대값)·`glyphs-test.mjs` 98(이번에 CI 에 넣음)·`web-test.js` 158·`web-touch-test.js` 111. 실제 도스온라인 팩(`dose7_158.zip` — 오버레이 20개, 그림 글자 208,607개, 받는 데 3.8초·29.1MB)으로: 시험 MC 서버를 `PACK_URL=<그 팩> GLYPH_JSON=<진단 글로 다시 만든 줄 json>` 로 띄우면 pack·stay 장면의 채팅 명령 `glyph` 가 그 줄을 보낸다 → 웹에서 8×6 한 장.
  **못 본 것 → 사용자가 한 번씩**: 실제 서버에서 웹 화면, 앱 화면(에뮬레이터에 팩이 없음 — 2.8.2 를 실제 폰에서 도스온라인 채팅으로)
- **칭호 앞 그림과 칭호 사이 · 진단 글 끝까지 (3.9.3 = `cloud-16` 2026-12-23 — 앱은 2.8.2 = 빌드 #95)**: 3.9.2 를 올린 뒤 사용자 신고(실제 서버의 웹) "아직 문제는 좀 있어보이긴해" — 토끼 그림(8×8)과 [검사장] 배지 사이가 약 68칸(게임은 4칸쯤).
  붙여 준 진단 글이 81줄 한도에서 잘려(#33 의 빈칸 −8 +8 +4 까지) 배지 부분을 못 봄 → **원인은 가설**: 3.9.2 의 동작 나누기가 빈칸 글자까지 나눠서, 누르는 동작·설명이 다른 빈칸만 모인 곳(뒤로 당기기 포함)은 묶음이 겹치지 않아 그리지 않았고 그 펜 이동을 잃었다.
  고침(웹 `planRuns` = 엔진 `GlyphRuns.plan`): 그림 글자의 동작이 바뀌는 곳에서만 나누고 빈칸 글자로는 나누지 않는다 — 앞 묶음과 동작이 같은 빈칸은 앞 묶음에(3.9.2 와 같음 — 배경 띠 판단을 바꾸지 않게), 그 뒤의 빈칸은 뒤 묶음의 앞에(왼쪽 여백), 그림 글자가 끝난 뒤의 빈칸은 마지막 묶음에.
  합친 그림은 묶음의 **첫 그림 글자** 자리(`runs` 의 열쇠 — 예전에는 묶음 첫 글자)에 들어가 그 조각의 동작으로 눌린다. 뒤 묶음이 하나씩 그리는 묶음(겹치지 않음)이면 그 앞의 빈칸은 예전처럼 버린다.
  진단 글(웹 `describe`·앱 `Glyphs.describe`)은 2,000줄까지(넘으면 "… N개 더") + 끝에 **줄 데이터**(받은 조각 그대로의 JSON — 웹은 화면이 받은 것, 앱은 `Wire.text`, 10만 자까지) → 복사해 보내 주면 시험 MC 서버 `GLYPH_JSON` 으로 그 줄을 그대로 다시 만들 수 있다.
  실제 도스온라인 팩으로: 진단 글의 #0~#33 그대로 + 가정한 뒷부분(#33 끝에 −64, 설명이 다른 배지가 +64 로 시작하고 그림이 겹침)을 보내 보니 고친 뒤에는 토끼 뒤 4칸에 배지(고치기 전 규칙으로는 68칸 — 사용자 화면과 같은 폭, 계산).
  시험: `glyphrun` 36·`glyphs-test.mjs` 105·`packfix` 32·`web-test.js` 158·`web-touch-test.js` 111·`notes-test` 19·`patchnotes` 19. **못 본 것 → 사용자가 한 번씩**: 사용자의 그 줄 — 3.9.3 을 올린 뒤에도 벌어져 있으면 그 줄의 '그림 글자 정보'(이제 줄 데이터까지)를 다시 받아 그대로 다시 만들어 볼 것
  → **3.9.3 을 올린 뒤에도 벌어져 있었다 — 가설은 틀렸고(그 줄은 모든 조각의 동작이 같았다) 진짜 원인은 3.9.4.** 3.9.3 의 나누기 고침은 해가 없어 그대로 둔다
- **숨기는 칭호가 빈칸을 남기던 것 (3.9.4 = `cloud-17` 2026-12-23 — 앱은 2.8.2 = 빌드 #95)**: 사용자가 그 줄의 진단 글 전체 + 줄 데이터를 보내 줌("아마 역할칭호 앞에 있는 다른 칭호때문에 그런것으로 판단됨", "다른 칭호들도 그런게 있거든? 그것들도 다같이 고쳐야해").
  그 줄을 시험 MC 서버 `GLYPH_JSON` 으로 그대로 다시 만들어 진단 글이 사용자 것과 같음을 확인 → 원인: 토끼 그림(#0~#33) 바로 뒤의 기본 글꼴 U+E483 = 장착 칭호 '법봉이' 배지(102×17 h8, 꽉 참)가 꽉 찬 긴 띠 규칙(1.5.13 부터, 공지의 배경 띠용)에 걸려 안 그려지면서
  묶음 안에서는 펜을 약 49칸 옮겨서(3.9.2 부터 — 그 전에는 하나씩 그려 자리도 없었다) 그만큼 빈칸. 도스온라인 팩에서 이 규칙에 걸리는 글자는 707개(기본 글꼴의 장착 칭호 136종 등).
  사용자 결정(2026-12-23, 처음 만든 "게임처럼 모두 그리기"를 보고): **"예전처럼 숨기고 빈칸 없애기"** — 사용자는 처음부터 "역할 칭호와 맨 앞 짧은 그림만 보이고 나머지 칭호는 안 보이게" 만든 것으로 알고 있었다(실제로는 띠 규칙이 그렇게 만들어 온 것).
  고침(웹 `hiddenCuts`·`layoutRun` = 엔진 `GlyphRuns.cuts`·`layout`): 이어진 곳(묶음으로 나누기 전)을 한 번 놓아 보고, 숨기는 띠가 차지하는 범위에서 다른 것이 쓰는 곳 — 그린 그림·앞으로 옮기는 빈칸(띄어쓰기·투명 그림)이 지나가는 곳, 이어진 곳의 시작 앞(앞의 글), 끝 펜 뒤(뒤의 글) — 을 뺀 나머지를 줄에서 뺀다.
  모든 그림·묶음 끝에 같은 자리 바꾸기(`at` = 그 앞에서 뺀 길이만큼 왼쪽으로, 뺀 곳 안이면 그 시작으로)를 써서 묶음을 나눠도 자리가 같고, 위에 겹쳐 쓴 배경 띠·띄어쓰기·마개 그림은 서로의 자리가 그대로다. 정렬한 범위와 이진 탐색이라 6만 자 악의적인 줄도 0.1초 안. 묶음을 배경 띠로 보고 하나씩 그릴지(끝이 그린 범위보다 한참 왼쪽)는 **빼기 전 자리**로 본다(웹 `mc`·엔진 `mcLeft`·`mcRight`·`mcEnd` — 빼고 나면 그린 폭만 줄어 [그림 · 숨긴 칭호 · 글을 겹쳐 쓰는 배지] 가 배경으로 보여 하나씩 그려지고 그림이 다시 깨진다).
  마지막 검토(별도 검토자) 세 번에서 바꿈: 처음 것(바로 뒤의 뒤로 당기기만 보던 `pullBack`)은 칭호 뒤의 짧은 뒤로 당기기가 앞 그림을 덮거나 묶음을 배경으로 잘못 보게 했고 여러 조각 띠·0칸 글자·섞인 이동·다음 묶음의 뒤로 당기기를 놓쳤다.
  둘째 것(띠마다 배경인지 정하고 칭호의 범위를 통째로 빼기)은 띠 뒤의 마개 그림 위로 글이 겹치고, 띠 끝의 픽셀 그림이 어긋나고, 묶음을 나누면 자리가 달라지고, 띠마다 앞의 뺀 범위를 모두 훑어서 악의적인 줄이 웹 1.7초·폰 몇 초였다. 셋째 검토는 배경 판단(위)을 찾았다.
  앱은 엔진을 그대로 써서 같이 고쳐짐. 하나씩 그리는 띠는 전부터 자리가 없었다. 그대로 둔 것: 띠와 뒤로 당기기 사이에 보통 글자(띄어쓰기 포함)가 끼면 이어진 곳이 끊겨 따로 정한다 — 이어진 곳의 끝에 있던 띠의 자리는 빠지므로, 뒤의 이어진 곳이 한 장으로 합쳐져 뒤로 당겨 그리면 그만큼 더 왼쪽(앞의 글 위)에 놓일 수 있다(드묾 — 막으려면 이어진 곳끼리 자리를 이어 봐야 하는데 보통 글자의 폭을 모른다), 뒤로 당겼다가 다시 앞으로 옮기기만 하고 아무것도 그리지 않은 띠 자리는 남는다(드묾).
  시험: `glyphs-test.mjs` 129·`glyphrun` 59(사용자 줄 모양 그대로·칭호 뒤 −8·그림+칭호+−5+그림·여러 조각 배경 띠·0칸 글자·섞인 이동·띠 가운데로 돌아온 점·음수 높이 그림·팩에 없는 글자·마개·겹쳐 쓴 글의 띄어쓰기·겹친 띠 둘·검토자의 장면 S1~S3·묶음을 나눠도 같은 자리·글을 겹쳐 쓰는 배지·악의적인 줄 — 3.9.3 코드로 117/128, 둘째 것으로 119/128, 배경 판단을 고치기 전 128/129)·웹과 엔진이 무작위 8만 2천 줄(소수 이동 포함 — 엔진은 이동을 Float 로 두어 1e-4 안의 차이)에서 같은 답·`web-test.js` 158·`web-touch-test.js` 111·실제 도스온라인 팩으로 사용자 줄(토끼 → [검사장] 4칸)과 707개 전부
- **서버 메뉴·다이얼로그 (3.9.5 — 앱 2.8.3, 설계 `docs/superpowers/specs/2026-12-23-dialog-design.md`)**: 사용자 "도스온라인이 넘어오면서 일반 메뉴창에서 ( 인벤창 ) 다이얼로그 메뉴창으로 바뀐거야 … 다이얼로그 형식도 열 수 있게" → 1단계 "메뉴 창으로 + 버튼".
  1.21.6+ 다이얼로그는 전부터 ViaBackwards 의 `ChestDialogViewProvider` 가 상자 메뉴로 흉내 낸다(채팅의 다이얼로그 링크도 `/vv_<UUID>` 로 와서 열린다). 새로 연 것은 **빠른 동작 키·ESC 화면으로만 열리던 것**:
  엔진 `via/ServerDialogs`(`#minecraft:quick_actions`·`#minecraft:pause_screen_additions` 태그 다이얼로그 → 하나면 그것, 여럿이면 목록 → `DialogViewProvider.openDialog`), 있는지 = `SessionStatus.serverMenu`(로그인·`UPDATE_TAGS` 때 다시 봄, `Wire` 키 `serverMenu`)
  → 앱 채팅 화면 위 줄 [☰]·웹 서버 머리 줄 [☰] (`#btn-smenu`), 누른 뒤 5초·보던 메뉴를 서버가 닫은 뒤 1.5초 안에 열린 메뉴는 자동 클릭 규칙이 있어도 창으로. 클라우드 `RunHandle.openServerMenu`·링크 소식 `serverMenu`(**`LINK_VERSION` 4 그대로** — 예전 접속용 서버는 모르는 소식을 무시)·`POST servers/{id}/menu/open`.
  열지 못하면(ViaBackwards 다이얼로그 코드의 오류) `SafeViaCodec` 이 채팅 안내 줄 "서버가 보낸 창(다이얼로그)을 열지 못했습니다: <원인>"(10초에 한 번). 다이얼로그 단추의 번역 키(`gui.ok` 등)는 `ChatText.Translations`.
  (도스온라인에서 안 뜨던 원인은 3.9.6 에서 찾아 고침 — 아래)
  시험: `dialog <포트>`(43, 바닐라 26.4.1 + `tools/test-server/dialog-pack/` — 띄우는 법은 그 폴더 README)·`dialognote` 8(CI)·`web-dialog-test.js` 11·`web-test.js` 119(walk·pack 없이)·`web-touch-test.js` 111·`nodeunit` 100·`webapi` 185·`wire` 15
- **도스온라인 서버 창 (3.9.6 = `cloud-19` — 앱 2.8.3 = 빌드 #97 에 함께, 2026-12-23 릴리스함)**: 사용자가 내 PC 의 시험 클라우드(`localhost:18800`, 자기 계정으로 도스온라인)로 직접 보며 고침 — "열면 아무것도 안떠있어", "url같은거 … 메뉴로 인식", "상품 … 버튼1, 버튼2", "page 뭐시기 영어로 … 배치도 엉망" → 사용자 결정 "빠른 정리 + 인게임 설계": 이번에는 메뉴 창을 정리하고, 인게임처럼 그리기(2단계)는 설계부터 따로.
  도스온라인의 창: `dialog_list`(다이얼로그 목록은 비었음) + 본문 `plain_message` 하나에 그림 글자로 창 전체를 그리고, 누르는 곳은 본문 글의 `click_event`(`custom` id `dose:menu` 등 + payload, run_command, open_url)·설명은 `hover_event`(show_text, 상점 상품은 show_item 의 `custom_name`·`lore`). 열려 있는 창을 약 0.45초마다 다시 보낸다.
  **빈 창이던 원인**: ViaBackwards 가 본문을 바꿀 때 쓰는 글 변환(mcstructs, `ChatUtil.fixStyle`)이 `custom`·`show_dialog` 누르기를 몰라 실패 → 빈 상자. 고침: 엔진 `via/AppDialogViewProvider`(ViaBackwards `ChestDialogViewProvider` 를 이어받음 — `ViaSetup` 이 SHOW_DIALOG 처리를 `ServerDialogs.show` 로 바꿔 끼움, 실패는 `ServerDialogs.Failure` → 채팅 안내 줄)
  (**바꿔 끼우는 때는 `ViaSetup.prepare` 가 1.21.6→1.21.5 의 변환 데이터를 다 읽은 뒤** `ensureInstalled` — ViaVersion 은 그 프로토콜의 패킷 처리를 데이터를 읽은 뒤 백그라운드에서 등록한다. 시작 단계(`AppPlatformLoader.load`)에서 바꾸면 PC 는 빨라서 됐지만 에뮬레이터에서는 "no handler to replace" 로 Via 초기화 전체가 멈춰 체험 서버까지 접속이 안 됐다 — smoke 에서 찾음)
  + `via/DialogClicks`(본문의 누르는 글 조각을 버튼으로: 이름 = 보이는 글(2글자 이상) → 아니면 show_item 아이템 이름(그림 글자만이면 설명 마지막 줄을 붙임) → 설명 첫 줄 → "버튼 n", 설명 줄 = 설명(12줄·줄마다 100자), 버튼 200개·노드 2만·깊이 48·글 20만 자 한도. 버튼 아이템에 설명 줄 — `getButton`).
  같은 제목의 창이 다시 오면 그 창의 내용만 바꾸고 보던 쪽 그대로(`refresh` — 예전에는 0.45초마다 "서버 메뉴 열림" 이 채팅에 쌓이고 첫 쪽으로). 큰 상자(54칸, `generic_9x6`)로 열어 한 쪽에 45개(아래 줄 45 = 닫기 등, 53 = 쪽 넘기기 "다음 쪽 ▶ (n/m)", 마지막 쪽 다음은 첫 쪽) — ViaBackwards 의 27칸(18개)·영어 "Page navigation"·둘째 쪽 첫 칸을 누르면 닫기까지 눌리던 버그를 대신함.
  답 기다리기 화면(after_action `wait_for_response`)은 시각을 엔진이 잰다(`waitingItems` — 처음 1초 "서버의 답을 기다리는 중…", 그 뒤 "뒤로 (4)" … "뒤로", 1초 뒤부터 누르면 닫힘): ViaBackwards 5.13.2 는 그 시계를 1초마다(20틱 주기) 돌리면서 20번에 한 칸씩 넘겨 "뒤로" 가 20초 뒤에야 눌렸고 처음에는 "참나무 버튼" 으로 보였다.
  주소(`open_url`, http·https 만, 2048자)·복사(`copy_to_clipboard`, 1만 자) 단추는 ViaBackwards 의 모루 창 대신 화면이 묻게: 채널 속성 `ViaSetup.DIALOG_HOOKS` → `SessionListener.onDialogAction(action, value)` → 앱 `ChatPanel` 확인 창(채팅 링크와 같은 `confirmOpenUrl`) / 클라우드 링크 소식 `dialogAction`(예전 접속용 서버는 무시 — `LINK_VERSION` 4 그대로) → SSE `dialogAction {sid, action, value}`(저장 안 함) → 웹 `session.js` 확인 창.
  메뉴가 서버 창인지 = `Menu.dialog`(`ServerDialogs.isDialogWindow`, `Wire` 키 `dialog` — `Wire.API` 1 그대로): 웹·앱 모두 칸 번호·자동 클릭 추가를 빼고 창의 글(종이 아이템)은 버튼이 아닌 글로 맨 위에, 앱은 누르면 바로(길게 = 설명).
  **보낸 채팅**: 일반 채팅은 "나: …" 줄을 남기지 않고 명령어(`/`)만 남긴다(웹 `Sessions.chat`·앱 `ChatPanel.send`, 사용자 요청 "명령어만 채팅에 한번 더 띄우고, 채팅칠때는 그냥 메세지만 나가는거 보이도록" — 서버가 돌려준 줄과 두 번 보였다). 채팅 기록 파일에도 명령어만.
  찾아보기용: `-Djamsuham.viaDump=<폴더>` 면 변환에 실패한 패킷(`via-*.txt`, 20개)과 받은 다이얼로그(`dialog-*.txt` = base64 NBT, 숫자만 다른 것은 하나, 200개)를 적는다 — 도스온라인 창 분석에 씀. `harness dialogclicks <NBT 를 푼 json>` 이면 그 창의 버튼을 찍는다.
  **시험 서버는 `difficulty=peaceful`** (밤에 몹이 시험 플레이어를 죽이면 창이 닫혀 시험이 들쭉날쭉했다).
  시험: `dialog <포트>` 64(시험 데이터팩에 도스온라인 모양의 `test:glyph` — 항목 50개·주소·복사·상품, 답 기다리기 `test:wait`)·`dialogclicks` 26(서버 없이, CI)·`dialognote` 8·`web-dialog-test.js` 16·`web-test.js` 119·`nodeunit` 100·`webapi` 185·`chatlog` 19·`wire` 15, 앱 두 판 컴파일.
  실제 도스온라인 창(메인 메뉴·접속 보상·잠수 상점·상품 화면)은 사용자가 웹으로 확인함. **못 본 것 → 사용자가 한 번씩**: 앱 화면의 서버 창(에뮬레이터에 도스온라인이 없음), 20시간 보상 받기 단추(받을 수 있을 때)
- **게임 연결 (3.10.0, 모드 1.0.0 — 설계 `docs/superpowers/specs/2026-12-24-web-mod-linking-design.md`, 계획 `…/plans/2026-12-24-web-mod-linking.md`)**: 마인크래프트 모드가 웹 회원에 붙어 잠수를 보고 켜고 끄고, 잠수 중인 서버에 들어가면 잠수가 비켜 준다. **3.10.0 은 따로 내지 않고 3.11.0 으로 한 번에 냈다** (`cloud-22`·`mod-4`, 2026-12-24).
  - 연결: 웹 계정 창 [게임·앱 연결] → `POST link/code`(8글자 `K7PM-4XQD`, 5분·한 번, 회원마다 웹에서 만든 것 하나 + 앱에서 만든 것 하나, 메모리에만) → 기기가 `POST link/claim {code, client: game|app, …}` → 토큰. 토큰 종류는 `web`·`game`·`app` 이고 **적어 둔 경로만 된다** (`HttpLink.kt` `gameMay`·`appMay` — 새 경로를 만들면 여기 적기 전에는 게임·앱에서 403). 연결한 앱도 `POST link/code` 로 코드를 만든다(3.11.2) — **앱이 만든 코드로는 게임만 이을 수 있다**(`LinkCodes.Code.app` = 코드를 만든 앱의 토큰 해시: 앱 토큰을 훔쳐도 새 앱 토큰을 못 얻는다. 게임이 할 수 있는 것은 앱도 다 할 수 있다). 그렇게 이은 게임의 토큰에는 그 앱이 적혀 있어서(`TokenRec.by`) **웹에서 폰을 로그아웃시키면 그 게임도 함께 로그아웃된다**(`DataStore.revokeDevice` — 잃어버린 폰을 주운 사람이 자기 게임을 이어 두었을 수 있다). 폰에서 스스로 연결을 끊은 것이면 게임은 남는다.
    기기 목록에 "게임 · 26.4.1 (Windows)"·"앱 · Galaxy S24". 주인·관리자의 게임은 웹에서 '운영 허용' 을 켠 기기에서만 운영(입금 확인·회원 찾기와 기간)이 된다. 판매 설정·관리자·정지·키는 웹에서만.
  - **자리** = 같은 마인크래프트 계정 + 같은 `Wire.addressKey(주소)`. 누가 있는지는 `Games.kt`(메모리에만): 게임·폰이 `POST presence {run, playing}` 을 1분마다 보내고 150초 소식이 없으면 끝난 것. `run` = 게임을 켤 때마다(폰은 잠수를 켤 때마다) 새 번호.
  - 가벼운 소식 `events?only=control&run=`: 채팅·좌표·자동 명령어 없이 서버마다 `on`·상태 글·`presence`·`takeover {sid, run?, by}`·`resume {sid, run}`. `MemberHub.controls` 에 있고 전체 소식(`subs`)과 따로다.
  - 이어받기: 게임은 `stop {take, run}` → `on` 이 꺼지면 들어감(최대 8초), 웹에서 [시작] 은 게임·폰이 있으면 409 `in_use`(`holder`·`label`·`canTake`) → 물어보고 `start {take}`. '다음부터 묻지 않기' = 회원 설정 `takeNoAsk`. 게임은 들어갈 때 묻지 않는다.
    나오면 10초 뒤 모드가 `start` 를 보내 되돌린다(모드의 '다시 켜기' 스위치). 그 `start` 는 `{restore: true}` 이고, 그 사이 사람이 이 자리의 잠수를 껐으면(`SessionBox.turnedOff`, 메모리에만) 서버가 409 `turned_off` 로 거절한다 — 사람이 누른 시작(`{}`)은 그대로 켠다.
    **게임이나 PC 가 튕겨서 꺼졌으면 저절로 켜지 않는다**(설계에서 정함) — 같은 PC 에서 다시 켠 게임이 10분 안에 들어오면 앞의 것이 끊은 잠수를 물려받아(`Games.inherit`), 나올 때 되돌린다.
    누군가 나오기를 기다리는 동안(`start {take}`·폰의 `take`) 끊기를 눌렀거나 게임이 들어왔으면 켜지 않는다. 폰이 들어가면 같은 자리의 다른 폰은 모두 나온다.
    운영 소식(입금)은 웹 화면과 '운영 허용' 을 켠 게임에만 간다. 이용 기간이 끝나고 7일 뒤 정리에서, 게임·앱을 그 안에 쓴 회원의 서버 목록은 남긴다(로그인 정보는 지움).
  - 웹: `link.js`(코드 창·기기·[모드 받기]), 목록의 "게임에서 플레이 중". 시험: `gamelink` 85(CI)·`node tools/test-server/cloud/web-link-test.js` 66.
- **마인크래프트 모드 (`mod/`, Fabric 1.20.1·1.21.4·26.3·26.4·26.4.1, 1.0.0)**: 읽을 것은 `mod/README.md`(폴더·빌드·지킬 것·새 버전 넣는 법). `mod/core` = 마인크래프트를 모르는 자바 17(통신·판단, 단위 시험 390), 나머지는 버전마다 얇은 층. 카페테리아의 화면·입력 방식을 가져와 썼다.
  - CI `jamsu-mod.yml`: core 시험 → 버전마다 xvfb 로 진짜 게임 + 바닐라 서버 + 진짜 jamsu-cloud 에서 23항목 → main 에서만 릴리스(`mod-N` 과 늘 같은 주소의 `mod` — 웹의 [모드 받기] 가 이것을 가리킨다, 없으면 404). 시험만 하려면 `mod/**` 를 고친 새 커밋을 `mod-test` 브랜치에 푸시. **게임은 이 PC 에서 띄우지 않는다.**
  - 26.x 바닐라 서버는 화이트리스트가 기본으로 켜져 있다 → 시험 서버에 `white-list=false`·`enforce-whitelist=false`.
  - **모드는 나온 자리에 켜진 잠수나 다른 표시(`presence` 의 app·game·other)가 보이면 되돌리지 않는다** (`Play.turnBackOn`) → 서버는 그 게임을 기다리는 폰을 가벼운 소식의 `presence` 에서 뺀다(`presenceJson(control = true)`). 이미 나간 모드 1.0.0 이 읽는 소식이므로 뜻을 바꾸지 말 것.
  - 나온 까닭은 글로도 가린다(`LeaveReason` — 서버 종료·재시작·점검·연결 끊김이면 되돌리고, 나머지는 킥으로 봐서 되돌리지 않는다). 새 문구가 보이면 여기와 `LeaveReasonTest` 에 더한다. 켜 달라고 보낸 직후 같은 서버에 다시 들어가면 먼저 끊는다(`Jamsu.on`).
  - 못 본 것: 0.5초(끊긴 것을 본 뒤 들어가기까지)로 모자란 서버가 있는지, 루나·Feather. Modrinth 는 나중에.
- **앱 연동 (3.11.0, 앱 2.9.0 GitHub 판 · 2.10.0 부터 Play 판도 — 설계 `docs/superpowers/specs/2026-12-24-app-linking-design.md`, 계획 `…/plans/2026-12-24-app-linking.md`)**: 사용자가 고른 방식 A = 클라우드 잠수를 앱의 원래 화면에서 폰 잠수와 똑같이(채팅·지도·걷기·문·아이템·메뉴).
  - 연결: 설정 → "웹·게임 연결"(2.9.0 에서는 "웹과 연결") 카드에 웹의 코드. 회원 하나에 하나, 토큰은 Keystore(`TokenCrypto`). [연결 끊기] 는 이 폰만 — 서버는 폰에 남는다. 예전 연결 기록은 처음 켤 때 지운다. **연결하지 않으면 화면이 예전과 똑같아야 한다.**
  - 서버 목록은 하나: `ServerEntry.cloudId`(웹의 id)·`cloudAccount`, `cloud` = **[시작] 을 누르면 어디서 잠수할지** (바꿔도 웹의 서버를 지우지 않고, 도는 폰 잠수를 끊지 않는다). 처음 연결할 때 같은 계정·주소는 묶고(폰의 id 유지, 웨이포인트는 합침), 설정이 다르면 "어느 쪽 설정을 쓸까요?"(답할 때까지 둘 다 안 고침, `undecided`), 폰에만 있는 것은 "웹에도 넣을까요?" 를 한 번 묻는다. 서버 설정을 고치는 사이 웹에서 바뀐 칸은 손대지 않았으면 웹의 것을 따른다(`ListSync.rebase`). 웹에서 지운 서버는 폰에 남고, 함께 쓰는 서버를 폰에서 지우면 웹에서도 지운다. 판단은 core `ListSync`.
    함께 쓰는 것: 서버 설정·자동 명령어·웨이포인트·차단 목록·`takeNoAsk`. 따로 두는 것: 버리기 잠금·화면 설정·그림 글자 스위치·채팅 기록 파일.
  - **폰 자리** (core `PhoneSeat` 판단 + `SeatDesk` 통신, 앱 `PhoneSeats`): 함께 쓰는 서버에서 폰 잠수를 켜기 전에 `presence {run, playing}` 으로 묻는다 → 비었으면 들어감, 누가 있으면 물어보고 `take: true`. 우리 서버에 닿지 않으면 예전처럼 그냥 시작. 나중에 켠 쪽이 이기고, **게임에게는 늘 비켜 주고 쉬다가**(`rest`) 돌아온다.
    언제 돌아갈지는 서버가 정한다(`Games.kt` `Rest`): 모드가 `start` 를 보내면 클라우드를 켜지 않고 폰에 `resume`, 게임이 꺼졌으면(소식 연결 끊김) 1분 뒤 `resume`, 나왔는데 30초 안에 `start` 가 없으면 `takeover by end`(폰 잠수 끝). 게임이 들어와 있으면 답이 없는 폰(인터넷 끊김)도 나온 것으로 본다. 이용 기간이 없어도 폰 자리는 된다.
    폰 잠수가 있는 동안에만 앱이 뒤에 있어도 가벼운 소식 연결 하나를 유지한다.
  - 걷기: 웹과 같은 입력 녹음(3.7.0). core `Pilot`(= `steer.js`)·`Follow`(= `follow.js`)·`CloudWalk`(= `move.js`·`map.js` 의 판단)가 엔진의 `Body` 를 `Terrain`(= `World` 또는 받은 `NearShapes`) 위에서 돌린다. **한쪽을 고치면 다른 쪽도** — `harness pilot`(30)이 웹 시험의 호출을 그대로 되풀이해 견준다. 앱의 `CloudMap` 은 지도 요청·움직임 소식을 `MapPanel` 에 잇는다.
  - 앱에는 결제·가격·구매 안내를 넣지 않는다: 이용 기간이 없으면 "이용 기간이 없어 클라우드에서 잠수할 수 없습니다" 까지만.
  - 시험: `applink` 92·`phonelink` 60(둘 다 CI)·`pilot` 30·`harness cloud` 62(앱의 통신 코드 그대로)·`patchnotes` 31, 에뮬레이터는 `smoke.yml` 의 `link` 작업(`gh workflow run smoke.yml --ref <브랜치> -f only=link`): 시험 클라우드(`JAMSUHAM_CLOUD_URL=http://10.0.2.2:18787`)에 코드로 연결 → 어느 쪽 설정을 쓸지 → 클라우드 잠수의 채팅·지도·문·걷기·웅크리기 → 폰 ↔ 웹 ↔ 게임 자리 바꾸기 → 연결 끊기 → 다시 연결 (2026-12-24 모두 눌러 봄). 목록의 단추는 서버 이름으로 찾아 누른다(`ui.py tapnear` — 서버 넷이 한 화면에 다 안 들어간다). PC 쪽은 `tools/screenshots/link-host.sh`·`link-web.js`, 앱 쪽은 `link.sh`, 아티팩트 `link-shots`.
  - **`TERMS_VERSION` 을 올리면 연결한 앱·게임도 모두 막힌다** (`whoAgreed` → 403 `terms_required`, 회원이 웹에서 동의할 때까지). 모드는 이 거절을 알지만 앱(2.11.0 까지)은 몰라서 "웹에 닿지 않음"으로 보이고, 그때 함께 쓰는 서버를 고치면 폰에만 있는 서버로 갈라진다(`CloudHub.pushed`) → 올리기 전에 앱·게임 토큰을 빼 줄 것. 연결이 생긴 뒤로 올린 적은 없다.
  - 못 본 것 → 사용자가 한 번씩: 실제 폰에서 연결·클라우드 잠수 걷기, 폰 잠수 중 게임으로 들어갔다 나오기, 제조사 절전이 쉬는 폰을 죽이는지. 심사용 연결 방법(Play)·서버 20개 한도는 안 정함.
- **폰마다 들어가고 나가기 (3.12.0 = `cloud-25`, 패치노트 글만 고친 `cloud-26` · 앱 2.11.0 = 빌드 #101, 2026-12-25 릴리스함 — 설계 `docs/superpowers/specs/2026-12-25-phones-join-separately-design.md`, 계획 `…/plans/2026-12-25-phones-join-separately.md`)**: 사용자 신고 "A폰에서 접속을 나가면 B폰도 접속이 같이 나가지는 문제" → "폰마다 들어가고 나가기".
  잠수는 여전히 서버 항목마다 하나이고, **서버가 잠수마다 들어와 있는 폰(앱 토큰의 해시)을 적는다**: `ServerFile.phones`(회원의 서버 파일, 서버를 지우면 같이). 폰은 자기가 들어 있는 잠수만 비춘다.
  - 규칙: 누가 켰든(다른 폰·웹·게임) 저절로 들어가지 않는다 → [들어가기] = `start`(이미 켜져 있으면 폰만 더함). 새로 켜면 켠 폰 하나만(웹·게임이면 비움), 게임이 끊었던 것을 되돌리는 `start`(`restore` 또는 그 게임이 끊은 자리 — `Games.tookFrom`)는 손대지 않음.
    `POST servers/{id}/leave`(앱만) = 이 폰만 뺌, 마지막 폰이면 끔(웹에서 켠 것도), 안 들어온 폰이면 아무 일 없음, 켜져 있지 않으면 끔(기다리던 시작 취소). `stop` 은 누가 부르든 모두 끔 — 예전 앱(2.10.0)의 [끊기] 가 이것이라 두 폰 모두 2.11.0 이어야 따로 된다.
    로그아웃·연결 끊기는 그 폰을 빼기만 하고 끄지 않는다. 폰이 그 자리에서 직접 잠수하면(`enterPhone`) 비운다. 끊어도 목록은 남겨 둔다(다음에 켤 때 새로 정함 — 바로 비우면 꺼지는 동안 폰들에 [들어가기] 가 번쩍인다).
  - 주고받는 것: 세션 JSON·SSE `phones [{id = 해시 앞 12자, label}]`(바뀔 때만, `status` 보다 먼저), hello 의 `device` = 이 연결의 번호. `Wire.API` 1·`LINK_VERSION` 4·가벼운 소식(모드)·웹 화면은 그대로. 예전 서버(`device` 없음)에서는 앱도 예전처럼 저절로 비추고, 끊기는 늘 `leave` 를 먼저 보내서 `not_allowed` 로 거절될 때만 `stop`(`CloudClient.leave`) — **`device` 를 아직 못 받은 것(앱을 막 켬)을 예전 서버로 여기고 `stop` 을 보내면 다른 폰의 잠수까지 꺼진다.**
  - 앱: 판단은 core `PhonesIn`(들어와 있는지·글), `CloudHub.inside`·`joinable`(안 들어간 채 도는 잠수)·`others`(함께 들어와 있는 폰)·`stop(all)`. 안 들어간 동안의 채팅은 `spare` 에 모였다가 들어갈 때 이어진다. 혼자면 [끊기] 한 번(예전과 같음), 다른 폰도 있으면 [나가기] → 이 폰만 / 잠수 끄기.
  - 시험: `applink` 123·`phonelink` 69(CI), 에뮬레이터 `link.sh` 2번 끝(둘째 폰은 `link-web.js phone2`). 알아 둘 것: 앱을 지웠다 다시 깔면 새 폰이다 — 그때 켜져 있던 잠수에는 옛 번호가 남아 [나가기] 로 안 꺼진다([잠수 끄기] 로 끔).
- **이용권이 며칠 남았는지 (3.12.1 = `cloud-27`, 2026-12-29)**: 사용자 요청 "웹페이지에 잠수크래프트 자신의 라이센스가 며칠남았는지 확인할수 있는 방법이나, 표시가 추가되면 좋을듯함. ui를 망치지 않는 선에서".
  새 칸을 만들지 않고 머리 줄의 이용권 글(`이용권 ~ 날짜`)만 남은 날로: 컴퓨터 `이용권 23일 남음 · 동시 0/2`(마지막 날 `오늘 끝남`), 폰 `D-23`·`D-DAY`(영어는 `23d`·`Today` — 더 길면 360px·아주 크게에서 제목이 잘린다). 끝나는 때는 계정 창의 이용권 칸과 마우스 설명(`title` — 같은 글 `statusText`).
  7일부터 `.lic-badge.soon`(주황 바탕 + 보통 글자 색 — 밝은 화면에서 주황 글자는 대비가 2.5 라 안 읽힌다. `ui.js` `SOON_DAYS` = 운영 화면의 "곧 끝남"). 날수는 화면이 `until` 과 서버의 시각(`state.clockAhead`)으로 센다(`ui.js` `daysLeft` = `License.kt` 의 `daysLeft` 와 같은 셈, 한국 날짜 — 창을 열어 둔 채 밤 12시가 지나도 5초 안에 바뀜, 지났으면 서버가 알리기 전까지 `끝남`). 기한 있는 무료 이용(premium.txt)도 센다.
  검토에서 찾아 함께 고친 예전 문제: 실시간 연결이 끊긴 사이 이용 기간이 바뀌면 새로고침할 때까지 예전 것이 보였다 → `onHello` 가 hello 의 `license` 를 쓴다(그대로면 다시 그리지 않음 — 이용권 화면에 넣던 키가 지워지지 않게).
  주인·관리자의 폰 머리 줄에는 여전히 없다([운영] 자리 — 계정 창에). 서버(Kotlin)·앱·모드는 그대로. 시험: `web-admin-test.js` 85·`web-touch-test.js` 111·`web-ui-test.js` 55·`web-test.js` 159
- **건의·문의 (3.13.0 — 3.14.0 과 함께 `cloud-28`, 앱은 2.12.0 = 빌드 #102, 2027-01-02 릴리스함. 설계 `docs/superpowers/specs/2026-12-29-feedback-panel-design.md`, 계획 `…/plans/2027-01-01-feedback-panel.md`, 대신 정한 것과 미뤄 둔 것 `…/plans/2027-01-01-feedback-panel-decisions.md`)**: 사용자 요청 "웹이랑 앱에 건의사항 / 문의사항 패널 따로 만들어서 운영 패널에서 확인 가능하게 … 사진이랑 그런것도 첨부할 수 있게 하고, 처리중 / 처리완료 그리고 뭐있지 기각? 암튼 그 이상한거 올리면 기각하고 바로 라이센스 뺄 수 있게".
  회원이 글(건의·버그·문의·이용권·입금)과 사진을 보내고, 주인·관리자가 운영 → 건의·문의 탭에서 답하며 상태를 바꾼다: 접수됨(new) → 처리중(working) → 처리완료(done)·기각(rejected), 끝난 것은 처리중으로만 되돌림.
  **앱 화면은 앱 2.12.0** (계획 `…/plans/2027-01-01-feedback-app.md`, 대신 정한 것 `…/plans/2027-01-01-feedback-app-decisions.md`) — 아래 "앱". 앱에서는 이용권·입금(`pay`)이 목록·소식·주소 어디에도 없는 것으로 보인다 — Play 결제 정책.
  - 서버: `Feedback.kt` = 담아 두는 곳과 규칙(`data/feedback.json` 을 통째로 다시 씀, 사진은 `data/` 옆 `feedback-pics/F12-1.jpg` — 백업에 안 들어감), `HttpFeedback.kt` = 주소·소식·사진 받기.
    잠금 순서는 Feedback → License. **Feedback 의 잠금을 쥔 채 `sessions.*`(회원의 잠금)를 부르지 말 것** — hello 는 거꾸로 회원의 잠금 안에서 여기를 읽는다.
  - 한도: 회원마다 하루 5개·끝나지 않은 것 10개, 글 2,000자, 한 건에 글 30개, 사진 3장(보낸 지 10분 안, 2MB·4,096px·나눠 그리기 30번). 끝난 뒤 사진 30일·글 1년(켠 직후와 한 시간마다 `sweep`), 사진 합계 300MB(넘으면 끝난 지 오래된 것의 사진부터). 탈퇴하면 바로 지움.
  - 주소: 회원 `GET|POST feedback`·`DELETE feedback/{id}`·`POST feedback/{id}/messages|seen`·`POST feedback/{id}/pics?n=`·`GET feedback/{id}/pics/{n}`, 운영 `GET admin/feedback?status=wait|working|closed`·`GET|POST admin/feedback/{id} {was, status, text, act, ref}`·`DELETE admin/feedback/{id}/pics`, `GET admin/summary` 의 `waitingFeedback`.
    이용권이 없어도 보낼 수 있고(가입 문의), 정지된 회원은 읽기만. 여럿이 함께 처리하므로 보던 상태(`was`)가 다르면 409 `changed`. 기각은 까닭(글)이 꼭 있어야 하고 기각한 것은 보낸 사람이 지울 수 없다.
    기각하면서 이용 막기(`act` = `suspend` 정지 | `end` 남은 기간 없애기)는 이용권을 먼저 바꾸고 기각을 적는다(같은 `ref` 면 이용권은 한 번만). 주인·관리자가 보낸 것은 기각만(403 `staff_target`), 무료 명단에 있으면 `end` 는 409 `keeps`.
    **그때의 정지 사유·기간 기록에는 `건의·문의 기각 (F12)` 만 적는다** — 정지 사유는 연결한 앱·게임에도 가고 기간 기록은 오래 남는데, 까닭 글에는 입금 이야기가 들어갈 수 있다. 까닭은 보낸 사람의 그 건에 보인다.
  - 소식: SSE `feedback {unread, item?}`(`item` 은 운영자가 답하거나 상태를 바꾼 때만 = 알림 줄), hello 의 `feedbackUnread`, 운영 화면에 `feedbackNews {waiting, fresh, item}`(게임에는 안 보냄).
  - 사진: 브라우저가 줄여 JPEG 로 보내고(`feedback.js` `shrink` — 긴 변 1,600px, 긴 캡처는 글자가 읽히게 짧은 변 720px 까지 남김), 서버가 `cleanJpeg` 로 찍은 곳·기기 정보를 뗀다(그림을 풀지는 않음 — 작은 파일이 풀면 수백 MB 가 되는 그림 때문. 여러 번에 나눠 그리는 사진은 30번까지: 한 번 그릴 때마다 보는 브라우저가 0.01초쯤 멈춘다). 볼 때는 CSP `sandbox`·`no-cache` + ETag.
    올릴 때 `?n=` = 몇 번째 사진인지 — 들어갔는데 답만 끊긴 사진을 다시 보내도 한 장이다. 웹의 CSP 는 `blob:` 그림 주소를 막는다 → 미리보기는 canvas, 받은 사진은 그 주소 그대로.
  - 웹: `feedback.js`(보내는 쪽 + 운영 쪽도 쓰는 카드 틀 `cards`·`frame`·`talk`), `inbox.js`(운영 쪽). 소식은 쓰는 도중에도 오므로 **건마다 요소를 하나씩 두고 바뀐 곳만 고친다**(쓰던 글·커서·펼친 것이 그대로). 쓰던 답이 있는 줄은 목록에서 빠져도 남긴다.
    쓰던 글(새 글 + 건마다 덧붙이던 글)은 `localStorage['jamsu_feedback']` — [로그아웃]·[회원 탈퇴] 를 누르면 지우고 저절로 로그아웃된 것이면 남긴다. 운영자가 쓰던 답과 기각 까닭은 그 창의 메모리에만(다른 회원이 로그인하면 비움), 기각 까닭은 답 칸에 옮기지 않는다 — 기각을 그만두고 [처리중으로] 를 누르면 회원에게 가 버린다.
    보내는 중(`sending`·`adding`)은 화면이 아니라 모듈에 둔다 — 닫았다 열어도 같은 글이 두 번 가지 않게.
    여는 곳: 화면 맨 아래·계정 창·이용권 화면. 새 답은 위 줄 [계정] 의 점과 그 단추들의 "새 답 n". 채팅 신고(`report.js`)는 그대로 메일.
  - 기록·개인정보: 서버 기록은 `[문의] F12 접수 — 닉네임 (버그)`·`[운영] 이름: 문의 F12 처리완료` 까지만(글은 안 찍음). 방침 1·2·5번·탈퇴 안내에 적음. **`TERMS_VERSION` 2 그대로 = 다시 동의받지 않음** (사용자 결정 2027-01-01). '이용권·입금' 이 아닌 것은 앱에서도 보게 되므로 **답에 가격·결제 이야기를 적지 말 것**.
  - 앱: 판단은 core `cloud/FeedbackDesk.kt`(연결마다 하나 `CloudHub.feedback` — 웹 `feedback.js` 와 같은 규칙, 고치면 둘 다)·`FeedbackItem.kt`(읽기·종류와 상태의 이름·사진 배율), 화면 `FeedbackActivity.kt`, 사진 줄이기 `Photos.kt`(API 28+ `ImageDecoder`, 26·27 `BitmapFactory`+Exif).
    **목록이 바뀔 때마다(새로 받았을 때도) `turn` 을 올린다** — 묻는 사이에 늘었으면 그 답은 옛것이라 목록을 새로 받는다(안 올리면 늦게 온 답이 방금 받은 운영자의 답을 덮는다).
    여는 곳: ⚙ 설정의 카드·정보 창 "문제 알리기"·서버 목록 위의 한 줄(안 본 답이 있을 때). 연결하지 않은 폰·예전 서버·정지된 동안은 [메일로 보내기]. 쓰던 글은 `jamsuham_cloud` 의 `fbDraft`(연결이 풀리면 지움), 고른 사진은 메모리에만 — 올리는 동안 앱이 꺼지면 사라지므로 붙이기로 한 장수를 `fbPics` 에 적어 두고(`FeedbackDesk` 의 `kept`·`keep`) 다음에 못 올린 장수를 말한다. 사진첩 권한은 쓰지 않는다(`ACTION_GET_CONTENT`), 보낸 사진은 "사진 2장" 글로만.
    시험 `feedbackapp` 58(CI — 앱의 통신 코드 그대로 진짜 서버에), 화면은 `smoke.yml` 의 `link`("2-3. 건의·문의")·`smoke`("10b"). 에뮬레이터에서 앱을 끄는 것은 홈으로 나간 뒤에 (`am kill` 은 앱이 보이는 동안 — 반만 덮는 화면이 위에 떠 있을 때도 — 듣지 않는다, pid 가 없는지 볼 것).
  - 함께 고친 것: 이어 연 창이 사파리에서 내려간 채 열리던 것(3.12.0 에도 있던 것, 글자 '아주 크게'인 폰의 연결 코드 창) → `ui.js` `dialog()` 가 새 창마다 맨 위로(크롬은 됐음). 모드 받기·설정 창에 따로 두었던 고침은 뺌.
  - 시험: `feedback` 108(CI)·`node tools/test-server/cloud/web-feedback-test.js` 58(`ENGINE=webkit` 57 — 붙여넣기는 크롬만. 클라우드 18787 을 `premiumMode=allowlist`·`admins=`(WebAdmin) 로. 시험의 사람마다 `X-Forwarded-For` 를 따로 — 한 주소면 1분 600번 한도에 걸린다)·`web-admin-test` 85·`web-ui-test` 57·`web-link-test` 68(둘 다 사파리 엔진도).
  - 검토에서 미뤄 둔 작은 것: 글은 갔는데 답만 끊기면 같은 건이 둘 생길 수 있음 · 사진을 거절할 때 까닭 대신 "연결이 끊겼습니다" 로 보일 수 있고 30초 넘게 걸리는 올리기는 끊김 · [기각하고 기간 없애기] 는 창을 연 뒤에 늘어난 기간까지 없앰 · 아주 긴 캡처(1080×20000)는 글자를 못 읽게 줄어듦 · 회원 목록은 최근 50건인데 새 답의 수는 전부를 셈 ·
    정지되는 순간 안 보낸 글이 화면에서 사라짐(풀리면 돌아옴) · 탈퇴를 처리하는 사이 서버가 꺼지면 주인 없는 건이 남을 수 있음 · `feedback-pics/` 에는 `data/` 같은 권한 제한이 없음 · `feedback.json` 이 깨져 새로 시작하면 번호가 F1 부터라 브라우저가 옛 사진을 보일 수 있음
- **NPC 누르기 · 지도에 NPC (3.14.0 = `cloud-28` · 앱 2.12.0 = 빌드 #102, 2027-01-02 릴리스함. 설계 `docs/superpowers/specs/2027-01-01-npc-interaction-design.md`, 계획 `…/plans/2027-01-01-npc-interaction.md`, 대신 정한 것과 미뤄 둔 것 `…/plans/2027-01-01-npc-interaction-decisions.md`)**: 사용자 요청 "npc 상호작용 ( 우클릭 )을 문 상호작용버튼이랑 번갈아가며 사용 가능하게 … 위치에 따라, 보는 방향에 따라 … 상호작용 방식은 문이랑 비슷하게 … npc 위치도 플레이어 위치마냥 뜨게하면 좋긴할듯".
  지도의 버튼 하나가 앞에 있는 것에 따라 [문 열기]·[문 닫기]·[철문 …]·[NPC 누르기], 아무것도 없으면 흐린 [문 · NPC] (컴퓨터는 F 키). 무엇을 NPC 로 보고 어떻게 누르는지는 위 엔진 `world/Npcs.kt`.
  - 주고받는 것: 지도 답 `npcs [{id, n, x, z}]`(가까운 100개)·`npc`(지금 누를 것의 번호), SSE `npc {sid, npc: {id, n} | null}`·세션 JSON 의 `npc`, `POST servers/{id}/npc {id, run, tick}` → `{result}`(엔진 `NpcUse` + `NOT_ONLINE`·`NO_ANSWER`, 분당 60번. 앱은 되고 게임 토큰은 안 됨), 접속용 서버와는 `npc` → `npcR` 과 소식 `npc`.
    `npc` 가 있으면 NPC, 없으면 `door` — 둘을 견주는 일은 엔진 한 곳에서만 한다. `door` 의 뜻은 그대로다. **`LINK_VERSION` 4·`Wire.API` 1 그대로**: 예전 접속용 서버·앱·새로고침하지 않은 창은 모르는 것을 무시하고 문만 예전처럼 된다. 엔티티 번호는 음수일 수 있다(플러그인이 꾸며 보낸 것).
  - 화면(웹 `move.js`·`map.js` = 앱 `MapPanel` — 글과 모양이 같음, 고치면 둘 다): 지도에 주황 네모 + 이름, 누를 것에는 강조색 테두리(문·NPC 가운데 버튼이 누를 것 하나에만). 누른 뒤 5초 안에 열린 메뉴는 자동 클릭 규칙이 있어도 창으로(웹 `session.js` `expectMenu` — 앞의 누르기가 안 끝나 거절된 것은 이것을 끄지 않는다: 두 번 누르면 첫 누르기가 연 메뉴가 알림 줄로만 나왔다).
  - 함께 고친 것: 접속 직후의 한두 걸음이 딱 제자리로(아래 "재접속 판단 규칙"), 키 안내가 두 줄로 갈라지던 것, 길어서 잘리던 웅크리기·문 단추 글(두 줄로).
  - 시험: `npcs` 180(CI)·`npc` 88(장면 `npc`)·`npcvia` 5(1.8.8·1.12.2·1.21.8·26.1)·`steps` 7·`doors` 67·`door` 141·`vanilla` 23(26.3·26.4·26.4.1)·`mapgrid` 33·`nodeunit` 110·`webapi` 200·`applink` 125·`cloud` 68(마지막 인자 = `npc` 포트)·`web-test.js` 171(다섯째 인자 = `npc` 포트)·`web-touch-test.js` 114, 에뮬레이터 `link.sh` "2-2. NPC"(시험 서버 "블록 미니게임" = 25567 이 `npc` 장면 — 클라우드 잠수와 폰 잠수 둘 다).
  - **도스온라인의 NPC** (2027-01-02 시험 클라우드의 `npcDump` 로 봄, 사용자가 웹에서 눌러 "npc 누르기 잘 작동해"): 누르는 몸은 `interaction` 0.6×1.8(큰 모델은 3.3×9.9), 모습은 아이템 표시(item_display) 여러 개, 이름은 머리 위 1.8~2.2칸의 글자 표시나 갑옷 거치대의 이름.
  - **못 본 것 → 사용자가 한 번씩**: 폰 앱의 지도에서 누르기 (웹으로는 봄).
- **허락받은 서버만 · 모드는 누구나 · 쓰는 법 (3.11.1, 앱 2.9.0 과 함께)**: 사용자 "거의 모든 서버 전용으로 만든거거든? 근데 도스의 경우에는 내가 허락을 받았기 때문에 가능한건데, 다른 서버들은 동일아이피 접속을 금지시킬수도 있어. 그래서 도스 빼고 다른서버들은 접속 못하게 일단 막아두는게 맞을것같아 ( 웹만 일단 )".
  - `Config.allowedTargets`·`allows(주소)`: 이름과 그 아래 이름(`play.dose.kr`), 포트·대소문자·끝의 점은 안 봄, 숫자 IP 는 안 됨. **설정 파일에 줄이 없거나 비어 있으면 `dose.kr`** (노트북은 설정을 안 고쳐도 됨), `*` = 모두, 시험용 `allowPrivateTargets=true` 는 적지 않으면 모두 → 시험 설정은 그대로.
    막는 곳은 `SessionManager.startBlock` 하나 — 시작·이어서 접속·자리 대기·끊고 다시 켜기가 모두 지난다. 게임·폰에게 비켜 달라고 하기 **전에** 거절한다. 거절은 `StartResult.Bad`(400)이고 글이 웹·앱·게임에 그대로 보인다. 저장은 막지 않는다(목록은 폰 앱과 함께 쓰므로). 폰 잠수는 상관없음.
    다시 켤 때 막힌 서버(와 이용 기간이 끝난 것)는 까닭을 채팅 줄로 남기고 멈춘다(`resumeAtBoot` → `halt`, 예전에는 말없이 표시만 내림).
  - 어느 서버에서 되는지: 공개 `GET site` 의 `servers`(모두 되면 없음) → 로그인 화면·이용권 화면·서버 설정 창의 주소 칸(`state.js` `onlyServers`). 사기 전에 알 수 있게 한 것이라 빼지 말 것.
  - 모드 받기: 로그인 화면 `#btn-mod`, 이용권 화면의 "게임·앱 연결" 칸(`link.js` `linkSection` — id `link-section` 은 계정 창 것에만). 로그인 전에는 [연결 코드 만들기] 가 없다. 사용자 "웹에서 라이센스 못받은사람들도 들어가서 다운 할 수 있도록 바꿔놔줘".
  - 패치노트의 쓰는 법: 웹 `patchnotes.js`·앱 `patchnotes.json` 의 `how`(제목 + 차례대로 할 일). 앱은 제목의 셋째 칸 `"github"`·`"play"` 이면 다른 판에서 묶음째 빠진다(`PatchNote.how`). 새 버전을 내면 쓰는 법은 새 버전의 글로 옮긴다(예전 글에 남기면 낡은 안내가 함께 보인다).
  - 시험(테스트 이름이 "허락받은…"): `webapi`·`nodeunit`·`patchnotes`·`notes-test`, 화면은 `web-link-test`·`web-admin-test`(`GET site` 의 답에 `servers` 를 넣어 봄). **시험에서 dose.kr 을 시작하지 말 것** — 비정품 이름으로 진짜 접속한다.
- **Play 판에도 연결 · 앱에서 게임 코드 · 첫 화면 (클라우드 3.11.2 · 앱 2.10.0 · 모드 1.0.1, 2026-12-24 — 설계 `docs/superpowers/specs/2026-12-24-play-linking-and-start-screen-design.md`)**: 사용자가 Play 에서 받은 2.9.0 을 보고 "앱 / 인게임 연동이 없는것같음 … 인게임하고 앱이랑 웹 서로서로 상호작용이 가능해야한다는 소리임".
  Play 판에서 연결을 통째로 숨겨 두고(`Flavor.PLAY`) 그 말을 한 줄로만 했던 것이 문제였다 → 숨긴 것이 있으면 분명하게 알릴 것.
  - 앱: `GameCode.kt`(코드 창 — 이어지면 저절로 닫힘, `CloudHub.gameCode`·`onGame`), `CloudSection` 의 [게임 연결 코드 만들기]·[회원 탈퇴 · 정보 지우기], `StartActivity`. 게임: 폰이 하고 있는 잠수는 "폰에서 잠수 중"(`State.onPhone`).
  - **되는 것의 끝**: 웹·게임에서 폰 잠수를 보고 끊고 이어받는 것은 되지만 **폰 잠수를 새로 켜지는 못한다**(폰 앱이 꺼져 있으면 부를 길이 없음 — 푸시 알림을 붙여야 한다).
  - **묻고 들어가는 것이 맞다** (사용자 2026-12-24 밤: "묻고 들어가는 형식이 맞아"): 웹·앱에서 [시작]을 눌렀는데 다른 곳에 들어가 있으면 "끊고 시작할까요?" 를 묻고 나서 끊는다. 처음 값을 '묻지 않기' 로 바꾸지 말 것. 앱은 웹 화면을 띄우지 않고 원래 화면을 쓴다.
  - **Play 결제 정책**: 웹에서 산 것을 앱에서 쓰기만 하는 것은 된다. 결제로 이어질 수 있는 쪽(로그인 화면 포함)을 여는 단추·링크는 안 된다 → 앱에서 jamsucraft.com 은 글자로만, 여는 단추는 `delete-account.html`(다른 화면으로 가는 링크 없음)과 방침뿐. 이 규칙은 두 판 모두 지킨다.
  - 웹의 첫 동의 창(`terms.js`): 나이를 고르는 칸을 없애고 한 문장 + [시작하기](`#btn-agree`, `age: over14`) + 작은 "만 14세 미만입니다". 서버는 예전 값(`adult`·`minor_consent`)도 그대로 받는다. `TERMS_VERSION` 2 그대로(문서는 안 바뀜 — 약관 8번이 "동의 화면에서 확인한다").
  - **대신 탈퇴시키기** (주인만): 로그인할 수 없는 회원이 메일로 탈퇴를 요청했을 때 — 회원 창 맨 아래 단추 → 닉네임을 그대로 적음 → `POST admin/members/{id}/leave {name}`(`HttpAdmin.kt`, 주인·관리자는 409 `staff_target`, 닉네임이 다르면 400 `bad_name`). 본인 탈퇴와 같은 `Members.leave`. 본인 확인 방법은 `docs/CLOUD.md`.
  - 탈퇴한 뒤에도 남는 것(입금 기록 5년·기간 기록과 키 기록은 회원 번호로·서버 로그)을 `delete-account.html` 과 방침 1·2번에 적었다. **새로 남기는 기록이 생기면 거기에도 적을 것** (`webapi` 의 `leavePage` 가 문구를 본다). 입금 기록을 5년 뒤에 지우는 코드는 아직 없다(가장 이른 것이 2031년).
  - 안드로이드 8(API 26·27)은 화면을 열면 첫 글 칸에 초점을 줘서 키보드가 뜬다 → 글 칸이 있는 화면은 `ScrollView` 가 먼저 초점을 받게(`SettingsActivity.build`). `insets.sh` 가 본다.
  - 시험: `webapi` 196·`applink` 96·`phonelink` 60·`patchnotes` 31·모드 core 391, 웹 `web-link-test` 68·`web-admin-test` 75. `WebApiTest.kt` 의 `webApiTest` 는 자바 메서드 한도(64KB)에 닿아 있다 → 새 항목은 따로 된 함수로.
- **릴리스 `cloud-N`**: `cloud.yml`(push main 의 `cloud/**`·`core/**`·워크플로, 또는 직접 실행; main 에서만 `gh release create --latest=false` + `jamsu-cloud.zip.sha256`) → 앱의 `Updater`(latest 를 봄)에 안 보인다. 노트북은 zip 안 **`bin/update.sh`**(최신 `cloud-N` → SHA-256 → `backup.sh` → 서비스 끄기 → `bin`·`lib`·안내문·`docs` 만 교체 → 켜기)로 업데이트.
  `bin/backup.sh`(`data/` 를 임시 폴더에 복사하고 `ledger.jsonl` 을 맨 마지막에 다시 복사 → `openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -pass file:` → `.tar.gz.enc`+`.sha256`, 14개 보관, 임시 평문은 `trap` 으로 항상 지움)·`bin/restore.sh <백업> <폴더> [--force]`(sha256 확인 → 복호화 → `data/`). 스크립트 변수는 환경 변수 또는 `$INSTALL_DIR/ops.env`(업데이트가 `bin/` 을 바꿔도 남게).
  원본은 `cloud/guide/*.sh`(`.gitattributes` 로 LF 고정), `cloud/build.gradle.kts` 가 `bin/` 에 `rwxr-xr-x` 로 넣는다. 윈도우 PC 에서는 `bash -n` 과 환경 변수로 덮어 쓴 백업→되살리기→켜기(운영자 `GET admin/members` 비교)만 확인 가능 — `systemctl` 이 필요한 `update.sh` 는 실제 리눅스에서 안 돌려 봄.
  스크립트를 고치면 Git Bash 에서 `tools/test-server/cloud/ops/roundtrip.sh`(24: 백업→되살리기→켜기, 포트 18801)·`update-stub.sh`(13: 가짜 curl·systemctl 로 update.sh, 300KB 넘는 릴리스 목록 쪽 포함)를 돌린다 (준비물은 각 파일 머리말, CI 에는 없음)
- 다른 컴퓨터로 옮기기(설계 6.9, `docs/CLOUD.md` 18번): 백업 → 새 컴퓨터에 같은 버전 + 되살리기 → 켜기. **두 곳을 동시에 켜지 않는다.** (한 컴퓨터 안에서는 `data/.lock` 이 막는다 — 같은 `data/` 로 하나 더 켜면 아무것도 고치기 전에 "다른 jamsu-cloud 가 이 데이터 폴더를 쓰고 있습니다" 를 남기고 멈춤. 다른 컴퓨터에 되살린 사본끼리는 못 막음) 노트북 실사용·다른 컴퓨터에서의 되살리기는 아직 안 해 봄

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
  `link` 작업(v2.9.0, `tools/screenshots/link.sh`)은 웹·게임 연결(위 3.11.0·3.11.2)과 NPC 누르기(3.14.0)·건의·문의(3.13.0) — v2.10.0 부터 R8 을 거친 Play 판 release 로. 하나만 돌리려면 `-f only=smoke|versions|insets|link`. insets 에서 에뮬레이터 탓으로 보는 것: API 28 은 처음 얼마 동안 내비게이션 바 아이콘이 회색으로 흐림(앱이 준 플래그는 맞음), API 26 은 채팅에 들어가면 키보드가 저절로 뜸(8.0 은 첫 입력칸에 초점을 줌 — 예전부터로 봄)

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
  - S2 리소스팩 읽기의 한도 (`PackFonts`, `harness packlimits` 16): 받는 양 40MB(목록에 파일 밖 위치를 적어 상한을 풀던 구멍을 막음) · 그림 합계 48MB · 그림 한 장 4096×4096 화소(한 변 16,384) ·
    글꼴 설정 합계 8MB + 읽어 두는 항목 400,000개(촘촘한 json 은 읽으면 원래의 스무 배 넘는 메모리를 쓴다) · 그림 글자 250,000개 · 글꼴 참조 따라가기 20,000번 + **일의 양 5,000만**(공급자·글자 하나를 훑을 때마다 1 — 참조 한 번이 큰 글꼴을 통째로 다시 훑는다) · zip 목록 200,000개.
    넘으면 **팩 전체를 버리지 않고 읽던 것까지만** 쓰고 상태 탭에 이유를 적는다(기본 글꼴부터 읽음). **한도 값을 바꾸면 `CACHE_VERSION` 도 올릴 것** (일부만 읽은 결과도 저장된다).
    메모리에 올려 두는 팩의 합계는 96MB(`pack/PackBudget`, 무게 = 그림 파일 + 글자당 96바이트 — 넘으면 그 팩은 올리지 않고 이유를 알림. 앱이 뒤로 가면 모두 내리므로 다시 센다).
    한 접속에서 서로 다른 팩 주소는 16개까지만 그림 글자를 받으러 간다(`pack/PackLimiter`, 서버에 하는 답은 그대로).
    앱 `Glyphs`: 그림을 풀기 전에 가로세로를 먼저 보고, 풀어 둔 그림·잘라 낸 글자는 **풀어 둔 크기의 합**(64MB·24MB)으로 보관하며, 글자 한 칸이 2048×2048 화소를 넘으면 그리지 않고, 메모리가 모자라면 그 그림만 포기한다
    (이 `Glyphs` 쪽은 PC 시험이 없다 — 컴파일과 에뮬레이터의 기존 흐름으로만 확인. 실제 서버의 칭호 그림으로 확인 필요).
    받는 데 **세 번 이어서 실패한 팩은 10분 동안 다시 받으러 가지 않는다**(`pack/PackAttempts`, 앱 `Glyphs.load` — 서버가 못 받는 팩을 되풀이해 보내면 그때마다 수십 MB 를 받던 것. 한 번 성공하면 처음부터 센다.
    '와이파이에서만'이라 건너뛴 것과 메모리 한도 거절은 세지 않는다). 기본 글꼴 밖의 글꼴은 이름 순서로 읽는다(글자 수 한도에 걸릴 때 어느 글꼴이 잘릴지 정해지게). 통째로 받은 zip 도 목록을 잘랐으면 상태 탭에 알린다.
    풀어 둔 그림의 보관 열쇠에는 **팩 번호**가 들어간다(`FontSet.id`·`imageKey` — 경로만 쓰던 때에는 서로 다른 서버의 팩에 같은 경로의 그림이 있으면 먼저 풀어 둔 남의 그림이 나왔다. 여러 팩을 겹친 결과(`FontSet.merge`)는 그림이 온 팩의 열쇠를 그대로 쓴다 — 겹칠 때마다 열쇠가 바뀌면 팩이 둘 이상인 서버에서 그림을 매번 다시 푼다).
    남은 것: 통째로 받는 길(Range 를 지원하지 않는 서버, 와이파이)은 팩 하나에 150MB 까지, 모바일 데이터에서는 접속마다 16개 × 40MB 까지 받을 수 있다 (받는 데 성공한 팩은 기기에 두고 다시 받지 않는다).
    안 고친 것: 주소가 매번 바뀌는 팩 주소(서명 주소)를 쓰는 서버 — 17번째부터 그림 글자를 못 받는다. 해시로 세게 바꾸는 것만으로는 안 된다(앱이 주소마다 팩을 하나씩 더 겹쳐 올린다 → `SessionHub` 의 팩 목록과 `Glyphs.loaded` 까지 해시로 묶어야 함). 실제로 그런 서버를 본 적이 없어 미룸
  - S3 접속자 얼굴: 스킨 주소는 `textures.minecraft.net/texture/<16진수>` 만 받고 https 로 고쳐 쓴다(`net/SafeUrls.skin`). 리디렉션 안 따라감, 256KB 까지. 다른 스킨 서버를 쓰는 비정품 서버에서는 얼굴 대신 글자 아이콘
  - S4 비밀번호 명령어: `/login`·`/register`·`/l`·`/log`·`/cp`·`/로그인` 등과 `/authme register 이름 …`·`/email setpassword …`(`core/text/CommandPrivacy`) 뒤의 글을 화면("나: …")·채팅 기록 파일·자동 명령어 줄에서 `****` 로 가리고, 입력 기록(↑)에는 남기지 않는다. **서버에 보내는 것은 그대로**
  - S5 로그인 화면: 켤 때와 닫힐 때 마이크로소프트 웹 로그인의 쿠키·웹 저장소를 지우고(닫힐 때는 열려 있는 로그인 화면이 더 없을 때만 — 닫자마자 다시 열었을 때 예전 화면의 늦은 종료 처리가 새 로그인을 끊지 않게)(다음에 계정을 추가할 때는 메일 주소부터 다시 입력), `FLAG_SECURE`(화면 캡처·녹화·최근 앱 미리보기에 안 찍힘)
  - 시험: `harness hardening`(35: S1·S3·S4·팩 주소 수·못 받는 팩 다시 받기)·`harness packlimits`(16, 시험 안에서 zip 을 손으로 만들어 Range 서버로 내줌 — 한도를 넣기 전 코드에서는 1/9)
  - **사용자가 정한 것 (2026-12-03: 서명 키는 Play 정식 출시 뒤 GitHub 판 사용자를 Play 로 안내, 자동 클릭 규칙은 일단 그대로)**: GitHub 판이 공개된 `app/debug.keystore` 로 서명되고(누구나 같은 서명의 APK 를 만들 수 있음) debug 빌드라는 것 — 키를 바꾸면 기존 GitHub 판 사용자는 지우고 다시 깔아야 한다.
    자동 클릭 규칙이 메뉴 제목·아이템 이름의 "포함"으로 맞추는 것(서버가 같은 이름의 메뉴를 꾸며 누르게 할 수 있음)

## PC 모드 (tools/fastpack-mod)
- FastPack 0.3.0: ⓪ 게임을 다시 켜도 — `FastPackState` 가 마지막 서버 팩(UUID·경로·서버 주소)을 config/fastpack-lastpack.properties 에 저장,
  `DownloadedPackSource.<init>` TAIL 에서 그 팩을 packSource 에 넣어 첫 로딩에 포함 → 같은 서버 접속 시 건너뜀 (config/fastpack.properties keepAcrossRestart=false 로 끔)
- ① 재접속 때 같은 서버 팩이면 다시 적용 안 함 — `DownloadedPackSourceMixin` 이 `startReload` 에서
  나갈 때 팩 내리기·같은 팩 다시 올리기를 건너뛰고 `onReloadSuccess` 로 성공 처리, 다른 서버(주소 비교)·싱글 월드면 정리.
  루나 클라이언트(ichor)에서 도스온라인 재접속 확인됨. 루나는 SLF4J 로그가 안 보여서 System.out 으로 찍음
- ② 처음 받을 때: 서버 리소스팩을 HTTP Range 로 6개 연결·4MB 조각으로 나눠 받고
  바닐라와 같은 해시 검사·같은 경로로 넘김(팩 바이트는 그대로). 실패하면 바닐라 다운로드로. `HttpUtil.downloadFile` 에 Mixin(공식 매핑).
- 빌드는 GitHub Actions `.github/workflows/mod.yml` 만 (이 클라우드 환경은 Fabric·Mojang 서버가 막힘). 산출물 `fastpack-mod`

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
  누르는 도중에 일어날 일은 `onlook 명령`·누르면 할 일은 `onuse 명령`(메뉴·거래 창), 나머지 명령은 파일 머리말 → `harness npc`. 다른 버전은 주민 하나만 → `harness npcvia`)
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
    dialog(43, 바닐라 26.4.1 + `tools/test-server/dialog-pack` — 다이얼로그가 메뉴 창으로·서버 메뉴)·서버 없이 dialognote(8: 다이얼로그를 못 열었을 때의 채팅 안내)·dialogclicks(26: 본문의 누르는 글을 버튼으로 — `<json>` 을 주면 그 창의 버튼),
    서버 없이 playupdate(22: Play 업데이트 알림 판단)·patchnotes(26: 앱 패치노트의 글과 팝업 판단, 저장소 맨 위에서 실행)·errorreport(59: 오류 글 만들기·비밀 값 가리기·꺼진 기록 보관)·hardening(35: 누르는 채팅·스킨 주소·비밀번호 명령어·팩 주소 수·못 받는 팩 다시 받기)·packlimits(16: 악의적인 리소스팩 한도)·packfix(32: 숨긴 pack.mcmeta·공급자 차례·오버레이 한도)·glyphrun(59: 겹쳐 그리기·빈칸이 묶음을 나누지 않음·숨기는 칭호는 자리도 안 차지함·배경 띠는 그대로·악의적인 줄) …
    (테스트 서버를 먼저 띄움: `node tools/test-server/server.js 1.21.4 <포트> <시나리오>`, 팩은 `node tools/test-server/pack/serve.js <포트> <zip>`,
    시험 팩은 `cd tools/test-server/pack && python3 make.py`. `EN=1` 이면 영어 모드, 임시 폴더는 `HARNESS_TMP`)
- 지원 버전 확인됨: 1.8.8, 1.12.2, 1.20.x, 1.21.4, 1.21.8, 26.1 (테스트 서버 기준), 26.3·26.4·26.4.1 (실제 바닐라 서버 — 아래 `vanilla`)
- 실제 바닐라 서버 시험 (2026-12-22): `harness vanilla <포트> offline|online [기대 버전]` = 접속·버전 감지·채팅·op 명령으로 놓은 문 열기·흙 버리기·걷기·접속 유지, 마네킹·주민·거래 창(3.14.0) (23개, 정품 모드는 세션 서버 값까지 하나 더).
  서버는 모장의 server.jar(JDK 25 필요), `ops.json` 에 Tester 두 UUID(오프라인 f3d28cb0-…·가짜 인증 6a0f1e2d-…) 를 op 로. 정품 모드는 가짜 모장 인증 서버 `node tools/test-server/fake-session.js <포트>` 를 띄우고
  서버를 `-Dminecraft.api.discovery.host=http://127.0.0.1:<포트>/minecraft/client` 로, harness 를 `JAVA_OPTS=-Djamsuham.sessionServer=http://127.0.0.1:<포트>` 로 (정품 시험 둘을 동시에 돌리면 세션 값 확인이 서로 섞임).
  서버 없이 `harness kex26`(28: X25519 RFC 7748 값·JDK 와 200쌍·잘못된 키 거절·`SessionKeys26_4` 양쪽 대칭·원본 값(GOLDEN)·`LongArrayType`·대신하는 클래스의 멤버·ViaSetup — 저장소 맨 위에서 실행, `cloud.yml` 에도)

## 계정
- **정품(마이크로소프트) 계정만** 쓴다. 비정품 닉네임 접속은 v1.7.1(2026-11-23)에서 뺐다 (사용자 요청, Mojang 승인 자체 client ID 로 전환과 함께).
  예전에 저장한 비정품 계정은 `AccountStore.list()` 가 걸러서 지운다(`Account.microsoft=false`). core 의 `JoinCredentials.offline` 은 PC 시험 하네스용으로만 남김
- **XSTS 는 Xbox 기기 토큰 없이 (`core/JavaXsts.kt`, 앱 2.8.1 / 클라우드 3.9.1, 2026-12-22)**: MinecraftAuth 5.0.2 는 자체 client ID 로그인에서도 XSTS 를 받을 때마다 기기 토큰(`device.auth.xboxlive.com`)부터 받는다.
  사용자의 집 인터넷(LG U+, 노트북도 같은 곳)에서 **그 서버만** 연결 시간 초과·끊김이라(다른 Xbox·마이크로소프트·모장 서버는 됨, 바깥에서는 그 서버도 됨) 웹 로그인이 "잠시 뒤 다시 시도해 주세요" 로 실패했다.
  마인크래프트 토큰을 새로 받기 직전에 `JavaXsts.prime` 이 사용자 토큰만으로 XSTS 를 받아 라이브러리의 `javaXstsToken` 칸에 넣는다 → 라이브러리가 기기 토큰을 찾지 않는다 (클라우드 `MsAuth.finish`·`credentials`, 앱 `AccountStore.finishMicrosoftLogin`·`credentials`).
  공식 런처 client ID(SISU)는 건드리지 않는다. 이 PC 에서 웹 client ID 로 띄운 시험 서버(`http://localhost:18800`)에서 실제 계정 로그인으로 확인함 (`launcher/login` 이 기기 토큰 없는 XSTS 를 받아 줌).
  **MinecraftAuth 를 올리면 이 우회가 아직 맞는지 볼 것** (XSTS 칸 이름·`isTitleClientId`·기기 토큰을 쓰는 곳). 클라우드의 로그인 실패 기록에는 이제 원인(예외 사슬, 토큰 같은 값은 가림)과 걸린 시간이 찍힌다

## 재접속 판단 규칙 (AfkSession)
- 중복 로그인(다른 곳에서 같은 계정 접속, `duplicate_login`) → 멈춤 / 프록시 "already connected"(내 새 접속이 거절됨) → 기다렸다 재접속
- 정품 인증 실패 킥 → 토큰 새로 받아 재시도, 3번 연속이면 멈춤 / 모장 429 → 60·120·300·600초 대기
- 접속할 때마다(서버 설정 '들어가면 한두 걸음', 기본 켜짐) 발밑 청크가 오고 메뉴가 닫히면 북쪽 8틱(약 1.3칸) → 같은 틱만큼 남쪽으로 걸어 제자리(북쪽이 막혀 있으면 남쪽으로만 1칸쯤) (`scheduleJoinWalk` → `McConnection.stepAndBack`. 3.14.0 / 앱 2.12.0 부터 시계가 아니라 틱을 센다 — 그 전에는 한두 틱씩 어긋났다. 입력 녹음으로 바꾸지 말 것: 사용자가 걸은 것으로 적혀 로비에서 돌아가기가 틀린다)
- 접속은 그대로인데 서버가 로비로 옮김(잠수 서버 재시작·월드 추방) → 자동 명령어를 다시 보내 돌아감 (`AfkReturn`, 규칙은 위 클라우드 3.8.0 항목)
- 일반 킥이 8번 넘게 이어지면 최소 3분 대기 (수백 번 로그인해 429 를 부르지 않도록). 연속 횟수는 1분 이상 버텨야 초기화

## 다음 세션에서 이어서 할 일 (2027-01-02: 클라우드 3.14.0 = `cloud-28`(3.13.0 포함) · 앱 v2.12.0 = 빌드 #102 릴리스함 = 건의·문의 창과 NPC 누르기, 다음 작업은 귓말 알림 — 아래 첫 두 항목. 그 전 2026-12-29: 클라우드 3.12.1 = `cloud-27` 릴리스함 = 웹에 이용권 남은 날. 그 전 2026-12-25: 클라우드 3.12.0 = `cloud-25` · 앱 v2.11.0 = 빌드 #101 릴리스함 = 폰마다 들어가고 나가기. 그 전 2026-12-24 밤: 클라우드 3.11.2 = `cloud-24` · 앱 v2.10.0 = 빌드 #100 · 모드 1.0.1 = `mod-7` 릴리스함 = Play 판에도 웹·게임 연결, 새로 정해 둔 일은 없음 — 아래 둘째 항목. 그 전 2026-12-23 밤: 앱 v2.8.3 = 빌드 #97 / 클라우드 3.9.6 = `cloud-19` 릴리스함 = 서버 메뉴·도스온라인 서버 창 — 위 클라우드 3.9.5·3.9.6 항목. Play 에는 2.8.2(#95)가 심사 중이라 2.8.3 AAB(`Downloads\jamsuham-v2.8.3-play\`)는 그 심사가 끝난 뒤에 올리기를 권함. 노트북 업데이트(`sudo /opt/jamsu-cloud/bin/update.sh`)는 사용자가. 다음 큰 일 = 서버 창·메뉴를 인게임처럼 그리기(2단계, 설계부터). 그 전 2026-12-04 기준: 앱 v2.7.0 = 빌드 #91, 채팅 검색·화면 채팅 1만 줄 — 아래 첫 항목. 그 전 v2.6.0 = 빌드 #90, 문 우클릭(핫바가 가득이면 가방 빈칸을 씀) — 아래 첫 항목. 그 전 v2.5.1 = 빌드 #88(지도에 위아래 5칸 안의 플레이어만). 그 전 2026-12-03 기준, 앱 v2.5.0 = 빌드 #86, Play 앱 안 업데이트·오류 보내기·보안 다지기. 그 전 v2.4.1 = 빌드 #80, Play 판에 R8(코드 축소·난독화). 그 전 v2.4.0 = 빌드 #78, 이동을 실제 게임처럼(열린 문 통과·넉백·웅크리기), 그 전 v2.3.1(v2.3.0 = 빌드 #76, Play 심사 대비: 체험 서버·약관·차단/신고·버리기 잠금 / v2.3.1 = 문의·신고 메일 주소를 jamsucraft@naver.com 으로) — v2.1.0(접속용 서버)은 빌드 #73, v2.1.1(zip 안내문 추가)은 빌드 #74 로 릴리스됨 / FastPack 0.3.0)
- **귓말 알림 (2027-01-02 사용자 요청 — 다음 작업, 설계부터)**: "다음작업은 이제 우리 저거임 저거 귓말왔을때 핸드폰 알림오게하기 ( on/off 가능하게 ), 디스코드 메세지 오는거마냥 만들면 됨. 살인 로그랑은 개별로 만들면 됨. 추가로 컴퓨터에서는 따로 메세지 뜨게 하는거 아님."
  지금 있는 것: 사망 알림(`DeathNotifier`, 채널 `death`)과 서버 메뉴 알림은 앱을 안 보고 있을 때만 뜬다. 귓말을 알아보는 코드는 없다(엔진은 채팅 종류를 건너뛴다 — `McConnection.skipChatTypeHolder`).
  정할 것: 클라우드 잠수는 앱이 뒤로 가면 연결을 끊으므로(`CloudHub.onBackground`) 푸시(FCM)나 뒤에서도 이어 두는 연결이 있어야 알림이 온다 · 도스온라인의 귓말이 어떤 줄인지(실제 줄 하나 — 줄 길게 누르기 → 그림 글자 정보 → 복사).
- **건의·문의 창 · NPC 누르기 (2027-01-02): 클라우드 3.14.0 = `cloud-28`(3.13.0 포함), 앱 v2.12.0 = 빌드 #102 — 릴리스함** (사용자 "모두내기로 ㄱㄱ"): 위 "건의·문의 (3.13.0)"·"NPC 누르기 · 지도에 NPC (3.14.0)".
  남은 차례(사용자): 노트북에서 `sudo /opt/jamsu-cloud/bin/update.sh` → `https://jamsucraft.com/api/info` 가 3.14.0 · Play Console 에 AAB `Downloads\jamsuham-v2.12.0-play\` 와 데이터 보안의 "사진"(누를 곳은 `Downloads\플레이콘솔_2.12.0_바꿀것.txt`, 원본 `docs/store-listing.md` 2번).
  차례가 바뀌어도 깨지지는 않는다: 새 앱이 예전 서버(3.13.0 전)에 붙으면 건의·문의는 메일로 보내라고 나오고 NPC 는 안 보인다.
  **못 본 것 → 사용자가 한 번씩**: 폰 앱의 지도에서 NPC 누르기, 실제 폰(아이폰·안드로이드)에서 사진을 골라 보내기, 한글 키보드로 쓰는 도중 답이 올 때, Cloudflare 를 거친 사진 올리기.
  **설계만 해 둔 것** (사용자가 "구현 시작"이라고 하기 전에는 만들지 않는다. 물어볼 것은 문서 끝): 서버 창·메뉴를 인게임처럼 그리기(2단계) `docs/superpowers/specs/2026-12-29-ingame-windows-design.md` — 사용자가 그려 둔 그림이 게임과 "완전 똑같음", 도스온라인의 상자 메뉴는 "있음. 리펙 적용할때 열림" 이라고 확인함(2027-01-01).
- **이용권 남은 날 · 설계 둘 (2026-12-29): 클라우드 3.12.1 = `cloud-27` — 릴리스함**: 위 "이용권이 며칠 남았는지 (3.12.1)". 남은 차례(사용자): 노트북에서 `sudo /opt/jamsu-cloud/bin/update.sh`.
  2026-12-25 까지의 남은 차례(노트북 업데이트, 폰 두 대 2.11.0 으로 따로 들어가고 나가기, Play Console 신고 바꾸기, AAB #101 올리기)는 사용자가 모두 마쳤다고 함 (2026-12-29).
- **폰마다 들어가고 나가기 (2026-12-25): 클라우드 3.12.0 = `cloud-25`, 앱 v2.11.0 = 빌드 #101 — 릴리스함** (사용자 "ㅇㅇ 내보내셈"): 위 "폰마다 들어가고 나가기 (3.12.0)". 검토에서 미뤄 둔 작은 것 7개는 설계 문서 끝.
  남은 차례(사용자): 노트북은 2026-12-25 에 3.12.0(`cloud-25`)이 됐고, 패치노트 글만 고친 `cloud-26`(버전 그대로)은 편할 때 `sudo /opt/jamsu-cloud/bin/update.sh` 한 번 더 (올라갔는지는 `https://jamsucraft.com/patchnotes.js` 에 "잠수크래프트 앱을 폰 여러 대에" 가 있는지로) → 폰 두 대 모두 2.11.0 (Play 판은 AAB `Downloads\jamsuham-v2.11.0-play\` 를 올려야 함 — 2.10.0 을 올렸는지는 모름) → 따로 들어가고 나가 보기 (**실제 폰 두 대로는 아직 못 봄** — 에뮬레이터의 둘째 폰은 흉내 낸 것).
  차례가 바뀌어도 깨지지는 않는다: 새 앱 + 예전 서버, 예전 앱 + 새 서버는 예전처럼(한 폰에서 끊으면 모두) 움직인다.
- **Play 판에도 웹·게임 연결 (2026-12-24 밤): 앱 v2.10.0 = 빌드 #100, 클라우드 3.11.2 = `cloud-24`, 모드 1.0.1 = `mod-7` — 릴리스함** (`mod-5`·`mod-6` 번호는 시험 실행이 썼다): 위 "Play 판에도 연결 (3.11.2)".
  남은 차례(사용자, 순서대로): ① 노트북 업데이트(`sudo /opt/jamsu-cloud/bin/update.sh` → `https://jamsucraft.com/api/info` 가 3.11.2, `https://jamsucraft.com/delete-account.html` 이 열림) ② Play Console 의 신고 바꾸기(데이터 보안·계정 삭제 URL·로그인 세부정보·스토어 설명 — 사용자 PC 의 `Downloads\플레이콘솔_2.10.0_바꿀것.txt`, 원본 `docs/store-listing.md`)
  ③ AAB `Downloads\jamsuham-v2.10.0-play\` 올리기 ④ 폰에서 웹 연결 → 앱에서 만든 코드로 게임 잇기. **사용자가 답을 주지 않은 것**: 도스온라인에 `dose.kr` 말고 다른 주소가 있는지. 정한 것(추천대로 하고 알림 — 바꿀 것이 있는지 물을 것)은 설계 문서.
- **게임·앱 연결 (2026-12-24): 클라우드 3.11.0 = `cloud-22`, 모드 1.0.0 = `mod-4`(+ 늘 같은 주소의 `mod`), 클라우드 3.11.1 = `cloud-23`, 앱 v2.9.0 = 빌드 #99 — 모두 릴리스함**: 구조·규칙·시험은 위 "게임 연결 (3.10.0)"·"마인크래프트 모드"·"앱 연동 (3.11.0)"·"허락받은 서버만 (3.11.1)".
  남은 차례(사용자): 노트북 업데이트(`sudo /opt/jamsu-cloud/bin/update.sh` — **도스온라인이 아닌 서버의 잠수는 까닭을 남기고 멈춘다**, 먼저 운영 → 회원 → 지금 사용 중을 볼 것) → 폰에서 앱 2.9.0 과 웹 연결 → 도스온라인이 버전 칸을 비운 채 들어가지는지. Play 판 AAB 는 `Downloads\jamsuham-v2.9.0-play\` — 심사 중인 #95(2.8.2)가 끝난 뒤에 올리기를 권함. 업데이트 뒤 밖에서 볼 것: `https://jamsucraft.com/api/info`(3.11.1)·`/api/site`(`servers`).
  앱 연동 설계의 "제 판단" 은 사용자가 정한 것이 아니다(자리를 비운 사이 추천대로 만듦) → 보여 드리고 바꿀 것이 있는지 물을 것.
  **웹 자동결제는 미뤘다** (사용자 2026-12-24: "일단 수동 방식으로 쓰지 뭐.. 일단 그럼 패스하고") — 계좌이체 + 운영자 확인을 그대로 쓴다. 사용자가 다시 꺼내기 전에는 하지 않는다. 다시 할 때 볼 것:
  결제사에 문의·신청(사업자등록은 됨) → 설계 → 승인 → 구현. 추천은 토스페이 직접 계약(가입비·연회비 0원, 빌링 API — 토스페이먼츠와 다른 서비스), 그다음 페이앱. 아직 안 정함.
  토스페이 신청 조건 (공식 안내 https://pay.toss.im/franchise/ → "온라인몰을 직접 개발한 경우", 2026-12-24 읽음): 홈페이지 신청은 만 19세 이상 대한민국 국민만, 개인사업자는 대표자 본인만(휴대폰 본인인증, 대표자 = 실제소유자), 서류는 사업자등록증·신분증 사본·대표자 이름의 정산계좌(PDF·PNG), 심사 영업일 5일.
  사이트 심사: 바닥글의 사업자 정보가 신청서와 똑같을 것, 약관에 청약철회·환불, 기간 이용권은 1년 이내이고 남은 기간 부분 환불, **결제창이 이미 동작할 것** → 테스트 키(support-pay@toss.im 에 요청)로 먼저 붙인 뒤 신청. 그 뒤 서버 창을 인게임처럼 그리기(2단계), 건의·문의 창.
- **v2.8.3 서버 메뉴·서버 창 (2026-12-23) = 빌드 #97 — 2026-12-23 릴리스함 (#96 은 취소해서 번호가 건너뜀), 클라우드 3.9.6 = `cloud-19`**: Play AAB 는 `Downloads\jamsuham-v2.8.3-play\` (업로드 키 그대로, DEX 7.57MiB), Play 업로드는 사용자가 — #95 심사가 끝난 뒤를 권함. 사용자 "다 되면 웹이랑, 앱이랑 그냥 작업해. 이건 솔직히 테스트 할 필요도 없어서".
  smoke 첫 실행(51326127545)은 앱이 아무 서버에도 못 들어가서 실패 — 다이얼로그 처리를 Via 시작 단계에서 바꿔 끼워서(위 3.9.6 항목). 고친 뒤 51333033718 전부 통과(일반 채팅은 체험 서버가 돌려준 줄 하나만 — smoke 의 긴 채팅은 80번 보냄).
  **못 본 것 → 사용자가 한 번씩**: 폰 앱에서 도스온라인의 ☰·서버 창(상점 → 교환하기), 주소 단추의 확인 창
- **v2.8.2 칭호 그림 · 화면 끝까지 그리기 · Play 경고 둘 (2026-12-23) = 빌드 #95 — 2026-12-23 릴리스함, 클라우드 3.9.4 = `cloud-17`**: Play AAB 는 `Downloads\jamsuham-v2.8.2-play\` (업로드 키 그대로, DEX 7.92MB), Play 업로드는 사용자가 — #94(2.8.1) 정식 출시 심사가 끝난 뒤에 올리기를 권함(심사 중에 새 버전을 올리면 그 심사가 처음부터). smoke(실행 51161977356) 11개 작업 통과. 사용자 "앱도 적용해서 … 다음버전으로 패치해서 내놓고, 내가 올리는식으로". 엔진의 칭호 그림 규칙(위 클라우드 3.9.2~3.9.4 — 숨긴 pack.mcmeta·겹쳐 그리기·숨는 칭호는 자리도 안 차지함), 그림 글자 정보(줄 끝까지 + 줄 데이터),
  모든 안드로이드 버전에서 화면 끝까지 그리기(위 `app/`), Play 판 fragment 1.8.9. 앱 패치노트는 칭호 그림·그림 글자 정보 두 줄(화면 끝까지 그리기는 예전과 같아 보여서 안 적음).
  smoke.yml 의 insets 작업이 여덟 버전 모두 통과(2026-12-23 실행 51155178412 — 바·키보드 여백 32px·29px, 키보드를 닫으면 제자리, 가로 화면, 앱 충돌 0). Play 판 DEX 7.91MB(2.8.1 은 7.87MB), `enableEdgeToEdge` 호출이 DEX 에 남음.
  **못 본 것 → 사용자가 한 번씩**: 실제 폰에서 도스온라인 채팅의 칭호 그림(토끼 그림 → [검사장] 4칸, 장착 칭호는 안 보이고 빈칸도 없이), 안드로이드 14 이하 폰의 위아래 막대(앱 색으로 이어지는지)
- **v2.8.1 26.4·26.4.1 서버 · 마이크로소프트 로그인 고침 (2026-12-22~23) = 빌드 #94 — 2026-12-23 릴리스함, 클라우드 3.9.1 = `cloud-14` (2026-12-22, 노트북 업데이트됨)**: 사용자 요청 "도스온라인 서버가 26.4버전으로 올려서 … 26.4.1까지도 호환되게" + 웹 로그인 실패 신고. 웹 먼저 내고(사용자 "그러면 웹 먼저 끝내줄 수 있어?"), 사용자가 웹에서 로그인·도스온라인 접속을 확인한 뒤("접속 잘 되는듯") 앱을 냄(앞서 "ㅇㅇㅇ"). Play AAB 는 `Downloads\jamsuham-v2.8.1-play\` (업로드 키 그대로, DEX 7.87MB). 구조는 위 "26.4 로그인" 과 "## 계정" 의 `JavaXsts`. smoke(R8, 1.8.8·26.1 접속) 통과(실행 51084950891).
  **못 본 것 → 사용자가 한 번씩**: 폰 앱으로 도스온라인(26.4) 접속·오래 잠수, 폰 앱의 계정 추가(LG U+ 와이파이·데이터 — 기기 인증 서버를 안 거치게 바꿨으니 되어야 함), 실제 26.4 서버에서 문·버리기·걷기(바닐라 26.4·26.4.1 로는 통과)
- **v2.8.0 로비에서 돌아가기 · 패치노트 (2026-12-13) = 빌드 #93 — 2026-12-17 릴리스함** (smoke 통과 뒤, 웹 3.9.0 과 같은 날. Play AAB 는 `Downloads\jamsuham-v2.8.0-play\` — 업로드 키 그대로, Play Console 업로드는 사용자). 아래는 내기 전의 메모 (사용자: "앱은 할거면 그 jdk 파일 교체랑 다같이 할거임. 한번에" — jdk 파일 = Play 에 올리는 앱 파일(AAB)).
  낼 때: ① `app/src/main/assets/patchnotes.json` 맨 위의 날짜를 낼 날로 ② `[skip ci]` 없이 main 에 푸시(또는 `gh workflow run build.yml --ref main`) ③ AAB 를 사용자의 `Downloads\jamsuham-v2.8.0-play\` 에. 날짜가 비어 있으면 `build.yml` 이 멈춘다 — 그때까지는 main 에 푸시해도 앱이 나가지 않는다.
  그 전에 `smoke.yml` 을 한 번 돌려 패치노트 창(업데이트 뒤 한 번만, 📜)을 볼 것
- **v2.7.0 채팅 검색 · 화면 채팅 1만 줄 (2026-12-04) = 빌드 #91 — main 에 합쳐 릴리스함 (사용자: "그냥 너 추천대로 다 진행해서 릴리스까지 하셈")**: Play 에 올릴 AAB 는 사용자 PC 의 `Downloads\jamsuham-v2.7.0-play\app-play-release.aab` (빌드 #91). 사용자 요청 "채팅 검색기능도 만들어줄래?" → "채팅 무한채팅을 못하는 이유가 따로 있어?" → (화면 줄을 크게 늘리기 / 30일 기록 파일에서 더 불러오기 중) "1번 ㄱㄱ" → "그냥 너 추천대로 다 진행해서 릴리스까지 하셈".
  설계 `docs/superpowers/specs/2026-12-04-chat-search-design.md`, 계획 `docs/superpowers/plans/2026-12-04-chat-search.md` (구조는 위 `ChatPanel` 항목).
  제가 정한 것(사용자 승인): 찾은 줄로 이동하는 방식(카카오톡 대화방 검색처럼, 모아 보기 아님), 🔍 는 위 줄 💾 왼쪽, 1만 줄, 스크롤 막대, 닫으면 맨 아래로, 검색 중엔 새 줄을 따라가지 않음.
  안 하는 것: 30일 기록 파일 검색, 찾은 줄만 모아 보기, 클라우드 웹 화면의 검색, 시간·날짜로 찾기. 클라우드 서버가 앱에 다시 보내 주는 줄은 1,500줄 그대로.
  **못 본 것**: 1만 줄이 찼을 때 읽던 자리 고정(에뮬레이터에서 1만 줄을 못 만듦 — 계산만 PC 시험), 실제 바쁜 서버에서 검색 속도(PC 에서 1만 줄 18.8ms), 테마별 스크롤 막대 모양,
  안드로이드 16 기기의 새 뒤로 가기 방식(콜백) — smoke 에뮬레이터(API 34)는 옛 방식(onBackPressed)이라 그쪽만 봄.
  **브랜치 전체 검토(2026-12-04, 별도 검토자)에서 고친 것**: 검색을 닫아도 맨 아래로 안 가고 새 줄도 안 따라가던 것(닫으면서 목록이 길어져 ListView 가 옛 자리로 돌아감), 늘 켜 둔 빠른 스크롤 막대가 오른쪽 끝의 손가락을 가로채던 것,
  넓은 화면(두 칸)에서 뒤로 가기가 검색을 닫지 않고 앱을 나가던 것. smoke 에 긴 채팅(채팅 40번 → 화면 네 장 넘게)에서 검색 닫기·오른쪽 끝 스크롤, 가로로 돌린 두 칸 화면의 뒤로 가기 단계를 넣음.
  확인한 것: PC 시험 chatsearch 52 + demo·hardening·playupdate·errorreport·blockmatch·lockkey·pingpong, 앱 두 판 컴파일, smoke.yml 통과 — `32c1d32`(실행 47306938162), 고친 뒤 `4b0ebb9`(47313223572).
  고치기 전에 실패하는 것도 봄: `ca89821`(47312775658 — 검색을 닫아도 위에 남음, 두 칸 화면에서 뒤로 가기 → 앱이 나감), 빠른 스크롤 고침만 되돌린 임시 브랜치(47316521201 — 오른쪽 끝을 끌자 목록이 fill105 쪽으로 뜀, 브랜치는 지움).
  **실제 폰에서는 못 봄 → 사용자가 한 번씩**: 바쁜 서버에서 검색·▲▼·닫으면 맨 아래로, 위로 올려 읽는 동안 줄이 밀리지 않는지, 스크롤할 때 오른쪽에 나오는 막대를 끌어 멀리 가기, 오른쪽 끝에서 스크롤해도 목록이 뛰지 않는지, 태블릿(또는 가로로 돌린 폰)에서 뒤로 가기가 검색만 닫는지.
  **v2.7.0 검토에서 미뤄 둔 작은 것**: 다른 탭에서 뒤로 가기를 누르면 숨은 검색 줄이 조용히 닫힘(한 번 더 눌러야 나감) · 화면 줄은 개수로만 제한 — 악의적인 서버가 아주 큰 줄을 보내면 메모리를 많이 씀
    (예전 500줄에서도 한 줄이 수 MB 일 수 있었음. 막으려면 서버별 글자 수 한도 — SessionHub 와 화면 목록이 같이 잘라야 함) · `ChatText.plain` 을 볼 때마다 다시 만듦(PC 에서 여러 조각 줄 1만 줄 검색 33~38ms), `ChatSearch.within` 은 조각 수 × 찾은 수
    (악의적인 한 줄을 "a" 로 찾으면 그 줄을 그릴 때 약 1.4초) · 🔍 만큼 제목 칸이 줄어 360dp 폰의 끊긴 상태에서 서버 이름 자리가 30~60dp · smoke 에 폰의 뒤로 가기·다른 탭에서 🔍 단계가 없고 화면 키보드가 꺼져 있어 키보드로 목록이 줄어드는 경우는 안 봄 ·
    TalkBack 이 검색 ▲▼ 와 입력 기록 ▲▼ 를 구별 못 함(contentDescription 없음) · 빠른 스크롤 막대가 보이는 1.5초 동안은 오른쪽 끝을 잡으면 막대를 끈다(안드로이드 기본 동작과 같음)
- **v2.6.0 문 우클릭 (2026-12-04) = 빌드 #90 — main 에 합쳐 릴리스함 (사용자 결정 "main 에 합치고 푸시")**: Play 에 올릴 AAB 는 사용자 PC 의 `Downloads\jamsuham-v2.6.0-play\app-play-release.aab` (빌드 #90). 사용자 요청 "우클릭 눌러서 문을 열 수 있게 … 일단은 문만", "우클릭 리치 안 범위로 진행해서 A로 해줘 … 서바이벌 기준으로 해줘".
  설계 `docs/superpowers/specs/2026-12-04-door-interaction-design.md`, 계획 `docs/superpowers/plans/2026-12-04-door-interaction.md` (구조는 위 `world/Doors.kt` 항목).
  확인한 것: PC 시험 doors 64·door 132(1.21.4)·doorvia 6(1.8.8·1.12.2·1.21.8·26.1) + 기존 physics·shapes·demo·walk·knock·sneak(1.21.4·1.8.8)·sneakroof·drop(1.21.4·1.12.2)·showcase, 앱 두 판 컴파일,
  smoke.yml(브랜치 `7deba8d`, 실행 47287834063) 통과 — 지도 탭에 웅크리기·문 버튼이 나란히, 폰(1080×1920)의 지도 높이 약 493px (v2.5.1 은 약 530px, 문 버튼을 아래 줄에 두었을 때는 369px).
  **실제 서버·실제 폰에서는 못 봄 → 사용자가 한 번씩**: 나무 문 여닫기, **잠금 표지판 철문**(우클릭으로 열리는지, 손의 블록이 놓이지 않는지), 서버가 되돌리거나 핵으로 보지 않는지, 지도 테두리·버튼 글자.
  다음에 할 수 있는 것(이번에는 안 함): 다락문·울타리 문·버튼·레버, 클라우드 잠수의 문 버튼
  **브랜치 전체 검토(2026-12-04, 별도 검토자)에서 고친 것**: 메뉴가 열려 있는 동안 받은 아이템(상점·보상 메뉴)을 빈손 판단이 못 보던 것 → 위 `mirrorMenuSlot`. smoke.yml(브랜치) 통과 — R8 을 거친 release 의 지도 탭에 문 버튼이 흐리게 나옴.
  **사용자 결정 (2026-12-04, 검토 뒤 물은 것)**: ① 핫바가 가득일 때 → "가방 빈칸으로 옮기기" (구현함, 위 `DoorRules`·`useDoor`. 설계 6.3.1) ② 지도가 약 30% 작아진 것 → "웅크리기 옆에 나란히" (구현함) ③ 그 둘을 고치고 시험한 뒤 main 에 합쳐 푸시.
  **가방 빈칸에서 알아 둘 것**: 1.16 이하 서버에서는 하지 않는다(위 이유. 그 서버들에서는 예전처럼 핫바에 빈칸이 있어야 함) · 1초 넘게 걸린 늦은 답으로 서버가 나중에 옮기면 아이템은 가방에 남는다(잃지는 않음) ·
    되돌리기 전에 그 핫바 칸에 주운 아이템이 들어오면 둘이 자리를 바꾼다(잃지는 않음) · 실제 서버(Paper·잠금 플러그인·안티치트)에서는 아직 못 봄 — 사용자가 핫바를 채운 채 철문을 한 번 눌러 볼 것.
  **이번에 알게 된 예전 문제 (안 고침)**: 1.16 이하 서버는 받아들인 인벤토리 클릭의 결과를 보내지 않는다 → 그런 서버에서 인벤 탭의 버리기(THROW)·가방 아이템 사용(SWAP) 뒤 인벤 탭이 서버가 다시 보낼 때까지 예전 모습으로 남는다 (`harness drop` 은 가짜 서버라 못 잡음)
  **v2.6.0 검토에서 미뤄 둔 작은 것**: 0.2초 넘어 두 번 누르면 문이 되돌아가고 첫 누르기의 1.5초 확인이 "서버가 막았을 수 있어요"라고 잘못 말함(앱이 SENT 뒤에 그만둔 경우도 같은 문구) ·
    고개 틱과 우클릭 틱 사이에 문 상태나 웅크림이 바뀌면 우클릭의 누르는 점이 보낸 회전과 어긋남 · 누르는 0.2초 사이에 연결이 끊기거나 다시 로그인하면 그 서버에는 빈 칸을 든 채 남음 ·
    LOGIN 이 `useDoor` 의 CAS 와 작업 넣기 사이에 끼면 되돌리기를 잃을 수 있음(아주 짧은 틈) · 죽어 있는 동안(자동 리스폰 전 1초)에도 누를 수 있음 · `useBlockAt` 은 리치·가림·고개 없이 보내는 공개 함수(시험용) ·
    시험이 없는 것: 누르는 중 메뉴 열림·다시 로그인, 가만히 연타, 다른 버전에서 단계 기계(ROT·SET_CARRIED_ITEM), 버튼 글자·1.5초 확인(판단을 core 로 빼면 시험 가능)
- **v2.5.0 Play 앱 안 업데이트 · 오류 보내기 · 보안 다지기 (2026-12-03)**: 사용자가 "이것까지 다 만들면 올리겠다"고 한 묶음 (자세한 것은 위 "Play 앱 안 업데이트 · 오류 보내기 · 보안 다지기" 절).
  **2026-12-03 에 `main` 에 합쳐 릴리스함 = 빌드 #86** (사용자가 "남은 것들 처리" 뒤 "나머지는 알아서 처리"라고 함 — 그 앞에 합치기를 물었고 추천이 "합치고 푸시까지"였다).
  Play 에 올릴 AAB 는 사용자 PC 의 `Downloads\jamsuham-v2.5.0-play\app-play-release.aab` (빌드 #86). 같은 폴더의 `update-test\` 에는 업데이트 창을 시험할 수 있게
  같은 코드로 빌드 번호만 더 높은 AAB(브랜치 `v2.5.0` 에서 `build.yml` 을 직접 실행한 것)를 둔다. 브랜치 `v2.5.0` 은 그런 빌드를 더 만들 수 있게 지우지 않았다.
  확인한 것: PC 시험(playupdate 22·errorreport 59·hardening 35·packlimits 16 + 기존 걷기·넉백·버리기·웅크리기 3개 버전·누르는 채팅·체험·팩 시험), 브랜치 빌드 #85 의 Play 판 AAB(릴리스한 것과 같은 코드. DEX 7.73MB — v2.4.1 은 7.64MB, 권한 8개 그대로, R8 비율 14.0%, 서명 키 그대로),
  R8 을 거친 Play 판을 에뮬레이터에서(스토어 없는 기기에서 업데이트 배너 없음, 오류 보내기 창·지우기, 일부러 죽인 뒤 다시 켰을 때의 알림 줄·내용 보기·메일로 보내기(오류 전체를 실은 메일 화면이 열림), 기존 흐름 전부, 1.8.8·26.1 접속).
  **못 본 것 → 사용자가 한 번씩**: ① **Play 의 업데이트 창** (테스트 트랙에서 받은 v2.5.0 이 깔린 폰 → 빌드 번호가 더 높은 AAB 를 같은 트랙에 올려 게시 → 앱 켜기. 자동 창은 빌드마다 한 번, 배너는 계속)
  ② **마이크로소프트 로그인** (로그인 화면을 손봄 — 계정 추가가 되는지. 계정을 하나 더 추가할 때 메일 주소부터 다시 묻는 것은 의도한 것) ③ 실제 서버에서 누르는 버튼([수락] 등 — "/" 로 시작하지 않는 것은 보내지 않고 입력창에 들어감)·접속자 얼굴·칭호 그림이 예전처럼 보이는지,
  `/login 비밀번호` 가 화면에 `/login ****` 로 보이고 로그인은 되는지 ④ 실제 폰에서 앱이 꺼진 뒤의 알림 줄 → 메일로 보내기(메일 앱에 내용이 채워지는지)
  **사용자의 답을 기다리는 것**: (가) **데이터 사용량** — 사용자가 "앱만이 아니라 폰 전체 사용량이 나오는 것 같다"고 했는데, 코드(연결의 바이트 수 → `SessionHub.ratePerHour`)와 측정(앱이 센 13180/1425 바이트, 사이에 둔 프록시가 센 13191/1604 바이트)으로는
  그 서버와의 마인크래프트 연결만 센다(리소스팩 그림 글자·스킨·로그인 통신은 세지 않음 — 실제보다 **덜** 나올 수는 있어도 더 나오지는 않는다). **어느 화면의 어느 숫자를 무엇과 비교했는지 듣기 전에는 고치지 않는다**
  → **사용자의 답 (2026-12-03)**: "네이버웹툰 같은 것을 같이 켜 둔 상태로 놔두니까 22MB 까지 올라갔다, 최적화를 켜 놨는데도. 평소엔 5~9MB 사이" (알림·상태 탭의 시간당 숫자로 이해함. '최적화'가 앱의 데이터 절약 모드인지 배터리 최적화인지는 아직 모름).
  코드로 확인한 것: 그 숫자는 `Traffic.perHour` = **잠수를 시작한 뒤의 합계(모든 접속) ÷ 서버에 들어가 있던 시간** 이다 — 최근 속도가 아니라 누적 평균. 접속할 때 한꺼번에 받는 양(청크·접속자 목록·레지스트리)이 통째로 들어가므로
  시작·재접속 직후에는 크게 나오고 시간이 지나면 내려간다(접속 한 번에 1.5MB, 평소 7MB/h 라면 6분 뒤 22MB/h, 한 시간 뒤 8.5MB/h). 재접속이 잦으면 실제로도 많이 쓴다. 다른 앱의 통신은 셀 길이 없다.
  시야 거리는 늘 2청크이고, **데이터 절약 모드는 스킨·리소스팩 받기만 줄이지 마인크래프트 연결의 양은 줄이지 않는다.** 그날 22MB 가 시작 직후였는지·재접속이 있었는지·서버가 붐빈 시간이었는지는 모른다(사용자에게 물음).
  **사용자 결정 (2026-12-03, 위 설명을 듣고): "그럼 그냥 놔둬" → 표시를 바꾸지 않는다.** 다시 이야기가 나오면 그때의 선택지: ① 접속할 때 드는 양과 접속 중 속도를 나눠 보여 주기(알림 = 접속 중 시간당, 상태 탭 = 둘 다 + 접속 횟수) ② 최근 1시간 사용량으로 바꾸기(한 시간이 안 되면 "지금까지 N MB") ③ 숫자는 두고 문구만 "시작 뒤 평균"으로
  (나) GitHub 판의 서명 키(공개된 키)·debug 빌드 — **사용자 결정 (2026-12-03): 추천대로** = 지금은 키를 바꾸지 않고, Play 정식 출시 뒤 GitHub 판 사용자를 Play 로 안내한다
  (다) 자동 클릭 규칙을 "포함"보다 엄격하게 할지 — **사용자 결정 (2026-12-03): 일단 그대로 둔다**
  (라) 묻지 않고 정한 기본값: 오류 메일 보관 "확인 후 삭제, 길어도 1년", 로그인 화면 캡처 막기, `/l`·`/pin` 도 비밀번호 명령어로 봄, 리소스팩 한도 값, Play Console 데이터 보안은 "수집 안 함" 그대로(오류 보내기는 이용자가 직접 보내는 메일)
  알아 둘 것: 메일로 온 꺼진 기록에서 앱 코드의 스택은 R8 이 줄인 이름이다 → 머리 줄의 `Build N` 과 같은 빌드의 AAB 안 `BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map` 으로 되돌린다(`retrace`). 그래서 릴리스한 AAB 는 지우지 않는다 (main 빌드는 `gh release download build-N -p play-mapping.txt` 로도 받는다. 브랜치에서 직접 돌린 빌드의 AAB 는 릴리스가 없으니 AAB 를 둘 것)
  - **v2.5.0 브랜치 전체 검토(2026-12-03, 별도 검토자)에서 고친 것**: 리소스팩의 CPU·메모리 한도가 실제로는 묶이지 않던 것(8KB 짜리 zip 으로 55초, 109KB 짜리 zip 으로 1.4GB — 일의 양·항목 수·팩 합계 한도를 더함), AuthMe 별칭 `/log`·`/cp`, 오류 글 가리기가 긴 글자열에서 몇 초씩 걸리던 것.
    **그 뒤 사용자 요청("남은 것들 처리")으로 고친 것 (2026-12-03, 위 절에 반영)**: 보낸 꺼진 기록을 7일 남기기 · 메일에 맨 안쪽 원인 남기기 · 가리기(`pass=`·`pwd=`·`sessionid=`·`?code=`·쿠키 줄) · `files/errors/` 기기 이전 제외 ·
    로그인 화면(켤 때 웹 저장소 지우기, 늦은 종료 처리) · Play 업데이트(받다가 실패한 뒤의 배너, 버튼 무반응, 창 띄우기 오류, 진행률마다 다시 그리기, 듣기 풀기) · 팩(이름 순서, 통째로 받은 zip 의 목록 알림, 못 받는 팩 되풀이 받기) ·
    그림 보관 열쇠에 팩 번호(다른 서버의 같은 경로 그림이 나오던 것) · R8 맵핑을 릴리스에 같이 올리기.
    **그래도 남은 것**: 원인이 여러 겹이면 메일(6,000자)에서 가운데 원인들은 빠진다(맨 안쪽과 바깥은 남음, 복사에는 전부) · 보낸 꺼진 기록은 7일 동안 그 뒤의 오류 보내기 메일에도 함께 실린다(제목의 "앱 꺼짐"은 아직 안 보낸 기록이 있을 때만) ·
    Play 가 "받는 중"이라면서 설치 상태는 받는 중이 아닌 드문 경우(설치 중·화면 필요)에 "새 버전이 있어요" 배너가 뜨고 [업데이트]가 반응하지 않을 수 있다(실제 Play 에서만 확인 가능) · 로그인 화면이 열린 채 앱이 죽으면 웹 로그인 흔적은 다음에 로그인 화면을 열 때 지워진다 · 줄바꿈으로 나뉜 토큰의 뒤쪽과 `/` 가 든 긴 값은 가리지 못함 ·
    주소가 매번 바뀌는 팩 주소를 쓰는 서버(위 S2) · 통째로 받는 길의 150MB · 그림 글자가 하나도 없는 팩은 기기에 받아 두지 않아 접속 때마다 목록을 다시 읽음(예전부터 일부러 — 잠깐의 실패를 굳히지 않으려고) ·
    **앱 쪽 변경(로그인 화면·Play 업데이트 연결·그림 보관 열쇠·못 받는 팩 쉬기)은 PC 시험이 없다 — 컴파일과 에뮬레이터의 기존 흐름으로만 확인** (판단 부분만 core 로 빼서 시험함)
  - **v2.5.0 검토에서 미뤄 둔 것** (설계 `2026-12-03-security-hardening-design.md` 5절): 로그인 WebView 가 마이크로소프트 주소 밖으로 나가는 것 막기, 채팅 기록 파일 크기 상한, 예전 평문 토큰 다시 암호화, 평문 http 전체 허용(리소스팩 때문),
    그림 글자 캐시 이름이 서버가 준 SHA-1, 다른 앱이 화면을 덮는 것(tapjacking) 대비, `MS_CLIENT_ID` 가 비면 조용히 공식 런처 ID 로 돌아가는 것, CI 액션을 커밋 해시로 고정
- **v2.4.1 Play 판에 R8 (2026-12-03)**: Play Console 이 "DEX 코드 최적화가 기준점 미만 — 난독화(0%), 해결 기한 2027년 2월" 을 띄워서 켰다 (자세한 것은 "빌드·배포"의 R8 항목). 2026-12-03 에 `main` 에 합쳐 릴리스함(사용자 승인). GitHub 판은 달라진 것이 없다.
  확인한 것: R8 을 거친 release 빌드를 에뮬레이터에서 눌러 보기(예전 빌드가 저장한 체험 서버·차단 목록이 업데이트 뒤에도 그대로, 전체 흐름, 앱 충돌 0) + 1.8.8·26.1 시험 서버 접속(smoke.yml 의 `smoke`·`versions`),
  AAB 의 맵핑에서 저장 모델 이름 보존, PC 에서 R8 을 거친 엔진으로 5개 버전(1.8.8·1.12.2·1.21.4·1.21.8·26.1) 접속·걷기·버리기·넉백·웅크리기.
  **2026-12-03 사용자 확인: v2.4.1(빌드 #80)을 비공개 테스트에 올리자 경고가 사라졌다 (비율은 13% 쯤으로 보임). 새 버전을 올리면 변경 사항이 다시 검토로 넘어간다.**
  **못 본 것 → 사용자가 한 번씩**: ② 테스트 트랙으로 받은 앱에서 **마이크로소프트 로그인과 실제 서버 접속** (R8 을 거친 로그인은 자동으로 시험할 수 없다) ③ 이미 깔려 있던 앱을 업데이트한 뒤 서버 목록·계정이 그대로인지
- **v2.4.0 이동을 실제 게임처럼 (2026-11-29, 출시 전에 사용자가 요청한 세 가지)**: 열린 문으로 못 나가던 것(블록별 충돌 상자), 맞아도 안 밀리던 것(넉백), 웅크리기 버튼.
  설계 `docs/superpowers/specs/2026-11-29-movement-fidelity-design.md`, 계획 `docs/superpowers/plans/2026-11-29-movement-fidelity.md`. 2026-11-29 에 `main` 에 합쳐 릴리스함(사용자 승인).
  PC 시험(shapes 42·physics 52·knock 12·sneak 8 × 5개 버전·sneakroof 9·기존 걷기·버리기·체험, 클라우드 38·웹 23)과 에뮬레이터 눌러 보기(지도 탭의 웅크리기 켜기·끄기)로 확인.
  **실제 서버·실제 폰에서는 못 봄 → 사용자가 한 번씩**: 열린 문 지나가기, 맞아서 밀려나기(밀치기 인챈트 포함), 웅크리기(서버에서 웅크린 것으로 보이는지·모서리에서 안 떨어지는지), 서버가 자꾸 제자리로 되돌리지 않는지.
  Play 에 올릴 AAB 는 **이 버전의 빌드**로 (v2.3.1 = 빌드 #77 것은 올리지 않는다). 스토어 스크린샷은 v2.4.0 화면(지도 탭의 웅크리기 버튼)으로 다시 찍어 `docs/store/screenshots/` 에 바꿔 두었다.
  알아 둘 것: 접속 때의 한두 걸음은 북쪽이 막혀 있으면 남쪽으로만 1칸쯤 가고 끝난다(예전부터 그랬음, 안 고침)
  - **v2.4.0 검토에서 미뤄 둔 작은 것** (급하지 않음, 정식 출시 뒤 하나씩): 옆으로 막히면 벽에 딱 붙지 않고 조금 앞(걷기 0.1칸 미만, 넉백 최대 0.25칸)에서 멈춤 ·
    점프를 누른 채 위로 밀리면 솟는 속도가 0.42 로 덮임(실제 게임은 큰 쪽) · 공중으로 텔레포트되거나 발밑 블록이 사라지면 입력이 있을 때까지 떠 있음(예전부터 — 서버가 "비행"으로 킥할 수 있음) ·
    텔레포트의 상대 속도 플래그(0x20·0x40·0x80)와 울타리 위에 내려서기는 시험이 없음(손으로는 확인) · `knock` 시험은 1.21.4 서버만 · 열린 문은 몸이 지나갈 틈이 0.2칸뿐이라(실제 게임과 같음) 벽을 타고 비스듬히 밀어야 잘 들어감
- **Play 심사 제출 (2026-11-28 새벽 기준, 위 v2.4.0 을 낸 뒤 이어서)**: 앱은 v2.3.1 = 빌드 #77 까지 릴리스됨 (v2.3.0 = 빌드 #76). Play 에는 아직 v2.2.0(빌드 #75, 내부 테스트)만 올라가 있다.
  먼저 사용자에게 Play Console 을 어디까지 했는지 묻고 이어 간다
  - **2026-12-02: 사용자가 앱 콘텐츠 신고를 모두 채우고(로그인 세부정보 짧은 글, 포그라운드 서비스 신고 + 직접 찍은 영상, 광고 ID "아니요") 비공개 테스트 버전(v2.4.0 = 빌드 #78)을 검토에 보냄.**
    아래 "사용자가 할 일" 가운데 Play Console 입력은 끝난 것으로 본다. 다음: 심사 결과 기다리기(반려되면 반려 글부터) → 승인되면 테스터 탭의 참여 링크를 12명 이상에게 → 14일 연속 → 프로덕션 액세스 신청(`docs/PLAYSTORE_PLAN.md` 6단계).
    심사 중에는 심사용 계정 비밀번호·2단계 인증(꺼 둠)·유튜브 영상(일부 공개)을 그대로 둔다
  - **2026-12-03: 비공개 테스트 심사 통과** (대시보드의 "비공개 테스트 버전 게시"에 체크). 참여를 선택한 테스터 4명 → 12명이 될 때까지 테스터 탭의 참여 링크를 돌린다 (목록에 넣은 구글 계정으로 로그인한 채 열어야 함), 그 뒤 14일 연속.
    Play Console 은 참여 인원 수만 보여 주고 누구인지는 보여 주지 않는다. 다음에 올릴 AAB 는 v2.4.1 = 빌드 #80 (위 v2.4.1 항목)
  - **사용자가 할 일**: ① Play 판 AAB 올리기 (v2.4.0 = 빌드 #78 것을 사용자 PC 의 `Downloads\jamsuham-v2.4.0-play\app-play-release.aab` 에 받아 둠. `jamsuham-v2.3.1-play` 의 빌드 #77 은 옛것) ② 스토어 설정 → 연락처 이메일(테스트 트랙의 의견 주소도)을 jamsucraft@naver.com 으로
    ③ 로그인 세부정보 "기타 정보"를 체험 방법이 든 새 영어 글로 (`docs/store-listing.md` 의 "앱 액세스". 칸이 500자 제한이라 **짧은 글**을 넣는다 — 2026-12-02 사용자가 그렇게 넣음. 긴 글은 참고용) ④ 콘텐츠 등급 설문의 차단·신고 항목 "예" ⑤ 데이터 보안("수집 안 함") 저장
    ⑥ 스크린샷을 새 그림으로 (`docs/store/screenshots/` — v2.4.0 화면으로 다시 찍어 둠) ⑦ 실제 폰에서 체험 서버 → 알림 → 화면 끄기 → 끊기 한 번 ⑧ 새 메일함(jamsucraft@naver.com)이 받는지 확인 ⑨ 심사가 끝나면 마이크로소프트 2단계 인증 다시 켜기.
    사용자용 순서 안내는 사용자 PC 의 `Downloads\플레이콘솔_입력안내.txt`
  - **사용자에게 받아야 하는 것**: 포그라운드 서비스 신고에 넣을 시연 영상 링크(유튜브 일부 공개, 사용자가 직접 찍어야 함). 심사 안내 글은 짧은 글을 쓰므로 공개 서버 주소는 필요 없다
  - **사용자가 아직 확인하지 않은 기본값** (v2.3.0 을 묻지 않고 내면서 정한 것): 이용 약관 문구(`assets/legal/terms.md`·`terms-en.md`, 초안 — 법률 검토 없음. 크게 고치면 `Terms.VERSION` 을 올림. 문의 주소만 바꾼 v2.3.1 은 올리지 않았음),
    신고 메일 보관 "확인이 끝나면 지우며 길어도 1년"(개인정보처리방침 2번), 데이터 보안 "수집 안 함"(신고는 이용자가 직접 보내는 메일이라는 해석). 신고·문의 주소는 사용자가 jamsucraft@naver.com 으로 정함(`AppInfo.CONTACT_EMAIL`)
  - **반려되면** 반려 글부터 읽는다. 메일 신고 + 기기 안 차단이 부족하다는 것이면 앱 안 신고 접수(받을 서버 필요), 로그인 때문이면 심사 안내 글과 체험 서버 들어가는 길을 다시 본다
  - **v2.3.0 검토에서 미뤄 둔 작은 것** (급하지 않음): `길드 > 이름: 말` 모양은 쓴 사람을 못 찾음 · 차단한 사람 이름이 든 사망·접속 줄도 숨겨짐 · 직접 입력으로 자기 닉네임을 차단할 수 있음 · 체험 서버에 접속 수 제한·무응답 끊기 없음 ·
    아주 긴 채팅 줄을 신고하면 메일 앱이 안 열리고 복사로 넘어갈 수 있음(2000자쯤에서 자를 것) · 안 쓰는 `BlockList.version` · 언어를 바꾼 뒤 체험 서버의 목록 글이 다음 핑까지 옛 언어
  - **에뮬레이터에서 안 눌러 본 것**: 한 줄에 여러 명이 걸릴 때의 "쓴 사람 차단", 닉네임 직접 입력 차단, `SessionHub.dropItem` 의 잠금 확인(화면이 먼저 막음). v2.3.1(주소 변경)은 컴파일·PC 시험만 했음
- **접속용 서버 실사용 확인 (사용자)**: 본 서버에 `workerPort` 설정 → `data/worker.key` → 다른 컴퓨터에서 `jamsu-cloud worker` → 본 서버 로그 `[노드] 연결됨`·`[배정] … → 이름`, 접속용 서버를 껐을 때 30초 뒤 옮겨지는지
- **클라우드 잠수 실사용 확인 (사용자, 예전 앱 기준 — 연결 방법은 3.11.0 에서 바뀜)**: 서버 컴퓨터에 jamsu-cloud.zip 설치 → msClientId 입력 → 웹 기기 코드 로그인 / 앱 "연결"(v2.0.0 에서 새로 로그인한 계정) / 클라우드에서 시작·채팅·끊기 /
  폰 잠수 중 클라우드 시작 차단·반대 방향 차단이 실제 폰에서 되는지. HTTPS 공개(Cloudflare 터널 또는 Caddy), 저장소 변수 CLOUD_URL
- 클라우드 다음 작업 후보: 앱이 뒤에 있을 때 사망·메뉴 푸시 알림 (도스온라인의 같은 IP 허락은 사용자가 받음)
- v2.0.0 새 로그인(자체 client ID) 확인: 계정 추가 → 주소가 login.microsoftonline.com/consumers → 로그인·서버 접속 (v1.7.1 은 버그로 실패했을 수 있음)
- (완료 2026-11-23) **업로드 서명 키**: 사용자가 upload.jks 를 만들고 Secrets 4개 등록 → 시험 빌드에서 `jamsuham-play-aab`(서명됨) 확인
- **FastPack 다음 작업 (사용자 요청, 다음 세션 첫 작업)**:
  ① 게임 안 설정 창 — Mod Menu 연동(루나 모드 목록에 modmenu 있음, maven.terraformersmc.com 의 com.terraformersmc:modmenu 1.21.4용을 compileOnly,
  fabric.mod.json entrypoints "modmenu", suggests). Screen 에 버튼: 게임 다시 켜도 유지 / 재접속 때 다시 적용 안 함 / 나눠 받기 / 채팅 알림 켜기·끄기,
  "남겨 둔 팩 지금 정리"(DownloadedPackSource 인스턴스를 <init> 에서 정적 참조로 잡아 dropKept 호출). 값은 config/fastpack.properties (FastPackState 에 키 추가, 믹스인에서 확인)
  ② 로그를 나만 보이는 채팅으로 — gui.getChat().addMessage(Component.literal("[FastPack] …")), 팩 처리는 접속 설정 단계라 바로 띄우면 안 보임 →
  큐에 모아 두었다가 Minecraft.tick(MinecraftMixin) 에서 player != null 일 때 내보내기. System.out 로그는 그대로 유지
  ③ 0.3.0(게임 다시 켜도 유지) 시험 결과 확인
- **(승인됨 2026-11-23) Mojang Minecraft API**: 승인 메일 받음 → 사용자가 저장소 Variables 에 MS_CLIENT_ID 등록 후 새 빌드에서
  계정 추가 시 로그인 주소가 login.microsoftonline.com/consumers 인지, 로그인·서버 접속이 되는지 확인 (실패 시 403 Invalid app registration 여부)
- **접속자 전체 목록 버튼**: 사용자가 도스온라인에서 `/list`·`/glist` 결과를 보내 주면 그 형식으로 파싱해 보여 주는 버튼 만들기 (서버가 Tab 목록엔 일부만 보냄)
- Play 출시: 그래픽 1024×500(배너로 만들어 줄 수 있음)·스크린샷·테스터 12명 14일·앱 콘텐츠 신고(docs/store-listing*.md)
- 나중: 클라우드 24시간 잠수(프리미엄, 아는 형 서버) — 같은 IP 다계정 제한·모장 429·토큰 보관 책임 설명함, iOS, 후원·Play 결제
- 학교 와이파이 차단 우회는 도와주지 않기로 함 (요청서 초안·데이터 절약 모드로 대신)

## 해결 못 한 것 / 다음 할 일
- (해결) 도스온라인: 리소스팩 창 메뉴 열림·자동 클릭, 보호된 팩의 칭호 그림 표시까지 확인됨 (v1.5.11~1.5.13)
- **출시 전 가장 큰 남은 일**: 정품 로그인이 마인크래프트 공식 런처의 client ID(`MsaConstants.JAVA_TITLE_ID`, AccountStore.msaConfig)를 쓴다 →
  Play 출시 전 자체 Azure 앱 + Mojang 의 Minecraft API 승인을 받아 교체해야 함. 코드는 준비됨: 저장소 변수 MS_CLIENT_ID 를 등록하면
  매니페스트 meta-data 로 들어가 자체 ID(consumers 엔드포인트)로 로그인. 절차 docs/MS_LOGIN.md, 업로드 키 docs/RELEASE_KEY.md.
  2026-11-22: Azure 앱(client ID 9f60141c-29ac-4d71-8fa1-f89e32a085e7) 등록·Mojang 신청 제출 → 2026-11-23 승인(allow list 등록)
- **플레이스토어 출시 준비**: 개발자 계정(만 18세 이상 명의), 테스터 12명·14일, 비공개 서명 키, 앱 안 업데이트(REQUEST_INSTALL_PACKAGES) 빼기,
  포그라운드 서비스 신고(문구는 store-listing.md), Play 결제로 `Plan.isPremium` 연결 (GitHub 판만 버전 글씨 7번 테스트 토글, Play 판은 항상 무료),
  자체 MS client ID(Mojang 승인) — Play 판 빌드 분리·정보 화면·개인정보처리방침은 완료
- **라이선스**: ViaVersion 은 GPL-3.0 → 앱에 넣어 배포하면 앱 소스도 GPL 로 공개해야 함
- **iOS**: 아이폰은 백그라운드에서 연결을 유지할 수 없어서, 클라우드 서버가 접속을 유지하고 앱은 화면만 보여 주는 구조가 필요
  (core 를 서버 쪽에 두면 GPL 배포 문제도 줄어듦)
- Play 프로텍트가 사이드로드 APK 를 "유해한 앱" 으로 막는 경우가 있음 (앱 안 설치 기능·공개 서명 키 때문으로 추정)
