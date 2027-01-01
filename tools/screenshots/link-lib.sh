#!/usr/bin/env bash
# link.sh·window.sh 가 함께 쓰는 것: 에뮬레이터 화면을 읽고 누르는 도우미, 앱 깔기, 끝맺기. 먼저 OUT(결과 폴더)을 정하고 . 으로 부른다
# 미리 필요한 것: JAMSUHAM_SCREENSHOTS=true JAMSUHAM_CLOUD_URL=http://10.0.2.2:18787 로 빌드한 Play 판 release APK (R8 을 거친 것)
set -u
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
# 서버 목록을 맨 아래로·맨 위로 (서버 넷이 한 화면에 다 안 들어간다. 목록은 배너와 알림 카드 아래라 화면의 아래쪽 반에서 끈다. 안드로이드 8 은 아래에 단추 줄이 있어 목록이 1650 에서 끝난다)
bottom() { adb shell input swipe 540 1600 540 900 300; sleep 1; }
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

say() { # say <글>: 채팅 탭에서 보낸다 (빈칸은 %s)
  tap "채팅"; sleep 1
  tap "채팅 또는 /명령어"; sleep 1
  adb shell input text "$1"; sleep 1
  tap "전송"
}

adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 0
adb install -r "$APK"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb logcat -c

# finish: 충돌 기록과 앱 기록을 남기고 판정한다 (smoke-verdict.sh, smoke.sh 와 같은 규칙)
finish() {
  adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
  adb logcat -d | grep -E "jamsuham|AndroidRuntime|Firebase|Messaging|GCM|FCM|Rpc" | tail -n 600 > "$OUT/app.log" 2>&1
  ls -la "$OUT"
  bash tools/screenshots/smoke-verdict.sh "$OUT"
}
