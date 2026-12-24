// 패치노트의 글 (3.8.0) — 최신이 위. 버전(cloud/version.properties)을 올리면 여기에도 적는다: 맨 위가 지금 버전이 아니면 cloud.yml 이 릴리스하지 않는다 (notes-test.mjs).
// 이용자가 읽는 글이다 — 설정 파일·update.sh 같은 운영자용 이야기는 cloud-N 릴리스 글에만. 줄마다 [한국어, 영어]. add = 새로 생김, better = 좋아짐, fix = 고침
export const NOTES = [
  {
    v: '3.11.1', d: '2026-12-24',
    fix: [
      ['여러 버전을 받는 서버에서 서버 버전이 늘 1.21.4로 잡혀 들어가지 못하던 것 — 서버가 받는 버전으로 저절로 바꿔 들어갑니다. 서버 설정의 버전 칸은 비워 두면 됩니다', 'Servers that accept several versions were always detected as 1.21.4 and could refuse you — AFK now switches to a version the server accepts. Just leave the version field in the server settings empty'],
    ],
  },
  {
    v: '3.11.0', d: '2026-12-24',
    add: [
      ["잠수크래프트 앱(2.9.0부터)도 연결할 수 있습니다 — 계정 창의 '게임·앱 연결'에서 만든 코드를 앱의 설정 → '웹과 연결'에 적으면 서버 목록·웨이포인트·차단 목록을 웹과 앱이 함께 쓰고, 앱에서 클라우드 잠수를 켜고 끌 수 있습니다", "The Jamsucraft app (2.9.0 and later) can be linked too — create a code under 'Link the game or app' in the Account window and enter it in the app under Settings → 'Link with the web'. The web and the app then share your server list, waypoints and block list, and you can start and stop cloud AFK from the app"],
      ['연결한 폰에서 잠수 중인 서버가 목록에 표시됩니다. 웹에서 그 잠수를 끊거나, [시작] 을 눌러 클라우드에서 이어받을 수 있습니다', 'Servers your linked phone is AFK on are marked in the list. You can stop that AFK from the web, or press [Start] to take over in the cloud'],
      ['폰에서 잠수 중인 서버에 모드를 넣은 게임으로 들어가면 폰이 비켜 주고, 게임이 끝나면 다시 잠수합니다', 'Join a server your phone is AFK on with the modded game and the phone steps aside, then goes AFK again when you stop playing'],
    ],
  },
  {
    v: '3.10.0', d: '2026-12-24',
    add: [
      ["마인크래프트 모드가 나왔습니다 — 게임 안에서 잠수를 시작하고 끊고, 지금 어디에 잠수 중인지 볼 수 있습니다. 계정 창의 '게임·앱 연결'에서 받아 코드로 한 번만 연결하면 됩니다 (Fabric, 마인크래프트 1.20.1 · 1.21.4 · 26.3 · 26.4 · 26.4.1)", "The Minecraft mod is here — start and stop AFK from inside the game and see where you are AFK. Get it under 'Link the game or app' in the Account window and link it once with a code (Fabric, for Minecraft 1.20.1, 1.21.4, 26.3, 26.4 and 26.4.1)"],
      ['모드를 넣은 게임으로 잠수 중인 서버에 들어가면 잠수가 저절로 비켜 줍니다 — 먼저 끊지 않아도 됩니다', 'Join a server you are AFK on with the modded game and AFK steps aside by itself — no need to disconnect it first'],
      ['게임에서 플레이 중인 서버가 목록에 표시되고, 웹에서 그 서버의 잠수를 시작하면 게임을 끊고 이어받습니다. 묻지 않고 바로 이어받게 하려면 ⚙ 설정에서 켜 주세요', 'The server you are playing on is marked in the list, and starting AFK there on the web takes over from the game. Turn on the option in ⚙ Settings to do it without being asked'],
    ],
  },
  {
    v: '3.9.6', d: '2026-12-23',
    better: [
      ['서버 창(다이얼로그)을 그림으로 그리는 서버에서도 창 안의 누를 수 있는 것들이 이름과 설명이 붙은 버튼으로 나옵니다 — 상점의 상품은 상품 이름과 설명으로', 'On servers that draw their windows (dialogs) with pictures, the things you can press now show up as buttons with names and descriptions — shop items with their item names and descriptions'],
      ['서버 창이 한 화면에 더 많이 나와 쪽을 넘기지 않아도 됩니다. 넘겨야 할 때는 몇째 쪽인지 우리말로 보여 드립니다', 'Server windows fit more on one screen, so you rarely need to turn pages — and when you do, the page button tells you which page you are on'],
      ['서버 창의 주소 단추는 링크를 열지 묻는 창으로, 복사 단추는 복사 창으로 열립니다', 'Link buttons in server windows now ask before opening the link, and copy buttons open a copy window'],
      ["일반 채팅을 보내면 '나: …' 줄을 따로 남기지 않습니다 — 서버가 보여 주는 줄로 한 번만 보입니다. 명령어는 그대로 남습니다", "Plain chat messages you send no longer get an extra 'Me: …' line — they show up once, as the server shows them. Commands are still shown"],
    ],
    fix: [
      ['일부 서버에서 서버 창이 빈 메뉴로 열리던 것', 'Server windows opening as an empty menu on some servers'],
      ["서버가 같은 창을 다시 보낼 때마다 '서버 메뉴 열림'이 채팅에 쌓이고 보던 쪽이 처음으로 돌아가던 것", "'Server menu opened' piling up in chat and the page jumping back to the start every time the server re-sent the same window"],
      ['서버 창의 둘째 쪽 첫 단추를 누르면 닫기 단추까지 같이 눌리던 것', 'Pressing the first button on the second page of a server window also pressed its close button'],
      ["서버의 답을 기다리는 창에서 '뒤로'가 한참 동안 눌리지 않던 것", "The 'Back' button on the waiting-for-the-server screen staying unusable for a long time"],
    ],
  },
  {
    v: '3.9.5', d: '2026-12-23',
    add: [
      ['1.21.6 이상 서버의 서버 메뉴(게임에서 빠른 동작 키나 ESC 화면으로 여는 창)를 서버 화면 위의 ☰ 단추로 엽니다 — 서버가 메뉴를 보냈을 때만 보입니다', 'On 1.21.6+ servers, the ☰ button at the top of the server view opens the server menu (the window you open with the Quick Actions key or from the ESC screen in the game) — it only shows when the server has one'],
    ],
    better: [
      ['서버가 보낸 창(다이얼로그)을 열지 못하면 그 이유를 채팅에 알려 드립니다', "If a window (dialog) from the server can't be opened, chat now tells you why"],
      ['서버가 보낸 창(다이얼로그)의 확인·예·아니요 같은 단추 글이 우리말로 나옵니다', 'Buttons such as OK, Yes and No in server windows (dialogs) now follow your language'],
    ],
  },
  {
    v: '3.9.4', d: '2026-12-23',
    fix: [
      ['칭호 앞 그림과 칭호 사이에 남던 빈칸을 마저 고쳤습니다 — 채팅에 보이지 않는 장착 칭호가 그 자리를 차지하고 있었습니다', 'Fixed the gap that was still left between the title icon and the title — an equipped title that chat does not show was taking up that space'],
    ],
  },
  {
    v: '3.9.3', d: '2026-12-23',
    fix: [
      ['일부 서버에서 칭호 앞 그림과 칭호 사이가 크게 벌어져 보이던 것', 'A large gap between the title icon and the title on some servers'],
    ],
    better: [
      ["채팅 줄의 '그림 글자 정보'가 줄 끝까지 나오고 줄 데이터도 함께 복사됩니다 — 칭호 그림이 이상하게 보이면 복사해서 문의에 붙여 주세요", "'Glyph info' on a chat line now covers the whole line and copies its line data too — if a title icon looks wrong, paste it into your report"],
    ],
  },
  {
    v: '3.9.2', d: '2026-12-23',
    fix: [
      ['일부 서버에서 칭호 앞 그림이 검은 막대로 깨져 보이던 것 — 점을 하나씩 찍어 만든 그림도 게임처럼 한 장으로 그립니다', 'Title icons on some servers showing up as broken black bars — pictures built dot by dot are now drawn as one picture, like in the game'],
    ],
  },
  {
    v: '3.9.1', d: '2026-12-22',
    add: [
      ['26.4·26.4.1 서버에 들어갈 수 있습니다', 'You can now join 26.4 and 26.4.1 servers'],
    ],
    fix: [
      ['마이크로소프트 로그인이 "잠시 뒤 다시 시도해 주세요" 로 실패하던 것', 'Microsoft sign-in failing with "please try again later"'],
    ],
  },
  {
    v: '3.9.0', d: '2026-12-17',
    add: [
      ['사이트를 다시 열면 보던 서버가 바로 열립니다 (폰은 새로고침했을 때)', 'Opening the site again takes you straight to the server you were on (on phones, after a refresh)'],
      ['채팅을 위로 올려 읽다가 ▼ 단추로 맨 아래로 돌아옵니다. 그동안 온 새 채팅 수도 보입니다', 'While you read older chat, a ▼ button takes you back down and shows how many new lines came in'],
    ],
    better: [
      ['폰에서 뒤로 가기를 누르면 사이트를 나가지 않고 열린 창과 보던 화면부터 닫습니다', 'Back on a phone closes the open window or screen first instead of leaving the site'],
      ['인벤토리와 접속자가 한 줄씩 보이고, 누르면 단추가 펼쳐집니다', 'Inventory items and players take one line each, and pressing one shows its buttons'],
      ['서버 목록에 지금 상태가 먼저 보입니다', "The server list shows each server's status first"],
      ['시작과 끊기를 누르면 바로 화면에 나타납니다', 'Start and Stop show up the moment you press them'],
      ['긴 창에서도 아래쪽 단추가 늘 보입니다', 'The buttons of a long window always stay in view'],
      ['창과 탭이 부드럽게 나타납니다. ⚙ 설정의 화면 움직임에서 끌 수 있습니다', 'Windows and tabs ease in. You can turn this off under Motion in ⚙ Settings'],
    ],
    fix: [
      ['알림 글이 채팅 입력칸과 단추를 가리던 것', 'Notices covering the chat box and buttons'],
      ['아이폰에서 창이 맨 위가 아니라 중간부터 열리던 것', 'On iPhone, windows sometimes opening partway down instead of at the top'],
    ],
  },
  {
    v: '3.8.0', d: '2026-12-13',
    add: [
      ["서버가 로비로 옮겨도 잠수 자리로 돌아갑니다. 서버 설정의 '접속 후 자동 실행'에 적은 / 명령어를 다시 보내고, 잠수 서버가 꺼져 있으면 켜질 때까지 다시 해 봅니다", "If the server moves you to the lobby, you go back to your AFK spot. The / commands in 'Run after joining' are sent again, and it keeps trying while the AFK server is down"],
      ['패치노트: 위쪽 📜 단추에서 바뀐 것을 볼 수 있습니다. 새 버전이 되면 한 번만 창으로 알려 드립니다', 'Patch notes: the 📜 button at the top shows what changed. After an update, they open once by themselves'],
    ],
    fix: [
      ['폰에서 채팅을 칠 때 화면이 커지던 것', 'The page zooming in while you type chat on a phone'],
      ['밝은 화면에서 흰 이름과 칭호가 안 보이던 것', 'White names and titles being invisible on light screens'],
      ['1.20.1 이하 서버에서 다른 서버로 옮겨질 때 멈추고 끊기던 것', 'Freezing and disconnecting when moved to another server on 1.20.1 or older'],
    ],
  },
  {
    v: '3.7.0', d: '2026-12-12',
    better: [
      ['누르는 즉시 걷고, 지도가 부드럽게 따라옵니다', 'You walk the moment you press, and the map follows smoothly'],
      ['다른 플레이어가 지도에서 부드럽게 움직입니다', 'Other players move smoothly on the map'],
    ],
    fix: [
      ['지도의 화살표가 보고 있는 방향과 다르던 것', 'The map arrow not matching the way you face'],
      ['채팅 글자 대부분에 밑줄이 그어지던 것 (이제 인터넷 주소에만)', 'Most chat text being underlined (now only web links are)'],
      ['서버 전용 글꼴의 얇은 획이 잘 안 보이던 것', "Thin strokes of the server's own fonts being hard to see"],
    ],
  },
  {
    v: '3.6.4', d: '2026-12-09',
    fix: [['다른 회원들이 잠수 중인 서버에 자리가 없다며 못 들어가던 것', 'Being told there was no room on a server where other members were AFK']],
  },
  {
    v: '3.6.3', d: '2026-12-09',
    better: [
      ['가로로 든 태블릿에서 지도가 훨씬 크게 보입니다', 'A much bigger map on tablets held sideways'],
      ['서버 이름 줄이 낮아져 채팅이 더 많이 보입니다', 'A slimmer server header leaves more room for chat'],
    ],
  },
  {
    v: '3.6.2', d: '2026-12-09',
    better: [
      ['넓은 화면에서는 접속자·인벤토리가 따로 한 칸이 되고, 칸 사이를 끌어 크기를 바꿀 수 있습니다', 'On wide screens, players and inventory get their own column, and you can drag between columns to resize them'],
      ['폰과 태블릿의 위쪽 줄이 낮아져 화면을 더 넓게 씁니다', 'A slimmer top bar on phones and tablets'],
    ],
  },
  {
    v: '3.6.0', d: '2026-12-09',
    add: [
      ['지도: 둘레의 땅과 다른 플레이어가 보이고, 웨이포인트를 찍어 둘 수 있습니다', 'Map: see the ground and players around you, and save waypoints'],
      ['서버 리소스팩의 칭호와 아이콘이 채팅에 그림으로 보입니다', "Titles and icons from the server's resource pack show up in chat"],
      ['채팅 기록 저장, 사용자 차단과 신고, 누를 수 있는 채팅', 'Saved chat logs, blocking and reporting players, clickable chat'],
      ['설정: 디자인 세 가지, 밝게·어둡게, 한국어·영어, 글자 크기', 'Settings: three designs, light and dark, Korean and English, text size'],
    ],
    better: [['컴퓨터에서는 서버 목록·채팅·지도가 한 화면에 나옵니다', 'On a computer, the server list, chat and map share one screen']],
  },
  {
    v: '3.1.0', d: '2026-12-08',
    add: [
      ['웅크리기, 문 열고 닫기, 아이템 사용과 버리기, 버리기 잠금', 'Sneaking, opening and closing doors, using and dropping items, drop lock'],
      ['키보드 조작: WASD 이동, Space 점프, Shift 웅크리기, F 문', 'Keyboard controls: WASD to move, Space to jump, Shift to sneak, F for doors'],
    ],
  },
  {
    v: '3.0.1', d: '2026-12-08',
    add: [['채팅 자동완성: 치는 동안 /명령어와 접속자 이름을 추천합니다 (Tab 으로 완성)', 'Chat autocomplete: suggests /commands and player names as you type (Tab to complete)']],
  },
  {
    v: '3.0.0', d: '2026-12-08',
    add: [['잠수크래프트 웹을 열었습니다. 브라우저를 꺼도 잠수가 이어지고, 어디서나 채팅을 보고 보낼 수 있습니다', 'Jamsucraft on the web is open. AFK continues with the browser closed, and you can read and send chat from anywhere']],
  },
];

/** 버전 견주기: a 가 새것이면 양수, 같으면 0 */
export function compareVersions(a, b) {
  const x = a.split('.').map(Number), y = b.split('.').map(Number);
  return x[0] - y[0] || x[1] - y[1] || x[2] - y[2];
}

/**
 * 새 버전이 되고 처음 열었을 때 팝업에 띄울 글: 마지막으로 본 [seen] 뒤에 나온 것.
 * 본 적이 없으면 맨 위 하나만 — 그 버전이 나온 날(한국 시각) 뒤에 가입한 사람([joinedAt])은 바뀐 것이 없으므로 아무것도
 */
export function unseen(notes, seen, joinedAt) {
  if (seen) return notes.filter((n) => compareVersions(n.v, seen) > 0);
  return notes.slice(0, 1).filter((n) => !(joinedAt >= Date.parse(n.d + 'T00:00:00+09:00')));
}
