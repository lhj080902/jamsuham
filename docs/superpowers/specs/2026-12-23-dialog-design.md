# 서버 다이얼로그(대화창) 열기 (2026-12-23 — 1단계 만듦: 앱 2.8.3 / 클라우드 3.9.5)

처음에는 조사·제안만 적은 초안이었다. 사용자가 답한 뒤(아래 "결정") 1단계를 만들었다 — 아래 "만든 것".

## User spec (exact quote)

> ㅊ추가로 다음패치는 미리 말해두지만 다이얼로그라고 이번에 새로 생긴 창인데, 그것도 열 수 있게 만들어야함. 일단 간단하게 만들어만 두고, 나중에는 아에 인게임처럼 그래픽이랑 그런거 다 보이게 하고, 인벤창으로 띄우는 메뉴 방식도 마찬가지로 진행할 예정임.

사용자(2026-12-23, 2.8.2 를 Play 심사에 낸 뒤): "일단 정상적으로 제출했고, 이제 우리 다이얼로그 빠르게 작업해야함 다이얼로그 열리도록 앱 / 웹 둘다 작업해줘."
"그냥 아무 창도 안떠. 도스온라인이 넘어오면서 일반 메뉴창에서 ( 인벤창 ) 다이얼로그 메뉴창으로 바뀐거야. 다른서버들은 아직 유지중일수 있으니까, 다이얼로그 형식도 열 수 있게 만들자 그소리임."

## 결정 (2026-12-23)

- 도스온라인에서 여는 길: "키 (빠른 동작), 채팅으로 입력해서 열음." (빠른 동작 키 + 채팅에 명령어)
- 1단계: "메뉴 창으로 + 버튼 (추천)" — 지금처럼 ViaBackwards 의 상자 흉내로 열고, 앱·웹에 [서버 메뉴] 버튼. 앱 고유 창은 2단계
- 웹(클라우드)도 같이

## 다이얼로그란

1.21.6(2025-06) 에 생긴 서버 창이다. 제목, 본문(글·아이템), 입력칸(글·체크·선택·슬라이더), 버튼으로 되어 있다.
종류는 notice(확인 버튼 하나), confirmation(예/아니오), multi_action(버튼 여러 개), server_links(서버 링크 목록), dialog_list(다른 다이얼로그 목록)가 있다.

여는 길은 넷이다.
1. **서버가 띄운다**: `show_dialog` 패킷(플레이·설정 단계 둘 다). 닫을 때는 `clear_dialog`.
2. **채팅을 누른다**: 글의 click_event `show_dialog` (채팅·책·표지판).
3. **플레이어가 직접 연다**: 빠른 동작(Quick Actions) 키가 `#minecraft:quick_actions` 태그의 다이얼로그를, 일시 정지 화면의 버튼이 `#minecraft:pause_screen_additions` 를 연다.
4. 1.21.9+: 서버 행동 강령(code of conduct)을 설정 단계에서 띄운다.

버튼 동작: open_url, run_command, suggest_command, change_page, copy_to_clipboard, show_dialog(다른 다이얼로그), custom(서버로 `custom_click_action` = id + payload. 입력값을 넣는 `dynamic/run_command`·`dynamic/custom` 템플릿도 있다).

## 지금 앱은 (조사, 2026-12-23 — ViaBackwards 5.13.2 의 jar 를 열어 봄)

- 앱은 1.21.4 로 말한다. 그래서 다이얼로그는 ViaBackwards 의 `Protocol1_21_6To1_21_5` 가 대신 받는다.
  설정 `dialogs-via-chests: true`(기본)이면 `ChestDialogViewProvider` 가 다이얼로그를 **상자 메뉴로 흉내 낸다**.
  그래서 서버가 띄운 다이얼로그(1번)는 앱의 메뉴 창에 보이고, 칸을 누르면 ViaBackwards 가 버튼 동작을 한다.
  예전에 1.21.6+ 시험 서버의 notice 다이얼로그가 메뉴로 열리는 것을 봤다 (`ViaSetup.kt` 의 "대화창이 가끔 사라짐" 메모).
- ViaBackwards 는 받은 다이얼로그 레지스트리와 태그를 `RegistryAndTags` 에, 서버 링크를 `ServerLinks` 에 둔다.
  보여 주는 쪽은 `DialogViewProvider`(openDialog·closeDialog) 공급자다. 이것을 앱 것으로 바꾸면 해석이 끝난 `Dialog`(제목·위젯·버튼)를 그대로 받을 수 있다.
  키 교환을 앱의 공급자로 바꾼 것(`ViaSetup.AppKeyExchangeProvider`)과 같은 방법이다.
- **채팅의 다이얼로그 링크(2번)**: ViaBackwards 가 click_event `show_dialog`·`custom` 을 `run_command "vv_<UUID>"` 로 바꾸어 둔다 (`ClickEvents.storeClickEvent`).
  그 명령이 서버로 나갈 때 가로채서(`handleChatCommand`, CHAT_COMMAND 패킷) 다이얼로그를 연다. **이 명령에는 "/" 가 없다.**
  앱의 `ClickRules.commandToRun`(보안 S1)은 "/" 로 시작하지 않는 run_command 를 보내지 않고 입력창에 넣는다.
  1.21.5+ 형식(`click_event.command`)으로 오면 `ChatText` 가 읽을 때 "/" 를 붙이므로 열린다. 1.21.4 형식(`clickEvent.value`)으로 바뀌어 오면 앱에서는 **안 열릴 수 있다 → 시험으로 확인할 것.**
- **빠른 동작·일시 정지 화면(3번)**: 1.21.5 클라이언트에는 그 키가 없고, ViaBackwards 도 열어 주는 길이 없다 → 지금 앱에서는 **열 수 없다**.

## 제안 — 1단계 "간단하게"

1. **채팅의 다이얼로그 링크가 열리게**: 받은 run_command 가 정확히 `vv_` + UUID 모양이면 "/" 가 없어도 보낸다 (ViaBackwards 가 만든 것이다).
   ViaBackwards 가 모르는 번호면 서버로 `/vv_…` 명령이 나가지만, 모양을 UUID 로 묶어 두면 서버가 임의의 명령을 치게 할 수는 없다.
2. **[서버 메뉴] 버튼**: 그 서버가 `quick_actions`·`pause_screen_additions` 태그에 다이얼로그를 보냈을 때만 채팅 탭 위 줄에 보인다.
   누르면 엔진이 ViaBackwards 의 `RegistryAndTags`·`ServerLinks` 로 그 다이얼로그를 만들어(여럿이면 목록 다이얼로그) `DialogViewProvider.openDialog` 를 부른다.
   지금처럼 상자 메뉴로 열리므로 앱 화면은 버튼 하나만 늘어난다. 웹(클라우드)도 같은 버튼을 단다.
3. 시험: 1.21.6+ 시험 MC 서버 장면에 (가) 서버가 띄우는 다이얼로그 (나) 채팅의 다이얼로그 링크 (다) quick_actions 태그 다이얼로그를 넣는다. `harness` 로 셋 다 메뉴로 열리고 버튼이 서버에 닿는지 본다.

## 2단계 (나중) — 인게임처럼

- 다이얼로그: `DialogViewProvider` 를 앱 것으로 바꾸어 상자 흉내 대신 앱 창으로 그린다. 제목·글·버튼 모양, 입력칸(글·체크·슬라이더)을 넣고 입력값을 서버로 보낸다.
- 인벤토리 창으로 띄우는 메뉴(상자 GUI): 칸 격자에 아이템 그림을 넣는다.
  마인크래프트 원본 텍스처는 앱에 넣을 수 없다. 그래서 서버 리소스팩의 아이템 그림을 쓰거나, 없으면 직접 그린 대체 그림을 쓴다 → 따로 설계.

## 만든 것 (1단계, 2026-12-23)

- **시험으로 확인한 것 (바닐라 26.4.1 + 시험 데이터팩 `tools/test-server/dialog-pack/`, `harness dialog` 43개)**: 서버가 띄운 다이얼로그, 명령에 적은 다이얼로그, 아이템 본문·여러 조각 글,
  입력칸(글·체크·고르기·수)과 그 값을 넣는 `dynamic/run_command`, 그림(object) 글자, 버튼 40개(쪽 넘기기), 다른 다이얼로그를 여는 버튼, 1.21.9+ 아이템(구리 상자 → 상자로 보임)·꾸민 글(그림자 색·새 아이템 설명),
  태그 목록(`dialog_list` + `#minecraft:quick_actions`), 바닐라 `minecraft:quick_actions`·`minecraft:custom_options`(제목은 ViaBackwards 가 영어 글로 바꿔 둠) — **모두 메뉴 창으로 열리고 버튼이 서버에 닿는다.**
- **채팅의 다이얼로그 링크는 이미 열렸다**: 1.21.5→1.21.4 변환이 "/" 를 붙여 `/vv_<UUID>` 로 와서 `ClickRules` 가 보낸다 (위 걱정은 기우 — 고칠 것 없음, 시험에 넣음).
- **[서버 메뉴] 버튼**: 엔진 `via/ServerDialogs` — `RegistryAndTags` 의 `quick_actions`·`pause_screen_additions` 태그 다이얼로그(하나면 그것, 여럿이면 "서버 메뉴" 목록 다이얼로그)를 `DialogViewProvider.openDialog` 로 연다(이벤트 루프에서).
  있는지는 로그인·태그 패킷(1.21.4 `UPDATE_TAGS`) 때 다시 보고 `SessionStatus.serverMenu`(`Wire` 의 `serverMenu`) → 앱 채팅 화면 위 줄 [☰]·웹 서버 머리 줄 [☰] (접속 중이고 있을 때만).
  누른 뒤 5초 안·보던 메뉴 창을 서버가 닫은 뒤 1.5초 안에 새로 열린 메뉴는 자동 클릭 규칙이 있어도 창으로 바로 보여 준다(목록 → 고른 다이얼로그).
  클라우드: `RunHandle.openServerMenu`, 링크 소식 `serverMenu`(예전 접속용 서버는 모르는 소식을 무시 → `LINK_VERSION` 4 그대로), `POST servers/{id}/menu/open`(404 `not_found`, 409 `not_online`·`no_server_menu`·`not_sent`, 회원마다 분당 60번).
- **열지 못하면 채팅에 이유**: 버전 변환 오류가 ViaBackwards 의 다이얼로그 코드(`v1_21_6to1_21_5.data|provider|storage`)에서 났으면 `SafeViaCodec` 이 "서버가 보낸 창(다이얼로그)을 열지 못했습니다: <원인>" 을 채팅 안내 줄로(10초에 한 번, 300자) — `harness dialognote` 8 (CI).
- 다이얼로그 단추의 번역 키(`gui.ok`·`gui.yes`·`gui.no`·`gui.back` 등)를 `ChatText.Translations` 에 넣음.
- 웹 시험 `tools/test-server/cloud/web-dialog-test.js`(11, 폰 크기 포함).

## 도스온라인 서버 창 (3.9.6, 2026-12-23)

사용자가 내 PC 의 시험 클라우드로 도스온라인을 직접 보며 차례로 말한 것 (그대로):
- "자 일단 ./메뉴를 하면 서버 메뉴열림이 채팅에 엄청 올라오고, 메뉴는 열면 아무것도 안떠있어. 비어있다고 떠있고"
- "열리긴하는데 url같은거 연동되어있는건 창으로 바로 띄워지게 해야하는데 그것도 메뉴로 인식되는 현상이 있어."
- "버튼들만 버튼1, 버튼2 이런식으로 나와서 구별하기가 힘들어. 이거 해결할수 있는 방법은 없을까? 완전 인게임처럼 바꾼다거나.."
- "뭐 page 뭐시기 영어로 되어있는거 눌러서 교환하기 눌러야 교환하기 되더라. 배치도 엉망 징창이고.. 어떻게 해결할 방법이 없을까?" → 결정 "빠른 정리 + 인게임 설계"
- "명령어만 채팅에 한번 더 띄우고, 채팅칠때는 그냥 메세지만 나가는거 보이도록 해줄래?"

도스온라인의 창은 본문 글 하나에 그림 글자로 창 전체를 그리고, 누르는 곳은 본문 글 조각의 `click_event`(대부분 `custom`), 설명은 `hover_event` 다. 다이얼로그 단추는 거의 없다.

- **빈 창의 원인**: ViaBackwards 가 본문 글을 1.21.5 모양으로 바꿀 때 쓰는 변환(mcstructs)이 `custom`·`show_dialog` 누르기를 몰라 실패 → 상자가 빈 채로. 엔진이 SHOW_DIALOG 를 직접 받아(`AppDialogViewProvider` + `ServerDialogs.show`) 본문의 누르는 글 조각을 버튼으로 바꾼 뒤(`DialogClicks`) 연다.
- **같은 창을 다시 보냄**(약 0.45초마다): 제목이 같으면 그 창의 내용만 바꾸고 보던 쪽 그대로 — 채팅에 "서버 메뉴 열림" 이 쌓이지 않음.
- **버튼 이름**: 보이는 글 → 상품(show_item)이면 아이템 이름과 설명 → 설명 첫 줄 → "버튼 n". 설명은 버튼 아이템의 설명 줄로.
- **주소·복사 단추**: 모루 창 대신 앱·웹이 "링크 열기"·"복사" 확인 창을 띄운다(`onDialogAction` → 클라우드 SSE `dialogAction`).
- **배치**: 큰 상자(54칸)로 한 쪽에 45개, 쪽 넘기기는 "다음 쪽 ▶ (n/m)". 웹·앱은 서버 창이면 칸 번호·자동 클릭 추가를 빼고 창의 글을 맨 위에 글로. 앱은 누르면 바로.
- **보낸 채팅**: 일반 채팅은 "나: …" 줄을 남기지 않고 명령어만 (서버가 돌려준 줄과 두 번 보였다).
- 가격 같은 것은 본문 그림 글자 속에만 있어 버튼에는 안 나온다 — 2단계(인게임처럼 그리기)에서.

## 남은 것

- **2단계: 서버 창·메뉴를 인게임처럼 그리기** — 리소스팩 그림 글자로 창 전체를 게임과 같게 그리고 그림 위의 누르는 자리를 누르게(웹·앱). 며칠짜리라 설계 문서부터.
- 설정 단계(CONFIGURATION)에서 온 다이얼로그는 ViaBackwards 가 열지 않는다(행동 강령 등).
- 2단계(인게임처럼 — 앱 고유 창·아이템 그림)는 따로 설계.
