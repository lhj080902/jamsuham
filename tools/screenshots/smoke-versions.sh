#!/usr/bin/env bash
# 다른 버전 서버 접속 확인: R8 을 거친 Play 판 release 빌드가 버전 변환(ViaVersion·ViaBackwards)을 거쳐 접속하는지.
# 체험 서버는 앱과 같은 1.21.4 라 변환을 타지 않으므로 따로 본다. GitHub Actions(smoke.yml 의 versions 작업)의 에뮬레이터 안에서 돈다.
# 미리 필요한 것: JAMSUHAM_SCREENSHOTS=true 로 빌드한 Play 판 release APK (Screenshots.kt 가 시험 계정·시험 서버 3개를 넣음, 화면은 한국어),
#                 PC 쪽에 시험 서버 `node server.js <버전> <포트> sneak` — 25565 = 1.8.8 (옛 서버 → ViaVersion), 25567 = 26.1 (새 서버 → ViaBackwards)
# 결과: shots/versions/*.png, log.txt, crash.txt. 끝에 smoke-verdict.sh 가 판정한다 (smoke.sh 와 같은 규칙)
set -u
OUT=shots/versions
PKG=kr.jamsuham.app
APK=app/build/outputs/apk/play/release/app-play-release.apk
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
service() { adb shell dumpsys activity services $PKG 2>/dev/null | tr -d '\r' | grep -E "ServiceRecord|isForeground" | head -4; }
# join <tap|taplast> <이름> — 목록의 첫(tap)·마지막(taplast) 서버에 접속해 서버가 보낸 채팅(READY)까지 보이는지 본다
join() {
  $UI "$1" "시작" | tee -a "$LOG"
  local i seen=""
  for i in 1 2 3 4 5 6 7 8 9 10 11 12 13 14 15 16 17 18; do # 길어야 90초: 접속 + 변환 자료 읽기 + 서버 채팅
    sleep 5
    seen=$($UI texts)
    if echo "$seen" | grep -q "READY"; then break; fi
  done
  shot "$2"
  if service | grep -q "isForeground=true"; then note "isForeground=true 확인"; else note "찾지 못함: isForeground=true ($2)"; fi
  if echo "$seen" | grep -q "서버에 들어갔습니다"; then note "접속 확인: $2"; else note "실패: 접속하지 못함 ($2)"; fi
  if echo "$seen" | grep -q "READY"; then note "서버 채팅 확인: $2"; else note "실패: 서버가 보낸 채팅이 안 보임 ($2)"; fi
  adb shell am start -W -n $PKG/.MainActivity --activity-clear-top > /dev/null
  sleep 3
  tap "끊기"
  sleep 3
}

adb root > /dev/null 2>&1; sleep 2; adb wait-for-device
adb shell settings put secure show_ime_with_hard_keyboard 0
adb install -r "$APK"
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb logcat -c

adb shell am start -W -n $PKG/.MainActivity > /dev/null
sleep 10 # 서버 목록의 서버 정보 받기
shot "01-list"
join tap "02-server-1.8.8"
join taplast "03-server-26.1"

adb logcat -d -b crash > "$OUT/crash.txt" 2>&1
ls -la "$OUT"
bash tools/screenshots/smoke-verdict.sh "$OUT"
