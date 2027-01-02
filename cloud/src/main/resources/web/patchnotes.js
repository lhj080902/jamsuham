// 패치노트의 글 (3.8.0) — 최신이 위. 버전(cloud/version.properties)을 올리면 여기에도 적는다: 맨 위가 지금 버전이 아니면 cloud.yml 이 릴리스하지 않는다 (notes-test.mjs).
// 이용자가 읽는 글이다 — 설정 파일·update.sh 같은 운영자용 이야기는 cloud-N 릴리스 글에만. 줄마다 [한국어, 영어]. add = 새로 생김, better = 좋아짐, fix = 고침,
// how = 쓰는 법 [{ t: 제목, steps: 차례대로 할 일 }] (3.11.1)
export const NOTES = [
  {
    v: '3.16.1', d: '2027-01-02',
    fix: [
      ["인터넷이 잠깐 끊겼다 돌아온 뒤 새로고침할 때까지 화면이 멈춰 있기도 하던 것을 고쳤습니다. 이제 저절로 다시 연결됩니다", "After a brief connection loss, the page no longer stays frozen until you reload. It now reconnects by itself"],
      ["클라우드 서버를 업데이트한 뒤 이어서 접속하기를 기다리는 잠수가 '꺼짐'으로 보이던 것을 고쳤습니다. 몇 초 뒤에 이어서 접속하는지 나옵니다", "After the cloud server is updated, AFK waiting to resume no longer shows as Off. You can see how many seconds are left until it reconnects"],
      ["마인크래프트 모드 1.0.2: 잠수 중인 서버에 게임으로 들어갔다 금방 나올 때 그사이 인터넷이 끊겼으면 잠수가 돌아오지 않기도 하던 것을 고쳤습니다. 계정 → '게임·앱 연결'의 [모드 받기]로 새 파일을 받아 바꿔 넣어 주세요", "Minecraft mod 1.0.2: AFK now also comes back if your internet dropped while you briefly joined the server with the game. Press [Get the mod] under Account → 'Link the game or app' and replace the file"],
    ],
    how: [
      { t: ["서버 창을 게임 화면으로 쓰기", "Use server windows as in the game"], steps: [
        ["채팅칸에 /메뉴 처럼 창을 여는 명령어를 치거나 NPC를 누르면 창이 바로 뜹니다. 서버가 스스로 띄운 창은 위에 나오는 [열기]를 누릅니다", "Type a command that opens a window, such as /menu, or press an NPC, and the window pops up right away. If the server opens one by itself, press [Open] at the top"],
        ["게임에서처럼 그림 속의 단추를 누릅니다. 설명은 컴퓨터에서는 마우스를 올리면, 폰에서는 길게 누르면 나옵니다", "Press the buttons in the picture just like in the game. For details, hover with the mouse, or touch and hold on a phone"],
        ["폰에서는 작은 단추를 누르면 그 자리가 먼저 커집니다. 커진 뒤 한 번 더 누릅니다. 두 손가락으로도 키울 수 있고, [전체 보기]를 누르면 돌아옵니다. 폰을 옆으로 돌리면 더 크게 보입니다", "On a phone, tapping a small button first zooms in on it; tap it again to press. You can also pinch to zoom, and [Show all] zooms back out. Turn the phone sideways for a larger view"],
        ["전처럼 글자 버튼으로 보려면 [목록으로]를 누릅니다. 다음에도 그대로이고, [그림으로]를 누르면 다시 그림으로 나옵니다", "Prefer the old text buttons? Press [List]. It stays that way until you press [Picture]"],
      ] },
      { t: ["폰으로 귓말 알림 받기", "Get whisper alerts on your phone"], steps: [
        ["폰의 잠수크래프트 앱을 2.13.0 이상으로 업데이트하고, 아직이면 이 사이트와 연결합니다 (아래 '폰 앱 연결하기')", "Update the Jamsucraft app on your phone to 2.13.0 or later and link it with this site if you haven't yet (see 'Link the phone app' below)"],
        ["앱의 설정 → 알림에서 [귓말 알림]이 켜져 있는지 보고 [시험 알림 보내기]를 눌러 봅니다", "In the app, check that [Whisper alerts] is on under Settings → Notifications and press [Send a test alert]"],
        ["앱을 닫아 두어도 알림이 옵니다. 클라우드 잠수에 들어가 있는 폰이 있으면 그 폰에만 옵니다", "Alerts arrive even with the app closed. If a phone has joined the cloud AFK, only that phone is alerted"],
      ] },
      { t: ["NPC 누르기", "Click an NPC"], steps: [
        ["지도의 주황 네모가 NPC입니다. 그쪽으로 3칸 안까지 걸어갑니다", "The orange squares on the map are NPCs. Walk to within 3 blocks of one"],
        ["단추가 [NPC 누르기]로 바뀌고, 누를 NPC에는 테두리가 하나 더 생깁니다. 다른 것이 잡히면 원하는 쪽으로 살짝 움직여 방향을 바꿉니다", "The button turns into [Use NPC] and the NPC it will click gets an extra border. If it picks something else, move slightly towards the one you want to face it"],
        ["단추나 F 키를 누릅니다. NPC가 메뉴를 열면 창으로 나옵니다", "Press the button or the F key. If the NPC opens a menu, it pops up as a window"],
      ] },
      { t: ["마인크래프트에 모드 넣기", "Install the mod"], steps: [
        ["계정 → '게임·앱 연결'의 [모드 받기]를 누르고(로그인 화면·이용권 화면에도 있습니다) 마인크래프트 버전을 골라 파일을 받습니다 (1.20.1 · 1.21.4 · 26.3 · 26.4 · 26.4.1)", "Press [Get the mod] under Account → 'Link the game or app' (it is on the sign-in and licence screens too), choose your Minecraft version and download the file (1.20.1 · 1.21.4 · 26.3 · 26.4 · 26.4.1)"],
        ["같은 버전의 Fabric Loader를 설치하고 Fabric API도 받습니다. 두 주소는 [모드 받기] 창에 있습니다", "Install Fabric Loader for the same version and download Fabric API too. Both links are in the [Get the mod] window"],
        ["받은 모드 파일과 Fabric API 파일을 마인크래프트 폴더 안의 mods 폴더에 넣습니다", "Put the mod file and the Fabric API file in the mods folder inside your Minecraft folder"],
        ["Fabric으로 게임을 켭니다. 멀티플레이 화면 오른쪽 위에 [잠수크래프트] 단추가 보이면 된 것입니다", "Start the game with Fabric. If you see the [Jamsucraft] button at the top right of the Multiplayer screen, it worked"],
      ] },
      { t: ["게임 연결하기 (한 번만)", "Link the game (once)"], steps: [
        ["이 사이트에서 계정 → '게임·앱 연결' → [연결 코드 만들기]를 누릅니다. 연결한 폰 앱의 설정 → '웹·게임 연결'에서도 만들 수 있습니다. 코드는 5분 안에 한 번만 쓸 수 있습니다", "On this site, open Account → 'Link the game or app' → [Create a link code]. You can also create it in a linked phone app under Settings → 'Link the web and game'. A code works once, within 5 minutes"],
        ["게임의 멀티플레이 화면에서 [잠수크래프트] 단추를 누르고, 코드를 적은 뒤 [연결]을 누릅니다", "In the game, press [Jamsucraft] on the Multiplayer screen, enter the code and press [Link]"],
        ["게임에서 쓰는 마인크래프트 계정이 이 사이트에도 연결돼 있어야 합니다 (계정 → [계정 추가])", "The Minecraft account you play with must be linked on this site too (Account → [Add account])"],
      ] },
      { t: ["게임에서 쓰기", "Use it in the game"], steps: [
        ["잠수 중인 서버에 평소처럼 들어가면 잠수가 저절로 비켜 줍니다. 서버에서 나오면 10초쯤 뒤에 잠수가 다시 켜집니다", "Join a server you are AFK on as usual and AFK steps aside by itself. About 10 seconds after you leave, AFK turns back on"],
        ["멀티플레이 화면이나 ESC 화면의 [잠수크래프트] → '내 잠수'에서 서버마다 [시작]·[끊기]를 누릅니다", "Open [Jamsucraft] on the Multiplayer or ESC screen → 'My AFK' to press [Start] or [Disconnect] for each server"],
        ["플레이하던 서버에서 바로 잠수하려면 ESC → [잠수크래프트] → [게임 나가고 잠수]를 누릅니다. 목록에 없는 서버는 [+ 지금 서버 추가]로 먼저 넣습니다", "To go AFK on the server you are playing on, press ESC → [Jamsucraft] → [Leave and AFK]. If it is not in your list, add it first with [+ Add this server]"],
        ["나온 뒤에 잠수가 다시 켜지지 않게 하려면 '계정'에서 '이어받은 서버에서 나오면 잠수 다시 켜기'를 끕니다", "If you don't want AFK to come back when you leave, turn off 'Turn AFK back on when I leave' under 'Account'"],
      ] },
      { t: ["폰 앱 연결하기 (한 번만)", "Link the phone app (once)"], steps: [
        ["잠수크래프트 앱을 2.10.0 이상으로 업데이트합니다", "Update the Jamsucraft app to 2.10.0 or later"],
        ["이 사이트에서 [연결 코드 만들기]를 누르고, 앱의 설정 → '웹·게임 연결'에 코드를 적은 뒤 [연결]을 누릅니다", "Press [Create a link code] on this site, then enter the code in the app under Settings → 'Link the web and game' and press [Link]"],
        ["같은 서버의 설정이 서로 다르면 어느 쪽 것을 쓸지, 폰에만 있는 서버를 웹에도 넣을지 앱이 물어봅니다", "If a server has different settings on each side, the app asks which ones to use, and whether to add servers that are only on the phone"],
      ] },
      { t: ["폰 앱에서 쓰기", "Use it in the phone app"], steps: [
        ["서버 목록·웨이포인트·차단 목록을 웹과 앱이 함께 씁니다. 어느 쪽에서 고쳐도 같이 바뀝니다", "The web and the app share your server list, waypoints and block list. Change them on either side and both follow"],
        ["앱의 서버 설정에서 '클라우드에서 잠수'를 켜고 [시작]을 누르면 클라우드에서 잠수합니다. 폰을 꺼도 이어집니다. 끄면 폰으로 잠수합니다", "Turn on 'AFK in the cloud' in the app's server settings and press [Start] to AFK in the cloud — it keeps going with your phone off. Turn it off to AFK from the phone"],
        ["폰을 여러 대 연결했으면 폰마다 [들어가기]·[나가기]를 따로 누릅니다. 한 폰이 나가도 다른 폰이 들어와 있으면 잠수는 계속되고, 마지막 폰이 나가면 꺼집니다", "With several phones linked, press [Join] and [Leave] on each phone separately. AFK keeps going while another phone is in and turns off when the last phone leaves"],
        ["다른 곳에서 이미 잠수 중이면 끊고 시작할지 물어봅니다. 묻지 않게 하려면 ⚙ 설정에서 바꿉니다", "If AFK is already running somewhere else, you're asked before it is taken over. You can turn the question off in ⚙ Settings"],
      ] },
    ],
  },
  {
    v: '3.16.0', d: '2027-01-02',
    add: [
      ["서버가 띄우는 창(상점·메뉴)을 게임 화면 그대로 보고 누를 수 있습니다. 1.21.6 이상 서버의 새 방식 창이 그림으로 나옵니다", "Windows the server opens (shops, menus) now look just like in the game, and you can press them. This covers the new-style windows of servers on 1.21.6 or later"],
      ["글을 쓰는 칸이 있는 창처럼 그림으로 그릴 수 없는 창은 전처럼 버튼 목록으로 나오고, 까닭을 한 줄로 알려 드립니다", "Windows that can't be drawn, such as ones with text fields, still open as a button list with a short reason"],
    ],
    better: [
      ["누르려는 순간 창이 바뀌어도 보고 누른 것이 눌립니다. 그것이 없어졌으면 누르지 않고 알려 드립니다", "If the window changes just as you press, what you saw is still what gets pressed. If it is gone, nothing is pressed and you are told"],
    ],
    fix: [
      ["서버 창이 열린 채 다른 월드나 서버로 옮겨지면 그 뒤로 서버 창이 뜨지 않던 것을 고쳤습니다", "After moving to another world or server with a server window open, later windows no longer fail to appear"],
      ["서버 창 위에 열린 상자나 거래 창을 닫으면 뒤에 있던 창의 단추가 눌리던 것을 고쳤습니다", "Closing a chest or trade that opened over a server window no longer presses a button in the window behind it"],
      ["버튼 목록으로 나오는 창의 글에서 줄바꿈이 사라지던 것을 고쳤습니다", "Line breaks no longer disappear from the text of windows shown as a button list"],
    ],
  },
  {
    v: '3.15.0', d: '2027-01-02',
    add: [
      ["잠수크래프트 앱: 잠수 중에 귓말이 오면 폰에 알림이 옵니다. 이 사이트에서 켠 클라우드 잠수도 됩니다 (앱 2.13.0 이상, 앱의 설정 → 알림에서 켜고 끕니다)", "Jamsucraft app: your phone alerts you when someone whispers to you while you are AFK, including cloud AFK started on this site (app 2.13.0 or later; turn it on or off in the app under Settings → Notifications)"],
      ["잠수크래프트 앱: 클라우드 잠수 중에 죽었을 때도 폰에 알림이 옵니다", "Jamsucraft app: you also get a phone alert when you die during cloud AFK"],
    ],
    better: [
      ["[건의·문의]를 오른쪽 위로 옮기고 잘 보이는 단추로 바꿨습니다. 폰에서는 [문의]로 보입니다", "[Feedback] is now a proper button at the top right of the page. On a phone it reads [Help]"],
    ],
    fix: [
      ["서버에 따라 귓말이 여느 채팅과 똑같이 보이던 것을 고쳤습니다. 이제 \"○○에게서 받은 귓속말\"로 나옵니다", "On some servers whispers looked just like normal chat; they now read \"… whispers to you\""],
    ],
  },
  {
    v: '3.14.0', d: '2027-01-02',
    add: [
      ["지도에 NPC가 보입니다 — 주황 네모와 이름으로 나옵니다. 다른 플레이어처럼 내 발 높이에서 위아래 5칸 안에 있는 것만 보이고, 서버가 NPC를 만든 방식에 따라 안 보이는 것도 있을 수 있습니다", "NPCs now show on the map as orange squares with their names. Like other players, only those within 5 blocks above or below you are shown, and some may not appear depending on how the server made them"],
      ["문 단추로 NPC도 누를 수 있습니다 — 3칸 안에서 NPC 쪽을 보고 있으면 단추가 [NPC 누르기]로, 문 쪽을 보고 있으면 [문 열기]로 바뀝니다. 키보드는 둘 다 F입니다", "The door button can now click NPCs too — within 3 blocks it turns into [Use NPC] when you face an NPC and [Open door] when you face a door. On a keyboard, both are F"],
      ["NPC를 눌러서 열린 서버 메뉴는 창으로 바로 보입니다", "A server menu opened by clicking an NPC pops up right away"],
    ],
    fix: [
      ["서버에 들어간 뒤 한두 걸음 걷고 나서 처음 자리에서 조금 어긋나던 것을 고쳤습니다", "After joining a server and taking a step or two, your character now ends up exactly where it started"],
    ],
  },
  {
    v: '3.13.0', d: '2027-01-02',
    add: [
      ["건의·문의가 생겼습니다 — 화면 맨 아래의 [건의·문의]나 계정 창에서 버그, 건의, 궁금한 것, 이용권·입금 이야기를 사진과 함께 보낼 수 있습니다. 이용권이 없어도 됩니다", "Feedback is here — from [Feedback] at the bottom of the page or in the Account window, send bugs, suggestions, questions and licence or payment matters, with photos if you like. You don't need a licence"],
      ["보낸 것의 처리 상태(접수됨·처리중·처리완료·기각)와 답을 같은 화면에서 볼 수 있습니다. 새 답이 오면 위 줄의 [계정]에 점이 켜집니다", "See the status (received, in progress, done or declined) and the replies on the same screen. When a new reply arrives, a dot appears on [Account] at the top"],
    ],
    fix: [
      ["아이폰에서 창을 아래로 내린 채 그 안의 단추로 다른 창을 열면, 새 창이 중간부터 보이기도 하던 것을 고쳤습니다", "On iPhone, a window opened from a button inside another window that you had scrolled down no longer starts partway down"],
    ],
  },
  {
    v: '3.12.1', d: '2026-12-29',
    better: [
      ["웹 화면 맨 위에 이용권이 며칠 남았는지 바로 보입니다 (예전에는 끝나는 날짜). 끝나기 7일 전부터는 색이 바뀌고, 누르면 끝나는 날짜와 시각이 나옵니다", "The top of the web page now shows how many days are left on your licence (it used to show the end date). The colour changes for the last 7 days, and pressing it shows the exact end date and time"],
    ],
    fix: [
      ["컴퓨터가 잠들었거나 인터넷이 끊긴 사이 이용 기간이 늘거나 끝나면, 웹을 새로고침하기 전까지 예전 이용권이 보이던 것을 고쳤습니다", "If your licence was extended or ended while your computer was asleep or offline, the web page no longer keeps showing the old licence until you reload"],
    ],
  },
  {
    v: '3.12.0', d: '2026-12-25',
    better: [
      ["잠수크래프트 앱을 폰 여러 대에 연결했으면, 이제 폰마다 따로 클라우드 잠수에 들어가고 나갑니다. 한 폰이 앱에서 나가도 다른 폰은 끊기지 않고 잠수가 계속됩니다 (앱 2.11.0부터). 웹 화면은 예전과 같습니다", "With the Jamsucraft app linked on several phones, each phone now joins and leaves cloud AFK on its own. When one phone leaves in the app, the others stay in and AFK keeps going (app 2.11.0 and later). The web works as before"],
      ["앱 2.11.0부터는 웹이나 게임에서 켠 잠수에 앱이 저절로 들어가지 않습니다. 앱의 목록에 '클라우드에서 잠수 중'으로 보이고, [들어가기]를 누르면 들어갑니다. 웹의 [끊기]는 지금처럼 잠수를 끕니다", "From app 2.11.0, the app no longer enters AFK started on the web or in the game by itself. Its list shows 'AFK in the cloud' and you press [Join] to enter. [Disconnect] on the web still turns AFK off"],
    ],
  },
  {
    v: '3.11.2', d: '2026-12-24',
    add: [
      ["Google Play에서 받은 앱도 연결할 수 있습니다 (2.10.0부터) — 이제 웹·앱·게임 어디서나 서로의 잠수를 보고 이어받습니다", "The Google Play app can be linked too (2.10.0 and later) — the web, the app and the game can now all see and take over each other's AFK"],
      ["연결한 앱에서도 게임 연결 코드를 만들 수 있습니다 — 앱의 설정 → '웹·게임 연결' → [게임 연결 코드 만들기]", "You can create the game's link code in a linked app too — in the app, Settings → 'Link the web and game' → [Create a game link code]"],
    ],
    better: [
      ["처음 로그인할 때 나이를 고르던 동의 창을 한 문장과 단추 하나로 줄였습니다", "The consent window on your first sign-in is now one sentence and one button instead of a list of ages"],
      ["폰이 하고 있는 잠수는 게임에서 '폰에서 잠수 중'으로 보입니다 (모드 1.0.1)", "AFK running on your phone now shows as 'AFK on your phone' in the game (mod 1.0.1)"],
    ],
  },
  {
    v: '3.11.1', d: '2026-12-24',
    add: [
      ["마인크래프트 모드를 로그인하지 않아도, 이용권이 없어도 받을 수 있습니다 — 로그인 화면과 이용권 화면에도 [모드 받기]가 생겼습니다", "You can download the Minecraft mod without signing in and without a licence — the sign-in screen and the licence screen now have a button for it"],
    ],
    better: [
      ["클라우드 잠수는 당분간 도스온라인(dose.kr)에서만 됩니다 — 같은 IP로 여러 명이 들어가는 것을 허락받은 서버만 열어 두었습니다. 다른 서버는 잠수크래프트 앱으로 폰에서 잠수해 주세요", "For now, cloud AFK works only on dose.kr — only servers that allow several players from one IP are open. For other servers, AFK from your phone with the Jamsucraft app"],
    ],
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
