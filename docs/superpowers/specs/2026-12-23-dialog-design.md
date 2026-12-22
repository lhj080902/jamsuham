# 서버 다이얼로그(대화창) 열기 (설계 초안, 2026-12-23 — 승인 전)

다음 패치에 넣을 것. 이 문서는 조사 결과와 제안까지만이다. 사용자가 정하기 전에는 만들지 않는다.

## User spec (exact quote)

> ㅊ추가로 다음패치는 미리 말해두지만 다이얼로그라고 이번에 새로 생긴 창인데, 그것도 열 수 있게 만들어야함. 일단 간단하게 만들어만 두고, 나중에는 아에 인게임처럼 그래픽이랑 그런거 다 보이게 하고, 인벤창으로 띄우는 메뉴 방식도 마찬가지로 진행할 예정임.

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

## Unresolved (사용자에게 물을 것)

- 도스온라인에서 그 다이얼로그는 어떻게 열리나: 키(빠른 동작) / ESC 화면의 버튼 / 채팅 링크 / 서버가 스스로 띄움.
- 웹(클라우드)에도 같은 단계로 넣을지.
- 1단계를 상자 흉내 그대로 둘지, 처음부터 앱 고유 창(2단계의 바탕)으로 만들지.
