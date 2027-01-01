#!/usr/bin/env bash
# 눌러 보기: Play 판 release 빌드(R8 을 거친 것 = Play 에 올리는 AAB 와 같은 코드. 스크린샷 모드 아님)를 에뮬레이터에 깔고
# 업데이트(R8 을 거치지 않은 빌드가 저장한 것을 그대로 읽는지) → 첫 실행 약관 → 체험 서버 → 잠금·차단·신고 → 화면을 꺼도 유지 를 순서대로 눌러 본다.
# GitHub Actions(smoke.yml)의 에뮬레이터 안에서 돈다. 에뮬레이터 기본 언어가 영어라 영어 문구로 누른다.
# 결과: shots/smoke/*.png, log.txt (화면마다 보인 글자·누른 것. 못 누른 것은 "찾지 못함: …", 기대와 다른 것은 "실패: …"), crash.txt (앱이 죽었으면 그 기록)
# 끝에 smoke-verdict.sh 가 판정한다: 못 누른 것·실패·앱 충돌이 있거나 포그라운드 서비스가 아니면 이 스크립트도 실패로 끝난다
set -u
OUT=shots/smoke
PKG=kr.jamsuham.app
APK=app/build/outputs/apk/play/release/app-play-release.apk
# R8 을 거치지 않은 빌드 (v2.4.0 까지의 배포판과 같은 모양). 업데이트 확인에만 쓴다
OLD_APK=app/build/outputs/apk/play/debug/app-play-debug.apk
# 안드로이드 기본 창(AlertDialog)의 버튼은 대문자로 바뀌어 보이므로 대소문자를 가리지 않는다
export UI_NOCASE=1
UI="python3 tools/screenshots/ui.py"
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
longtap() { $UI longtap "$1" | tee -a "$LOG"; }
moved() { $UI moved "$1" | tee -a "$LOG"; }
# 화면을 아래로 내려 가며 찾아 누른다 (긴 설정 화면)
find_tap() {
  local i out
  for i in 1 2 3 4 5 6 7 8 9 10; do
    if out=$(UI_TRIES=1 $UI tap "$1"); then note "$out"; return 0; fi
    adb shell input swipe 540 1500 540 800 300; sleep 1
  done
  note "찾지 못함: $1"
}
# 있으면 안 되는 글자가 화면에 보이면 실패로 적는다
absent() {
  if $UI texts | grep -qi -- "$1"; then note "실패: 보이면 안 되는 글자가 보임 '$1'"; else note "없음 확인: $1"; fi
}
# 있어야 하는 글자가 화면에 없으면 실패로 적는다
present() {
  if $UI texts | grep -qi -- "$1"; then note "있음 확인: $1"; else note "실패: 보여야 하는 글자가 없음 '$1'"; fi
}
frames() { adb shell dumpsys gfxinfo $PKG 2>/dev/null | tr -d '\r' | grep -m1 "Total frames rendered" | tr -dc 0-9; }
# 있으면 누르고 없으면 넘어간다 (기기에 따라 뜨기도 안 뜨기도 하는 창)
maybe() {
  local out
  if out=$(UI_TRIES=3 $UI tap "$1"); then note "$out"; else note "(없어서 넘어감) $1"; fi
}
focus() { adb shell dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | tr -d '\r'; }
# 다른 앱(메일 등)이 앞에 있으면 뒤로 가기로 돌아온다. 앱이 앞에 있으면 아무것도 누르지 않는다
back_to_app() {
  local i
  for i in 1 2 3; do
    case "$(focus)" in *$PKG*) return 0;; esac
    adb shell input keyevent KEYCODE_BACK; sleep 2
  done
  note "앱으로 돌아오지 못함: $(focus)"
}
service() { adb shell dumpsys activity services $PKG 2>/dev/null | tr -d '\r' | grep -E "ServiceRecord|isForeground" | head -4; }

adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 0
adb logcat -c

# ---------------------------------------------------------------- 0. 업데이트: 예전 빌드가 저장한 것을 R8 을 거친 빌드가 읽는지
# (Gson 이 필드 이름 그대로 저장하므로 R8 이 이름을 바꾸면 서버 목록·차단 목록이 사라진다 — app/proguard-rules.pro)
adb install -r "$OLD_APK"
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 6
tap "Get started"
sleep 3
maybe "Allow"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2> /dev/null
sleep 2
tap "Try without signing in"
sleep 5
tap "Start"
sleep 18
tap "^Players"; sleep 2
tap "Block"; sleep 1
taplast "Block"; sleep 2
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null
sleep 3
tap "Disconnect"
sleep 3
adb shell am force-stop $PKG
# 패치노트(v2.8.0)가 없던 버전에서 올라온 것처럼: 본 버전을 적어 둔 것을 지운다 (debug 빌드라 run-as 가 된다)
adb shell "run-as $PKG sed -i '/notes_seen/d' shared_prefs/jamsuham_settings.xml"
adb install -r "$APK"
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 6
# 업데이트하고 처음 열면 바뀐 것을 한 번만 띄운다. 뒤로 가기로 닫아도, 앱을 껐다 켜도 다시 안 뜬다
shot "00-notes-popup"
present "Updated to v"
# 이번 버전의 글이 나오는지 — 글은 버전마다 바뀌므로 패치노트에서 첫 줄의 앞 낱말들을 꺼내 본다
present "$(python3 -c 'import json; n = json.load(open("app/src/main/assets/patchnotes.json", encoding="utf-8"))[0]; print(" ".join((n.get("add") or n["fix"])[0][1].split()[:6]))')"
present "Earlier notes"
adb shell input keyevent KEYCODE_BACK; sleep 2
shot "00-after-update"
absent "Updated to v"
absent "Get started"
present "Demo server"
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 6
absent "Updated to v"
present "Demo server"
# 에뮬레이터에는 Play 스토어가 없다 → 앱 안 업데이트(PlayUpdate)는 조용히 넘어가야 하고 배너가 보이면 안 된다
absent "A new version is available"
tap "⚙ Settings"; sleep 2
find_tap "Unblock"; sleep 2
shot "00b-settings-after-update"
# 처음 설치한 상태로 되돌린다 (아래는 처음 실행부터)
adb uninstall $PKG > /dev/null
adb install -r "$APK"

# ---------------------------------------------------------------- 1. 첫 실행: 단추 하나로 약관에 동의하고 시작
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 6
shot "01-start"
# 두 문서를 읽을 수 있다
tap "Terms of Use"; sleep 2
shot "01a-terms"
tap "Close"; sleep 1
tap "Privacy policy"; sleep 2
present "Close"
tap "Close"; sleep 1
# 시작하지 않고 뒤로 가면 앱이 닫힌다. 다시 켜면 또 첫 화면
adb shell input keyevent KEYCODE_BACK; sleep 3
case "$(focus)" in *$PKG*) note "실패: 첫 화면에서 뒤로 갔는데 앱이 닫히지 않음 ($(focus))";; *) note "뒤로 가기로 닫힘 확인: $(focus)";; esac
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 4
present "Get started"
tap "Get started"
sleep 3
absent "Get started"
# 약관에 동의한 뒤에 알림 권한을 묻는다 (안드로이드 13+)
shot "01c-notification-permission"
maybe "Allow"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2> /dev/null
sleep 2

# ---------------------------------------------------------------- 2. 체험 서버
shot "02-empty"
# 새로 설치한 사람에게는 패치노트가 저절로 뜨지 않는다. 설정 옆의 📜 로는 볼 수 있다
absent "Updated to v"
tap "📜"; sleep 2
shot "02b-notes"
present "Patch notes"
absent "Earlier notes"
tap "Close"; sleep 1
tap "Try without signing in"
sleep 5 # 서버 목록의 서버 정보(이름·접속자 수) 받기
shot "03-list"
tap "Start"
sleep 18 # 접속 + 채팅이 다 올라올 때까지

# ---------------------------------------------------------------- 3. 포그라운드 서비스로 돌고 있는지
note "잠수 서비스: $(service | tr '\n' ' ')"
if service | grep -q "isForeground=true"; then note "isForeground=true 확인"; else note "찾지 못함: isForeground=true"; fi

# ---------------------------------------------------------------- 4. 채팅·지도·인벤(잠금)·접속자
shot "04-chat"
# ---------------------------------------------------------------- 4a. 채팅 검색 (v2.7.0): 찾은 줄 수·이동·없음·닫기
# 영어 체험 채팅에서 "diamond" 가 든 줄은 "9 PM! First prize is a diamond block" 과 "[Reward] … Diamond x1 delivered!" 둘
tap "🔍"; sleep 1
adb shell input text "diamond"; sleep 2
shot "04b-search"
present "2/2"
tap "▲"; sleep 1
present "1/2"
adb shell input text "zz"; sleep 2
present "No results"
tap "✕"; sleep 1
absent "No results"
absent "1/2"
shot "04c-search-closed"
tap "Map"; sleep 4
shot "05-map"
# 웅크리기 버튼: 누르면 켜지고("Sneaking") 다시 누르면 꺼진다
tap "Sneak"; sleep 1
shot "05b-sneak"
tap "Sneaking"; sleep 1
absent "Sneaking"
tap "Inv"; sleep 2
tap "Diamond Sword"; sleep 1
tap "Lock"; sleep 1
shot "06-inv-locked"
tap "^Players"; sleep 2
shot "07-players"
# 긴 이름이 실제로 움직이는지 (왕복형), 탭을 바꾸면 그리기를 멈추는지
moved "~Tide_Runner"
f1=$(frames); sleep 5; f2=$(frames)
tap "Status"; sleep 2
f3=$(frames); sleep 5; f4=$(frames)
note "5초 동안 그린 화면 수: 접속자 탭 $((f2 - f1)), 다른 탭으로 바꾼 뒤 $((f4 - f3))"
if [ $((f4 - f3)) -ge 100 ]; then note "실패: 접속자 탭을 떠난 뒤에도 계속 그림 ($((f4 - f3)))"; fi
tap "^Players"; sleep 2

# ---------------------------------------------------------------- 5. 차단
tap "Block"; sleep 1
shot "08a-block-confirm"
taplast "Block"; sleep 2
shot "08-blocked"
tap "Chat"; sleep 1
shot "09-chat-after-block"

# ---------------------------------------------------------------- 6. 신고 (메일 앱이 있을 때)
tap "^Players"; sleep 2
tap "Report"; sleep 1
shot "10-report"
tap "Send report"; sleep 4
shot "11-report-sent"
note "신고 보내기 뒤의 화면: $(focus)"
# 메일 앱이 열렸으면 앱으로 돌아온다 (한 번에 하나씩 — 더 누르면 앱의 "목록으로 나갈까요?" 창이 뜬다)
back_to_app
shot "11b-players-after-report"
tap "Chat"; sleep 1
shot "11c-chat-after-report"

# ---------------------------------------------------------------- 7. 채팅 줄 길게 누르기
longtap "~AFK mode is on"; sleep 1
shot "12-line-menu"
# 메일 앱이 없는 기기에서의 신고: 죽지 않고, 내용을 복사한 뒤 보낼 주소를 보여 줘야 한다
adb shell pm disable-user --user 0 com.google.android.gm > /dev/null 2>&1
tap "Report this message"; sleep 1
shot "12b-report-line"
tap "Send report"; sleep 3
shot "12c-report-no-mail-app"
note "메일 앱 없이 신고 보내기 뒤의 화면: $(focus)"
maybe "OK"
back_to_app
longtap "~AFK mode is on"; sleep 1
tap "Hide this message"; sleep 1
shot "12d-line-hidden"
longtap "~<Haneul_Fish>"; sleep 1
tap "Block the sender"; sleep 1
shot "12e-block-sender-confirm"
taplast "Block"; sleep 2
shot "12f-chat-after-block-sender"

# ---------------------------------------------------------------- 7b. 서버 메뉴 (체험 서버의 메뉴 창)
tap "Chat or /command"; sleep 1
adb shell input text "/menu"; sleep 1
tap "Send"; sleep 3
shot "12g-menu"
tap "Claim AFK reward"; sleep 1
shot "12h-menu-item"
# 체험 서버에는 자동 클릭 규칙을 만들 수 없다 (서버 설정에서 지울 수 없으므로)
absent "Auto-click rule"
tap "Click"; sleep 3
shot "12i-menu-clicked"

# ---------------------------------------------------------------- 8. 홈 → 화면 끄기 → 다시 열기
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell input keyevent KEYCODE_SLEEP
sleep 5
adb shell input keyevent KEYCODE_WAKEUP
sleep 1
adb shell wm dismiss-keyguard
adb shell input keyevent 82
sleep 1
note "화면을 껐다 켠 뒤의 잠수 서비스: $(service | tr '\n' ' ')"
adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 3
shot "13-still-afk"
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null
sleep 3
shot "13b-list-afk"
tap "Disconnect"
sleep 3
shot "14-disconnected"
note "끊은 뒤의 잠수 서비스: $(service | tr '\n' ' ')"

# ---------------------------------------------------------------- 9. 설정: 차단한 사용자
tap "⚙ Settings"; sleep 2
# 알림 (2.13.0): 스위치 둘과 시험 알림. 웹과 연결하지 않은 폰이라 구글을 거치지 않고 바로 뜬다
find_tap "Send a test alert"; sleep 2
present "Whisper alerts"
present "Death alerts"
absent "alerts for cloud AFK"
alerts=$(adb shell dumpsys notification --noredact 2>/dev/null | python3 tools/screenshots/alerts.py)
case "$alerts" in *"whisper|Test alert|"*) note "있음 확인: 시험 알림";; *) note "실패: 시험 알림이 뜨지 않음 ($alerts)";; esac
shot "14b-settings-alerts"
sleep 6 # 위에서 내려온 알림이 사라질 때까지
find_tap "Unblock"; sleep 2
shot "15-settings-after-unblock"
adb shell input keyevent KEYCODE_BACK; sleep 2

# ---------------------------------------------------------------- 10. 체험 서버 설정 → 지우기 → 설정에서 다시 추가
longtap "Demo server"; sleep 2
shot "16-demo-editor"
tap "Save"; sleep 2
longtap "Demo server"; sleep 2
tap "Delete this server"; sleep 1
taplast "Delete"; sleep 2
shot "17-list-after-delete"
tap "⚙ Settings"; sleep 2
find_tap "Add demo server"; sleep 2
shot "18-settings-demo-added"
adb shell input keyevent KEYCODE_BACK; sleep 2
shot "19-list-demo-again"
tap "Start"; sleep 10
note "다시 추가한 체험 서버: $(service | tr '\n' ' ')"
shot "20-demo-again-chat"
# ---------------------------------------------------------------- 10b. 긴 채팅 (v2.7.0 검토에서 찾은 것)
# 채팅을 보내면 체험 서버가 되돌려 준 "<Jamsu_Diver> …" 한 줄이 생긴다 (2.8.3 부터 일반 채팅은 "Me: …" 줄을 남기지 않음) → 80번 보내 목록을 화면 네 장(빠른 스크롤 막대가 손가락을 받는 길이)보다 길게
tap "Chat or /command"; sleep 1
for i in $(seq 101 180); do adb shell input text "fill$i"; adb shell input keyevent KEYCODE_ENTER; sleep 0.5; done
sleep 2
present "fill180"
# (1) 검색으로 위쪽의 찾은 줄로 간 뒤 닫으면 맨 아래(최신)로 — 닫으면서 목록이 길어지면 ListView 가 옛 자리로 돌아가 새 줄도 따라가지 않던 것
tap "🔍"; sleep 1
adb shell input text "diamond"; sleep 2
absent "fill180"
tap "✕"; sleep 2
present "fill180"
shot "20b-long-chat-search-closed"
# (2) 목록 오른쪽 끝에서 시작한 스크롤이 목록을 처음 쪽으로 뛰게 하면 안 된다 — 빠른 스크롤 막대가 안 보일 때도 오른쪽 끝을 막대 자리로 잡던 것.
#     맨 아래에서 오른쪽 끝(막대가 있는 자리)을 위로 길게 끈다: 보통 스크롤이면 이미 끝이라 그대로, 막대에 잡히면 목록 처음 쪽으로 뛴다
read -r X1 Y1 X2 Y2 <<<"$($UI bounds "~<Jamsu_Diver> fill180")"
if [[ "${X2:-}" =~ ^[0-9]+$ && "${Y2:-}" =~ ^[0-9]+$ ]]; then
  note "오른쪽 끝 스크롤: 줄 $X1,$Y1 - $X2,$Y2"
  adb shell input swipe $((X2 - 20)) $(((Y1 + Y2) / 2)) $((X2 - 20)) $(((Y1 + Y2) / 2 - 900)) 500; sleep 2
  present "fill180"
else
  note "찾지 못함: 오른쪽 끝 스크롤할 줄 (<Jamsu_Diver> fill180)"
fi
shot "20c-right-edge-swipe"
adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null
sleep 3
# (3) 넓은 화면(태블릿·가로로 돌린 폰 = 서버 목록과 채팅이 두 칸)에서 뒤로 가기는 검색만 닫는다 — 예전에는 앱이 뒤로 가 버렸다
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1; sleep 4
tap "🔍"; sleep 1
present "Search chat"
shot "20d-wide-search"
adb shell input keyevent KEYCODE_BACK; sleep 2
absent "Search chat"
present "Demo server"
shot "20e-wide-back"
adb shell settings put system user_rotation 0; sleep 4
tap "Disconnect"; sleep 2

# ---------------------------------------------------------------- 10b. 건의·문의: 웹과 연결하지 않은 폰은 메일로 (7번에서 꺼 둔 메일 앱을 다시 켠다)
adb shell pm enable com.google.android.gm > /dev/null 2>&1; sleep 2
tap "About"; sleep 2
find_tap "Feedback"; sleep 2
shot "20f-feedback"
present "Link this phone with the web"
absent "Nothing sent yet"
tap "Send by email"; sleep 4
shot "20g-feedback-mail"
case "$(focus)" in
  *com.google.android.gm*) note "메일 화면 확인: $(focus)";;
  *) note "실패: 건의·문의에서 메일 앱이 열리지 않음: $(focus)";;
esac
back_to_app
tap "←"; sleep 1
maybe "Close"; sleep 1

# 앱이 죽은 적이 있는지 (여기까지의 기록으로 판정한다. 아래 11번은 일부러 죽인다)
adb logcat -d -b crash > "$OUT/crash.txt" 2>&1

# ---------------------------------------------------------------- 11. 오류 보내기
# 정보 화면에서 열리는지
tap "About"; sleep 2
find_tap "Send error report"; sleep 2
shot "21-error-report"
present "Recent errors"
present "Send by email"
tap "Delete"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2
absent "The app closed unexpectedly last time"
# 일부러 죽인다 → R8 을 거친 빌드에서도 꺼질 때의 오류가 기기에 남고(원래 처리기가 불려 앱은 실제로 꺼지고), 다시 켜면 알린다
before=$(adb shell pidof $PKG | tr -d '\r\n ')
adb shell am crash $PKG; sleep 5
after=$(adb shell pidof $PKG | tr -d '\r\n ')
if [ -z "$before" ]; then note "실패: 죽이기 전에 앱이 떠 있지 않음"
elif [ "$before" = "$after" ]; then note "실패: 일부러 죽였는데 앱이 그대로 살아 있음 (pid $before)"
else note "꺼짐 확인: pid $before → '$after'"; fi
adb logcat -d -b crash > "$OUT/crash-induced.txt" 2>&1
maybe "Close app"
adb shell am start -W -n $PKG/.MainActivity > /dev/null; sleep 6
shot "22-after-crash"
present "The app closed unexpectedly last time"
tap "View"; sleep 2
shot "23-crash-report"
present "Thread main"
present "Build "
# 메일로 보내기: 오류 전체(수천 자)를 실은 메일 화면이 열리는지 (7번에서 꺼 둔 메일 앱을 다시 켠다). 보내면 알림 줄은 사라진다
adb shell pm enable com.google.android.gm > /dev/null 2>&1; sleep 2
tap "Send by email"; sleep 4
shot "24-crash-mail"
case "$(focus)" in
  *com.google.android.gm*) note "메일 화면 확인: $(focus)";;
  *) note "실패: 오류 보내기에서 메일 앱이 열리지 않음: $(focus)";;
esac
back_to_app
sleep 2
shot "25-after-send"
absent "The app closed unexpectedly last time"
# 보낸 기록은 바로 지우지 않는다 (메일 앱에서 취소했을 수 있다): 오류 보내기 창을 다시 열면 그대로 있어 다시 보낼 수 있어야 한다
tap "About"; sleep 2
find_tap "Send error report"; sleep 2
shot "26-resend"
present "Thread main"
tap "Delete"; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2
ls -la "$OUT"
bash tools/screenshots/smoke-verdict.sh "$OUT"
