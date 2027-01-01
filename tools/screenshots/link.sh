#!/usr/bin/env bash
# 웹·게임 연결 눌러 보기 (앱 2.10.0): 코드로 연결 → 어느 쪽 설정을 쓸지 → 웹의 서버가 목록에 → 앱에서 만든 코드로 게임 잇기 →
# 클라우드 잠수를 앱 화면에서 (채팅·지도·문·걷기·웅크리기) → 다른 폰과 따로 들어가고 나가기 (2.11.0) → 지도에서 NPC 누르기 (2.12.0, 클라우드 잠수와 폰 잠수) → 귓말·사망 알림 (2.13.0) → 폰 잠수와 웹·게임이 자리를 주고받기 → 연결 끊기 → 다시 연결.
# GitHub Actions(smoke.yml 의 link 작업)의 에뮬레이터 안에서 돈다.
# 미리 필요한 것: JAMSUHAM_SCREENSHOTS=true JAMSUHAM_CLOUD_URL=http://10.0.2.2:18787 로 빌드한 Play 판 release APK (R8 을 거친 것)
#                 (Screenshots.kt 가 시험 계정·서버 3개를 넣음, 화면은 한국어), PC 쪽은 link-host.sh
# 결과: shots/link/*.png, log.txt, crash.txt. 끝에 smoke-verdict.sh 가 판정한다 (smoke.sh 와 같은 규칙)
set -u
OUT=shots/link
PKG=kr.jamsuham.app
APK=app/build/outputs/apk/play/release/app-play-release.apk
# 에뮬레이터가 답하지 않아도 스크립트가 끝나서 그림과 기록이 올라가게, 밖을 부르는 것은 모두 시간을 정해 둔다
UI="timeout 120 python3 tools/screenshots/ui.py"
WEB="timeout 60 node tools/screenshots/link-web.js"
adb() { timeout 180 adb "$@"; }
mkdir -p "$OUT"
LOG=$OUT/log.txt
: > "$LOG"

note() { echo "$*" | tee -a "$LOG"; }
shot() { # shot <이름>
  sleep 1
  adb exec-out screencap -p > "$OUT/$1.png"
  echo "== $1: $($UI texts)" >> "$LOG"
  echo "shot $1"
}
tap() { $UI tap "$1" | tee -a "$LOG"; }
taplast() { $UI taplast "$1" | tee -a "$LOG"; }
# 화면을 아래로 내려 가며 찾아 누른다 (긴 설정 화면)
find_tap() {
  local i out
  for i in 1 2 3 4 5 6 7 8 9 10; do
    if out=$(UI_TRIES=1 $UI tap "$1"); then note "$out"; return 0; fi
    adb shell input swipe 540 1500 540 800 300; sleep 1
  done
  note "찾지 못함: $1"
}
# see <글자> [초]: 그 글자가 보일 때까지 기다린다
see() {
  local end=$((SECONDS + ${2:-20}))
  while [ $SECONDS -lt $end ]; do
    if $UI texts | grep -q -- "$1"; then note "있음 확인: $1"; return 0; fi
    sleep 1
  done
  note "실패: 보여야 하는 글자가 없음 '$1'"
}
# find_see <글자>: 긴 창을 내려 가며 그 글자가 보일 때까지 찾는다
find_see() {
  local i
  for i in 1 2 3 4 5 6 7 8 9 10; do
    if $UI texts | grep -qF -- "$1"; then note "있음 확인: $1"; return 0; fi
    adb shell input swipe 540 1250 540 850 300; sleep 1
  done
  note "실패: 보여야 하는 글자가 없음 '$1'"
}
unseen() {
  if $UI texts | grep -q -- "$1"; then note "실패: 보이면 안 되는 글자가 보임 '$1'"; else note "없음 확인: $1"; fi
}
# 웹(과 게임) 쪽: link-web.js 의 명령을 그대로
web() {
  local out
  if out=$($WEB "$@" 2>&1); then note "웹 $*: $out"; else note "실패: 웹 $*: $out"; fi
}
list() { adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null; sleep 3; }
# 서버 목록을 맨 아래로·맨 위로 (서버 넷이 한 화면에 다 안 들어간다. 목록은 배너와 알림 카드 아래라 화면의 아래쪽 반에서 끈다)
bottom() { adb shell input swipe 540 1700 540 1000 300; sleep 1; }
top() { for _ in 1 2 3; do adb shell input swipe 540 1350 540 1720 200; done; sleep 1; }
# row <서버 이름> <단추>: 목록에서 그 서버 줄의 단추를 누른다
row() {
  local out move
  for move in : top bottom; do
    $move
    if out=$(UI_TRIES=2 $UI tapnear "$1" "$2"); then note "$out ← $1"; return 0; fi
  done
  note "찾지 못함: $1 줄의 $2"
}
focus() { adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | tr -d '\r'; }
service() { adb shell dumpsys activity services $PKG 2>/dev/null | tr -d '\r' | grep -E "ServiceRecord|isForeground" | head -4; }
# stick <옆> <아래> <ms>: 조이스틱 가운데에서 그만큼 끈다. 글자가 없는 그림이라 자리는 [웅크리기] 단추를 기준으로 (1080 폭 폰)
stick() {
  local x1 y1 x2 y2 x y
  read -r x1 y1 x2 y2 < <($UI bounds "$SNEAK")
  x=$(((x1 + x2) / 2 - 354)); y=$(((y1 + y2) / 2 - 125))
  adb shell input swipe $x $y $((x + $1)) $((y + $2)) "$3"
}
SNEAK=웅크리기
south() { $WEB at web | cut -d' ' -f2; }
# 카드에 새 코드를 적고 연결한다
link() {
  adb shell input text "$($WEB code)"; sleep 1
  tap "연결"
}

adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 0
adb install -r "$APK"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb logcat -c

# ---------------------------------------------------------------- 1. 연결
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 8
see "바다마을 야생"
unseen "클라우드"
shot "01-before"
# 패치노트의 연결·쓰는 법
tap "📜"; sleep 2
find_see "웹과 연결하기 (한 번만)"
find_see "1. 웹(jamsucraft.com)에 로그인해"
shot "01b-notes"
find_see "게임과 연결하기 (한 번만)"
find_see "[게임 연결 코드 만들기]를 누릅니다"
shot "01c-notes"
tap "닫기"; sleep 1
tap "⚙ 설정"; sleep 2
find_tap "예: K7PM-4XQD"; sleep 1
adb shell input text "WRONGCODE"; sleep 1
tap "연결"
see "코드가 맞지 않거나"
shot "02-wrong-code"
tap "WRONGCODE"; sleep 1
for _ in 1 2 3 4 5 6 7 8 9; do adb shell input keyevent KEYCODE_MOVE_END KEYCODE_DEL; done
link
# 첫 서버는 웹에도 있고 이름과 자동 명령어가 다르다
see "어느 쪽 설정을 쓸까요?"
shot "03-which"
tap "이 폰의 설정"
see "웹에도 넣을까요?"
shot "03-share"
tap "넣기"
see "Jamsu_Diver 님의 웹과 연결됨"
shot "04-card"
web has pair "바다마을 야생" /잠수
# 게임을 잇는 코드를 앱에서 만든다 → 게임이 그 코드로 이어지면 창이 저절로 닫힌다
find_tap "게임 연결 코드 만들기"
see "이 코드를 다른 사람에게 알려 주지 마세요"
CODE=$($UI texts | grep -oE '[A-Z2-9]{4}-[A-Z2-9]{4}' | head -1)
shot "04b-game-code"
if [ -n "$CODE" ]; then note "게임 연결 코드가 보임"; else note "실패: 화면에 게임 연결 코드가 없음"; fi
if $WEB join "$CODE" > "$OUT/join.txt" 2>&1; then note "게임이 그 코드로 이어짐"; else note "실패: 게임 잇기: $(cat "$OUT/join.txt")"; fi
sleep 2
unseen "이 코드를 다른 사람에게 알려 주지 마세요"
shot "04c-game-linked"
# 회원 탈퇴 안내는 브라우저로 열린다
find_tap "회원 탈퇴 · 정보 지우기"; sleep 5
case "$(focus)" in *$PKG*) note "실패: 회원 탈퇴 안내가 열리지 않음 ($(focus))";; *) note "회원 탈퇴 안내를 엶: $(focus)";; esac
shot "04d-delete-page"
list
see "바다마을 야생"
unseen "웹에서 고친 이름"
shot "05-list"
bottom
see "웹에만 있는 서버"
web servers

# ---------------------------------------------------------------- 2. 웹에만 있던 서버: 클라우드에서 도는 잠수를 앱 화면으로
row "웹에만 있는 서버" "시작"
see "READY" 60
see "웹에만 있는 서버"
web wait web cloud
shot "06-cloud-chat"
tap "채팅 또는 /명령어"; sleep 1
adb shell input text "count"; sleep 1
tap "전송"
see "COUNT moves="
tap "지도"
see "X 10"
sleep 3
shot "07-cloud-map"
tap "문 열기"
see "문 닫기"
shot "08-door"
Z0=$(south)
stick 0 150 1500; sleep 2
Z1=$(south)
if python3 -c 'import sys; a, b = map(float, sys.argv[1:]); sys.exit(0 if b - a > 1 else 1)' "$Z0" "$Z1"; then note "걷기 확인: z $Z0 → $Z1"; else note "실패: 조이스틱을 남쪽으로 끌어도 안 걸음 (z $Z0 → $Z1)"; fi
shot "09-walked"
see "Z $(python3 -c 'import math, sys; print(math.floor(float(sys.argv[1])))' "$Z1")"
tap "$SNEAK"; SNEAK="웅크리는 중"; sleep 1
stick 0 150 1500; sleep 2
Z2=$(south)
if python3 -c 'import sys; a, b, c = map(float, sys.argv[1:]); sys.exit(0 if 0.1 < c - b < (b - a) * 0.7 else 1)' "$Z0" "$Z1" "$Z2"; then note "웅크려 걷기 확인: z $Z1 → $Z2"; else note "실패: 웅크리면 천천히 걸어야 함 (z $Z0 → $Z1 → $Z2)"; fi
shot "10-sneak"
tap "인벤"; sleep 2
shot "11-inventory"
list
bottom
see "☁ 클라우드"
shot "12-list-cloud"
row "웹에만 있는 서버" "끊기"
web wait web -

# 다른 폰(Galaxy Tab)이 켜면 이 폰은 저절로 들어가지 않는다. 폰마다 따로 들어가고 나간다
web phone2 start web
web wait web cloud
see "Galaxy Tab에서 잠수 중"
web in web 1
shot "12b-not-in"
row "웹에만 있는 서버" "들어가기"
web in web 2
see "잠수 중 · "
unseen "들어가기"
list
bottom
see "Galaxy Tab도 들어와 있음"
shot "12c-together"
row "웹에만 있는 서버" "나가기"
see "이 폰이 나가도 잠수는 계속됩니다"
shot "12d-leave"
tap "이 폰만 나가기"
web in web 1
web wait web cloud
see "Galaxy Tab에서 잠수 중"
# 안 들어간 잠수의 채팅 화면에서 들어간다
tap "웹에만 있는 서버"
see "Galaxy Tab에서 잠수 중"
shot "12e-chat-not-in"
tap "들어가기"
web in web 2
see "잠수 중 · "
unseen "들어가기"
tap "←"
see "화면만 닫기"
shot "12f-back"
tap "화면만 닫기"
web in web 2
# 다른 폰이 나가도 이 폰의 잠수는 그대로고, 혼자가 되면 묻지 않고 바로 끊는다
web phone2 leave web
web in web 1
web wait web cloud
list
bottom
unseen "Galaxy Tab"
row "웹에만 있는 서버" "끊기"
web wait web -
# 채팅 화면에서 모든 폰의 잠수를 끈다
web phone2 start web
web wait web cloud
row "웹에만 있는 서버" "들어가기"
web in web 2
tap "←"
see "화면만 닫기"
tap "잠수 끄기"
web wait web -

# ---------------------------------------------------------------- 2-2. NPC: 지도의 문 버튼이 앞에 있는 NPC 를 누르고, NPC 가 연 메뉴는 창으로
say() { # say <글>: 채팅 탭에서 보낸다 (빈칸은 %s)
  tap "채팅"; sleep 1
  tap "채팅 또는 /명령어"; sleep 1
  adb shell input text "$1"; sleep 1
  tap "전송"
}
press_npc() { # press_npc <그림 이름> <번호>: 지금 보는 잠수의 2칸 앞에 그 번호의 주민을 세우고 누른다 (장면 tools/test-server/npc.js)
  say "put%svillager%s$2%s8.5%s64%s6.5%sShop"
  say "onuse%smenu"
  tap "지도"
  see "NPC 누르기"
  sleep 2
  shot "$1"
  tap "NPC 누르기"
  see "메뉴 닫기"
  shot "$1-menu"
  tap "메뉴 닫기"; sleep 1
  say "gone%s$2"
  see "USE $2"
  tap "지도"
  see "문 · NPC"
}
NPCS=$($WEB servers | grep "블록 미니게임" | cut -d' ' -f1)
web start "$NPCS"
web wait "$NPCS" cloud
list
row "블록 미니게임" "들어가기"
see "READY"
press_npc "12g-npc-cloud" 101
web stop "$NPCS"
web wait "$NPCS" -
list
row "블록 미니게임" "시작"
web wait "$NPCS" app
see "READY" 60
press_npc "12h-npc-phone" 102
list
row "블록 미니게임" "끊기"
web wait "$NPCS" -

# ---------------------------------------------------------------- 2-3. 건의·문의: 사진과 함께 보내기 → 운영자의 답 → 목록 위의 한 줄에서 보기 → 지우기
desc() { # desc <설명>: 그림의 설명에 그 글자가 있는지
  if UI_DESC=1 $UI texts | grep -q -- "$1"; then note "있음 확인: 그림 '$1'"; else note "실패: 보여야 하는 그림이 없음 '$1'"; fi
}
pick_photo() { # 사진 고르는 화면(기기의 것이라 생김새가 다를 수 있다)에서 넣어 둔 사진을 고른다
  local how out
  shot "12j-picker"
  for how in "0 ~feedback-test" "1 ~feedback-test" "1 ^Photo taken"; do
    if out=$(UI_DESC=${how%% *} UI_TRIES=2 $UI tap "${how#* }"); then
      note "$out"; sleep 2
      # 여러 장을 고르는 화면이면 [추가] 까지
      if UI_TRIES=1 $UI tap "^Add" > /dev/null; then sleep 2; fi
      return 0
    fi
  done
  note "실패: 고를 사진을 찾지 못함. 설명: $(UI_DESC=1 $UI texts)"
  adb shell input keyevent KEYCODE_BACK; sleep 2
}
adb exec-out screencap -p > /tmp/feedback-test.png
adb push /tmp/feedback-test.png /sdcard/Pictures/feedback-test.png > /dev/null
adb shell content call --uri content://media --method scan_volume --arg external_primary > /dev/null
tap "⚙ 설정"; sleep 2
find_tap "건의·문의 보내기"
see "아직 보낸 것이 없습니다."
tap "보내기"
see "위에서 종류를 골라 주세요"
tap "버그"
tap "^있으면 좋겠는 것"; sleep 1
adb shell input text "map%sstops%swhen%sI%swalk"; sleep 1
shot "12i-feedback"
# 빨리 두 번 눌러도 고르는 화면은 하나 (둘이 겹쳐 뜨면 세 장 넘게 붙는다)
screens() { adb shell dumpsys activity activities | grep -c "Hist  *#"; }
BEFORE=$(screens)
$UI twotap "사진 붙이기" | tee -a "$LOG"; sleep 5
PICKERS=$(($(screens) - BEFORE))
if [ "$PICKERS" = 1 ]; then note "사진 고르는 화면 하나"; else note "실패: 사진 고르는 화면이 $PICKERS 개"; fi
while [ "$PICKERS" -gt 1 ]; do adb shell input keyevent KEYCODE_BACK; sleep 2; PICKERS=$((PICKERS - 1)); done
# 고르다가 다른 앱에 다녀오는 사이에 앱이 꺼져도 쓰던 글은 그대로여야 한다 (고르는 화면이 위에 떠 있는 동안에는 앱이 보이는 것이라 am kill 로 꺼지지 않는다)
adb shell input keyevent KEYCODE_HOME; sleep 4
adb shell am kill $PKG; sleep 2
PID=$(adb shell pidof $PKG | tr -d '\r\n ')
if [ -z "$PID" ]; then note "사진을 고르는 동안 앱이 꺼짐"; else note "실패: 앱이 꺼지지 않음 (pid $PID)"; fi
# 처음 켤 때와 같은 방법으로 불러야 있던 화면들이 그대로 앞에 온다 (아이콘으로 켠 것처럼 부르면 목록이 그 위에 새로 뜬다)
adb shell am start -n $PKG/.MainActivity > /dev/null; sleep 5
pick_photo
see "map stops when I walk"
desc "붙인 사진"
# 화면이 다시 만들어져도 (밝게 ↔ 어둡게) 글과 사진이 그대로
adb shell cmd uimode night yes > /dev/null; sleep 4
see "map stops when I walk"
desc "붙인 사진"
shot "12k-feedback-dark"
adb shell cmd uimode night no > /dev/null; sleep 4
tap "보내기"
see "버그 · 접수됨"
web feedback "map stops" "사진 1장"
unseen "붙이지 못했습니다"
shot "12l-feedback-sent"
tap "^버그 · 접수됨"
find_tap "덧붙일 말"; sleep 1
adb shell input text "second%snote"; sleep 1
find_tap "덧붙이기"
web feedback "map stops" "글 2개"
see "덧붙일 말"
shot "12l-feedback-added"
TICKET=$($WEB feedback "map stops" | cut -d' ' -f1)
list
web reply "$TICKET" done "Fixed in 2.12.0"
see "건의·문의에 답이 왔습니다"
shot "12m-feedback-reply"
tap "보기"
see "새 답"
tap "^버그 · 처리완료"
see "Fixed in 2.12.0"
shot "12n-feedback-open"
web feedback "map stops" "본 것"
tap "지우기"; sleep 1
taplast "지우기"
web feedback "map stops" "없음"
see "아직 보낸 것이 없습니다."
list
unseen "건의·문의에 답이 왔습니다"

# ---------------------------------------------------------------- 2-4. 귓말·사망 알림 (2.13.0): 클라우드 잠수의 것은 구글 푸시로, 폰 잠수의 것은 폰이 바로
# 구글은 가짜다 (link-web.js google): 클라우드가 구글에 보낸 것을 꺼내, 구글 플레이 서비스가 하듯 앱에 방송으로 넘긴다 (root 라서 된다).
# 진짜 구글에 등록하는 것만 여기서 못 본다 — 가짜 프로젝트라 등록은 실패하고(그 까닭이 설정에 보이는지), 번호는 저장 파일에 직접 적어 준다
alerts() { adb shell dumpsys notification --noredact 2>/dev/null > "$OUT/notification.txt"; python3 tools/screenshots/alerts.py < "$OUT/notification.txt"; }
alert() { # alert <정규식> [초]: 그런 알림이 뜰 때까지 (채널|제목|글|작은 글|쌓인 수)
  local end=$((SECONDS + ${2:-15}))
  while [ $SECONDS -lt $end ]; do if alerts | grep -qE -- "$1"; then note "알림 확인: $1"; return 0; fi; sleep 1; done
  note "실패: 알림이 없음 '$1' (떠 있는 것: $(alerts | tr '\n' ' '))"
}
no_alert() { if alerts | grep -qE -- "$1"; then note "실패: 없어야 하는 알림 '$1': $(alerts | tr '\n' ' ')"; else note "알림 없음 확인: $1"; fi; }
home() { adb shell input keyevent KEYCODE_HOME; sleep 1; }
GOT=0
deliver() { # 클라우드가 구글에 보낸 다음 것을 앱에 넘긴다
  local e
  if ! e=$($WEB pushed "${1:-20}"); then note "실패: 구글에 온 것이 없음"; return 0; fi
  GOT=$((GOT + 1))
  note "푸시 $GOT: $(adb shell "am broadcast -a com.google.android.c2dm.intent.RECEIVE -n $PKG/com.google.firebase.iid.FirebaseInstanceIdReceiver --es google.message_id link-$GOT --es e '$e'" | tr -d '\r' | tail -n 1)"
}
list
tap "⚙ 설정"; sleep 2
find_see "시험 알림 보내기"
adb shell dumpsys package com.google.android.gms | grep -m 1 versionName > "$OUT/gms.txt" 2>&1
see "구글 푸시에 등록하지 못해" 90
shot "12p-alerts-no-google"
home
adb shell am force-stop $PKG
PREFS=/data/data/$PKG/shared_prefs/jamsuham_push.xml
adb exec-out cat $PREFS > "$OUT/push.xml"
if grep -q jamsu-link "$OUT/push.xml"; then note "웹이 알려 준 구글 값이 저장됨"; else note "실패: 구글 값이 저장되지 않음"; fi
sed 's#</map>#<string name="fid">link-fid-0123456789</string></map>#' "$OUT/push.xml" > "$OUT/push2.xml"
adb push "$OUT/push2.xml" /data/local/tmp/push.xml > /dev/null
adb shell "cat /data/local/tmp/push.xml > $PREFS"
rm -f "$OUT/push.xml" "$OUT/push2.xml"
list
tap "⚙ 설정"; sleep 2
find_see "클라우드 잠수의 알림도 이 폰으로 옵니다"
shot "12q-alerts-ready"
find_tap "시험 알림 보내기"
deliver
alert "^whisper.시험 알림"
sleep 6
# 클라우드 잠수: 앱을 뒤로 보낸 뒤에 온 귓말
web start "$NPCS"
web wait "$NPCS" cloud
list
row "블록 미니게임" "들어가기"
see "READY"
say "later%s8%swhisper%sSteve%shello"
say "later%s45%swhisper%sSteve%sagain"
say "later%s46%sdie"
home
deliver
alert "^whisper.Steve.hello.블록 미니게임.1$"
# 앱이 꺼진 뒤에 온 귓말은 같은 알림에 쌓이고, 사망은 따로 뜬다
adb shell am kill $PKG; sleep 2
if [ -z "$(adb shell pidof $PKG | tr -d '\r')" ]; then note "앱이 꺼짐"; else note "실패: 앱이 꺼지지 않음"; fi
deliver 60
deliver
alert "^whisper.Steve.again.블록 미니게임.2$"
alert "^death.블록 미니게임 · 사망했습니다"
no_alert "ranker_group" # 안드로이드가 한데 묶으면 눌렀을 때 서버 목록이 열린다
adb shell cmd statusbar expand-notifications; sleep 2
shot "12r-alerts"
# 누르면 그 서버의 채팅이 열리고, 그 서버의 귓말 알림이 지워진다
tap "~again"
see "블록 미니게임"
see "받은 귓속말: again"
no_alert "^whisper.Steve"
no_alert "^묶음.whisper"
shot "12s-alert-opened"
# 끄면 오지 않는다 (서버가 아예 보내지 않는다)
list
tap "⚙ 설정"; sleep 2
find_tap "귓말 알림"; sleep 3
shot "12t-alerts-off"
list
row "블록 미니게임" "블록 미니게임"
say "later%s5%swhisper%sSteve%snope"
home
if $WEB pushed 15 > /dev/null; then note "실패: 껐는데 귓말이 구글로 감"; else note "끄면 귓말을 보내지 않음"; fi
list
tap "⚙ 설정"; sleep 2
find_tap "귓말 알림"; sleep 2
web stop "$NPCS"
web wait "$NPCS" -
# 폰 잠수: 구글을 거치지 않고 바로. 채팅을 보고 있으면 뜨지 않는다
list
row "블록 미니게임" "시작"
web wait "$NPCS" app
see "READY" 60
say "whisper%sAlex%slooking"
see "받은 귓속말: looking"
no_alert "^whisper.Alex"
say "later%s40%swhisper%sAlex%shi"
say "later%s30%swhisper%sBob%syo"
home
alert "^whisper.Alex.hi.블록 미니게임.1$" 60
alert "^whisper.Bob.yo.블록 미니게임.1$" 30
shot "12u-phone-alert"
list
row "블록 미니게임" "블록 미니게임"
see "받은 귓속말: hi"
no_alert "^whisper.(Alex|Bob)" # 앞에서 누른 시험 알림은 그대로 남아 있다
list
row "블록 미니게임" "끊기"
web wait "$NPCS" -

# ---------------------------------------------------------------- 3. 함께 쓰는 서버: 폰 잠수와 자리 주고받기
row "바다마을 야생" "시작"
see "서버에 들어갔습니다" 60
web wait pair app
shot "13-phone"
if service | grep -q "isForeground=true"; then note "isForeground=true 확인"; else note "찾지 못함: isForeground=true (폰 잠수)"; fi
# 웹에서 이어받기 → 폰은 스스로 나온다
web start pair
web wait pair cloud
see "클라우드에서 잠수 중이라\|다른 곳에서 이어받아"
shot "14-web-took"
list
top
# 웹에서 켠 잠수에도 폰은 저절로 들어가지 않는다
see "☁ 클라우드 · 클라우드에서 잠수 중"
if service | grep -q "isForeground=true"; then note "실패: 폰 잠수가 끝났는데 포그라운드 서비스가 남음"; else note "폰 잠수 서비스가 끝남"; fi
web stop pair
web wait pair -
# 게임이 들어오면 쉬었다가, 게임이 끝나면 돌아온다
row "바다마을 야생" "시작"
see "서버에 들어갔습니다" 60
web wait pair app
$WEB game pair 12 > "$OUT/game.txt" 2>&1 &
GAME=$!
web wait pair game
see "게임에서 플레이 중"
shot "15-resting"
wait $GAME || note "실패: 게임 흉내: $(cat "$OUT/game.txt")"
web wait pair app
see "서버에 들어갔습니다"
shot "16-back"
list
row "바다마을 야생" "끊기"
web wait pair -
# 게임이 하고 있는 서버에서 [시작] 을 누르면 물어본다
$WEB game pair 40 quit > "$OUT/game2.txt" 2>&1 &
GAME=$!
web wait pair game
top
see "게임에서 플레이 중"
row "바다마을 야생" "시작"
see "끊고 시작"
shot "17-ask"
tap "취소"; sleep 1
wait $GAME || note "실패: 게임 흉내: $(cat "$OUT/game2.txt")"

# ---------------------------------------------------------------- 4. 연결 끊기: 서버는 폰에 남고 예전처럼 돌아간다
list
tap "⚙ 설정"; sleep 2
find_tap "연결 끊기"; sleep 1
shot "18-unlink"
taplast "연결 끊기"
see "예: K7PM-4XQD"
list
bottom
see "웹에만 있는 서버"
unseen "☁"
shot "19-after"

# ---------------------------------------------------------------- 5. 그 사이 웹에서 고쳤다: 다시 연결하면 또 묻고, 이번에는 웹의 것을 쓴다
web rename pair "웹에서 고친 이름"
tap "⚙ 설정"; sleep 2
find_tap "예: K7PM-4XQD"; sleep 1
link
see "어느 쪽 설정을 쓸까요?"
shot "20-which-again"
tap "웹의 설정"
see "Jamsu_Diver 님의 웹과 연결됨"
unseen "웹에도 넣을까요?"
list
top
see "웹에서 고친 이름"
unseen "바다마을 야생"
shot "21-webs"

adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
adb logcat -d | grep -E "jamsuham|AndroidRuntime|Firebase|Messaging|GCM|FCM|Rpc" | tail -n 600 > "$OUT/app.log" 2>&1
ls -la "$OUT"
bash tools/screenshots/smoke-verdict.sh "$OUT"
