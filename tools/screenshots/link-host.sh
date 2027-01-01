#!/usr/bin/env bash
# 웹과 연결 눌러 보기(link.sh)의 PC 쪽을 띄운다: 시험 MC 서버 넷 + 가짜 구글 푸시 + 시험용 클라우드 + 웹 계정과 서버 두 개(link-web.js setup). 띄운 것은 그대로 둔다
#   link-host.sh <기록 폴더>
# 미리 필요한 것: ./gradlew -p tools/corebuild :cloud:installDist, tools/test-server 에서 npm install,
#                 10.0.2.2 를 이 PC 의 주소로 (에뮬레이터에서 PC 는 10.0.2.2 — 앱과 클라우드가 같은 주소로 적어야 같은 서버로 본다)
set -eu
OUT=$1
HERE=$(cd "$(dirname "$0")/../.." && pwd)
mkdir -p "$OUT/cloud"
cat > "$OUT/cloud/cloud.properties" <<P
port=18787
bind=127.0.0.1
premiumMode=open
allowPrivateTargets=true
# 건의·문의에 답하는 운영자: 시험 닉네임 WebAdmin (link-web.js reply)
admins=50776f19-f0ac-31b6-a819-3ca65b299bb5
P
cd "$HERE/tools/test-server"
HOST=0.0.0.0 nohup node server.js 1.21.4 25565 walk > "$OUT/srv-pair.log" 2>&1 &
HOST=0.0.0.0 nohup node server.js 1.21.4 25566 stay > "$OUT/srv-phone.log" 2>&1 &
HOST=0.0.0.0 nohup node server.js 1.21.4 25567 npc > "$OUT/srv-npc.log" 2>&1 &
HOST=0.0.0.0 nohup node server.js 1.21.4 25568 door > "$OUT/srv-web.log" 2>&1 &
cd "$HERE"
nohup node tools/screenshots/link-web.js google > "$OUT/google.log" 2>&1 &
JAVA_OPTS="-Djamsu.devLogin=true -Djamsu.googleUrl=http://127.0.0.1:18786" nohup cloud/build/install/jamsu-cloud/bin/jamsu-cloud "$OUT/cloud/cloud.properties" > "$OUT/cloud.log" 2>&1 &
for _ in $(seq 60); do
  if curl -s -o /dev/null http://127.0.0.1:18787/api/info; then
    node tools/screenshots/link-web.js setup
    node tools/screenshots/link-web.js servers
    exit 0
  fi
  sleep 1
done
echo "클라우드가 켜지지 않음"
tail -n 30 "$OUT/cloud.log"
exit 1
