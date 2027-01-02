# 바뀐 점

`mod/version.properties` 의 버전과 같은 `## <버전>` 아래의 글이 그대로 릴리스 글이 된다 (`.github/workflows/jamsu-mod.yml`). 이용자가 읽는 글이다.

## 1.0.2

- 잠수 중인 서버에 들어갔다 금방 나올 때, 그사이 인터넷이 끊겼으면 잠수가 돌아오지 않기도 하던 것을 고쳤습니다. 폰으로 하던 잠수도 같습니다.
- 인터넷이 끊겼다 돌아오면 더 빨리 다시 연결됩니다.

파일만 바꿔 넣으면 됩니다. 다시 연결하지 않아도 됩니다.

### English

- AFK now also comes back if your internet dropped while you briefly joined a server you were AFK on. This covers AFK running on your phone too.
- The mod reconnects sooner after your internet drops.

Just replace the file. You don't need to link again.

## 1.0.1

- 폰 앱이 하고 있는 잠수는 목록에 **"폰에서 잠수 중"** 으로 보입니다 (예전에는 클라우드 잠수와 같게 "잠수 중" 으로만 보였습니다). 거기서도 [끊기] 를 누를 수 있습니다.
- 연결 코드를 폰 앱(2.10.0 이상)에서도 만들 수 있습니다: 앱의 설정 → [웹·게임 연결] → [게임 연결 코드 만들기].

이미 연결해 두었으면 파일만 바꿔 넣으면 됩니다. 다시 연결하지 않아도 됩니다.

### English

- AFK running on your phone now shows as **"AFK on your phone"** in the list (it used to look the same as cloud AFK). You can press [Disconnect] on it too.
- The link code can now also be created in the phone app (2.10.0 or later): Settings → [Link the web and game] → [Create a game link code].

If you are already linked, just replace the file. You don't need to link again.

## 1.0.0

첫 버전입니다. 마인크래프트 안에서 jamsucraft.com 의 클라우드 잠수를 씁니다.

- 서버 목록과 ESC 화면의 오른쪽 위에 **[잠수크래프트]** 단추가 생깁니다. 단추의 숫자는 켜 둔 잠수 수입니다.
- 처음 한 번, 웹의 계정 → [게임·앱 연결] 에 나온 코드를 적으면 연결됩니다. 게임에서 비밀번호를 묻지 않습니다.
- 내 서버들의 상태를 보고, 게임을 하면서 다른 서버의 잠수를 켜고 끌 수 있습니다.
- **잠수 중인 서버에 들어가면 잠수가 저절로 비켜 줍니다.** 서버에서 나오면 잠수를 다시 켭니다 (계정 탭에서 끌 수 있습니다).
- 지금 들어가 있는 서버를 바로 목록에 추가할 수 있습니다.
- 조작 설정에서 여는 키를 정할 수 있습니다 (처음에는 비어 있습니다).

필요한 것: Fabric Loader 와 Fabric API. 마인크래프트 버전과 같은 파일을 받아 주세요.

### English

First release. Use your jamsucraft.com cloud AFK from inside Minecraft.

- A **[Jamsucraft]** button appears at the top right of the server list and the ESC menu. The number on it is how many AFK sessions are running.
- Link once with the code shown on the website under Account → [Link the game or app]. The game never asks for a password.
- See the status of your servers, and start or stop AFK on other servers while you play.
- **When you join a server you are AFK on, the AFK session makes way for you.** When you leave, it starts again (you can turn this off in the Account tab).
- Add the server you are on to your list.
- You can set a key to open it in Controls (unbound at first).

Requires Fabric Loader and Fabric API. Download the file for your Minecraft version.
