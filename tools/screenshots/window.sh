#!/usr/bin/env bash
# 서버 창을 게임 화면처럼 보고 누르기 (앱 2.14.0): 웹과 연결하지 않은 폰의 폰 잠수 → 그림 글자를 껐을 때의 목록 → 그림·누르기·작은 단추 키우기·설명·목록으로 바꾸기·옆으로 들기·어두운 화면·진짜 단추·그릴 수 없는 창 → 클라우드 잠수의 창.
# GitHub Actions(smoke.yml 의 window 작업)의 에뮬레이터 안에서 돈다. 창은 시험 서버의 window 장면(tools/test-server/window.js)이 0.45초마다 다시 보낸다.
# 미리 필요한 것: link.sh 와 같은 APK, PC 쪽은 link-host.sh <기록 폴더> window
# 결과: shots/window/*.png, log.txt, crash.txt
OUT=shots/window
LOGS=${LOGS:-/tmp/link}
. tools/screenshots/link-lib.sh
WIN="timeout 120 python3 tools/screenshots/window.py"
# 장면의 자리 (칸, web-window-test.js 와 같음)
SHOP_TILE="52 49"; NOTHING="52 94"; CANCEL="214 112"; PLUS="210 89"; BUY="148 112"; SECOND="110 58"
BLUE=60,80,150; GREY=90,90,90

win() { $WIN "$@" | tee -a "$LOG"; }
# clicked <어느 서버: phone|web> <무엇>: 시험 서버가 그 누르기를 받을 때까지
clicked() {
  local end=$((SECONDS + 10))
  while [ $SECONDS -lt $end ]; do
    if grep -qE ">> click [^ ]+ [0-9]+\|$2\$" "$LOGS/srv-$1.log"; then note "누름 확인: $2"; return 0; fi
    sleep 0.5
  done
  note "실패: 서버가 누르기를 못 받음 '$2'"
}
not_clicked() { sleep 1; if grep -qE ">> click [^ ]+ [0-9]+\|$2\$" "$LOGS/srv-$1.log"; then note "실패: 눌리면 안 되는 것이 눌림 '$2'"; else note "안 눌림 확인: $2"; fi; }

# ---------------------------------------------------------------- 1. 웹과 연결하지 않은 폰의 폰 잠수
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 8
row "하늘섬 경제" "시작"
see "READY" 60
# 시험 계정의 서버들은 그림 글자가 꺼져 있다 → 예전의 버튼 목록과 까닭 한 줄
say "main"
see "그림 글자를 꺼 두셔서 버튼 목록으로"
shot "01-off"
tap "숨기기"; sleep 1
list
row "하늘섬 경제" "끊기"; sleep 2
adb shell am force-stop $PKG
PREFS=/data/data/$PKG/shared_prefs/jamsuham.xml
adb shell "sed 's/packGlyphs&quot;:false/packGlyphs\&quot;:true/g' $PREFS > /data/local/tmp/servers.xml; cat /data/local/tmp/servers.xml > $PREFS; rm /data/local/tmp/servers.xml" # 파일의 주인이 바뀌지 않게 내용만
if adb shell "grep -c 'packGlyphs&quot;:true' $PREFS" | grep -q '^[1-9]'; then note "그림 글자를 켬"; else note "실패: 그림 글자를 켜지 못함"; fi
list
row "하늘섬 경제" "시작"
see "READY" 60
say "main"
win color $SHOP_TILE $BLUE
see "두 손가락으로 키우기"
shot "02-main"
win tap $SHOP_TILE
clicked phone "open:shop"
win color $CANCEL $GREY
shot "03-shop"
# 작은 단추는 처음 누르면 커지기만 하고, 커진 뒤에 누르면 눌린다
win tap $PLUS
see "전체 보기"
not_clicked phone "plus"
ZOOM="$PLUS" win color $CANCEL $GREY
shot "04-zoomed"
ZOOM="$PLUS" win tap $PLUS
clicked phone "plus"
tap "전체 보기"
see "두 손가락으로 키우기"
win hold $BUY
shot "05-tip"
not_clicked phone "buy"
win tap $SECOND
clicked phone "pick:다이버 인형"
# 목록 ↔ 그림
tap "목록으로"
see "다이버 인형"
shot "06-list"
tap "그림으로"
win color $CANCEL $GREY
# 옆으로 들면 그림 옆에 단추
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 3
win color $CANCEL $GREY
see "목록으로"
shot "07-wide"
adb shell settings put system user_rotation 0; sleep 3
win color $CANCEL $GREY
# 어두운 화면: 채팅 화면이 다시 만들어지고 창은 닫힌다 → 다시 연다
adb shell cmd uimode night yes > /dev/null; sleep 4
tap "메뉴 보기"
win color $CANCEL $GREY
shot "08-dark"
# 게임의 ESC: 상점의 위 창(메인 메뉴)으로
tap "메뉴 닫기"
clicked phone "back"
win color $NOTHING $BLUE
adb shell cmd uimode night no > /dev/null; sleep 4
# 진짜 단추는 그림 아래에
say "real"
see "둘"
shot "09-real"
tap "둘"
clicked phone "real:b"
tap "숨기기"; sleep 1
# 본문 없이 단추만 있는 창은 까만 빈 그림 대신 까닭 없는 목록
say "bare"
see "첫째"
unseen "보여 드립니다"
shot "09-bare"
tap "둘째"
clicked phone "bare:둘째"
tap "숨기기"; sleep 1
# 명령어로 연 창은 바로. 숨겨 둔 창은 귓말로는 도로 뜨지 않고, 창을 여는 명령어로는 (똑같은 창이라 소식이 오지 않아도) 뜬다
say "/shop"
win color $CANCEL $GREY
tap "숨기기"; sleep 1
say "/w%sSteve%shi"; sleep 3
see "채팅 또는 /명령어"
say "/shop"
win color $CANCEL $GREY
tap "숨기기"; sleep 1
# 그릴 수 없는 창은 목록과 까닭
say "input"
see "글을 쓰거나 고르는 칸이 있는 창이라"
shot "10-input"
tap "숨기기"; sleep 1
say "stuck"
sleep 2
shot "11-stuck"
adb shell input keyevent KEYCODE_BACK; sleep 1
see "채팅 또는 /명령어"
say "clear"; sleep 2
unseen "메뉴 보기"
if service | grep -q "isForeground=true"; then note "isForeground=true 확인"; else note "찾지 못함: isForeground=true (폰 잠수)"; fi
list
row "하늘섬 경제" "끊기"

# ---------------------------------------------------------------- 2. 클라우드 잠수의 창
tap "⚙ 설정"; sleep 2
find_tap "예: K7PM-4XQD"; sleep 1
link
see "어느 쪽 설정을 쓸까요?"
tap "이 폰의 설정"
see "웹에도 넣을까요?"
tap "이 폰에만 두기"
see "Jamsu_Diver 님의 웹과 연결됨"
web start web
web wait web cloud
list
bottom
row "웹에만 있는 서버" "들어가기"
see "READY"
say "main"
win color $SHOP_TILE $BLUE
shot "12-cloud"
win tap $SHOP_TILE
clicked web "open:shop"
win color $CANCEL $GREY
win tap $SECOND
clicked web "pick:다이버 인형"
tap "메뉴 닫기"
clicked web "back"
win color $NOTHING $BLUE
tap "숨기기"; sleep 1
web stop web
finish
