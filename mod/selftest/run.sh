#!/usr/bin/env bash
# 잠수크래프트 모드를 실제 게임에 넣어 한 번 돌린다: 진짜 jamsu-cloud + 바닐라 서버 + 클라이언트(가상 화면).
# CI(.github/workflows/jamsu-mod.yml, 우분투)에서만 쓴다. 사람이 쓰는 PC 에서는 돌리지 않는다.
#   run.sh <마인크래프트 버전> <mod 안의 폴더 (mc-…)> <jamsu-cloud 폴더> <결과 폴더>
# 결과 폴더: result.txt(시험용 모드가 적음, 마지막 줄 "RESULT selftest N/N"), 화면 사진, cloud.log, server.log, game.log
set -euo pipefail

MC="$1"
DIR="$(cd "$(dirname "$0")/../$2" && pwd)"
CLOUD="$(cd "$3" && pwd)"
mkdir -p "$4"
OUT="$(cd "$4" && pwd)"
WORK="$(mktemp -d)"
# 시험 계정 (비정품 이름 접속). 클라우드의 닉네임 시험 로그인과 게임의 비정품 이름이 같은 UUID 가 된다
NAME=SelfTest
CLOUD_PORT=18787
MC_PORT=25565

PIDS=()
finish() {
  for p in "${PIDS[@]}"; do kill "$p" 2>/dev/null || true; done
}
trap finish EXIT

# 로그에 이 글이 나올 때까지 기다린다: wait_log <파일> <글> <초>
wait_log() {
  for _ in $(seq "$3"); do
    grep -qF "$2" "$1" 2>/dev/null && return 0
    sleep 1
  done
  echo "::error::'$2' 이(가) $3초 안에 나오지 않았습니다 ($1)"
  tail -40 "$1" || true
  return 1
}

# ---- 바닐라 서버 (모장에서 받아 sha1 확인)
mkdir -p "$WORK/server" "$WORK/cloud"
python3 - "$MC" "$WORK/server/server.jar" <<'PY'
import hashlib, json, sys, urllib.request
mc, out = sys.argv[1:]
get = lambda url: urllib.request.urlopen(url, timeout=120).read()
versions = json.loads(get("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"))["versions"]
server = json.loads(get(next(v["url"] for v in versions if v["id"] == mc)))["downloads"]["server"]
data = get(server["url"])
assert hashlib.sha1(data).hexdigest() == server["sha1"], "server.jar 의 sha1 이 다릅니다"
open(out, "wb").write(data)
PY
echo "eula=true" > "$WORK/server/eula.txt"
# 26.x 는 화이트리스트가 기본으로 켜져 있다
cat > "$WORK/server/server.properties" <<EOP
online-mode=false
enforce-secure-profile=false
white-list=false
enforce-whitelist=false
server-ip=127.0.0.1
server-port=$MC_PORT
level-type=minecraft\:flat
difficulty=peaceful
gamemode=creative
spawn-protection=0
view-distance=4
simulation-distance=4
max-tick-time=-1
EOP
(cd "$WORK/server" && exec java -Xmx1G -jar server.jar nogui) > "$OUT/server.log" 2>&1 < /dev/null &
PIDS+=($!)

# ---- 클라우드 (시험 계정이 주인 — 운영 탭까지 보려고)
ADMIN="$(python3 -c 'import hashlib, sys, uuid
d = bytearray(hashlib.md5(("OfflinePlayer:" + sys.argv[1]).encode()).digest())
d[6] = d[6] & 0x0f | 0x30; d[8] = d[8] & 0x3f | 0x80
print(uuid.UUID(bytes=bytes(d)))' "$NAME")"
cat > "$WORK/cloud/cloud.properties" <<EOP
port=$CLOUD_PORT
premiumMode=open
allowPrivateTargets=true
admins=$ADMIN
EOP
JAVA_HOME="${JAVA_HOME_17_X64:-${JAVA_HOME:-}}" JAVA_OPTS="-Djamsu.devLogin=true" \
  bash "$CLOUD/bin/jamsu-cloud" "$WORK/cloud/cloud.properties" > "$OUT/cloud.log" 2>&1 < /dev/null &
PIDS+=($!)

wait_log "$OUT/cloud.log" "http://" 60
wait_log "$OUT/server.log" "Done (" 180

# ---- 게임. 시험용 모드가 끝나면 스스로 게임을 끈다
cd "$DIR"
LIBGL_ALWAYS_SOFTWARE=1 xvfb-run -a -s "-screen 0 1280x720x24" ../gradlew runSelfTest --console=plain \
  "-Pminecraft_version=$MC" "-PselftestName=$NAME" "-PselftestOut=$OUT" \
  "-PselftestServer=http://127.0.0.1:$CLOUD_PORT" "-PselftestJoin=127.0.0.1:$MC_PORT" 2>&1 | tee "$OUT/game.log" || true

# 시험이 아예 돌지 않았는데 성공으로 끝나는 일을 막는다
cat "$OUT/result.txt"
grep -qE '^RESULT selftest ([0-9]+)/\1$' "$OUT/result.txt"
# 토큰과 연결 코드는 어떤 기록에도 남지 않아야 한다 (시험용 모드가 쓴 값들을 secrets.txt 에 적어 준다)
if [ -s "$OUT/secrets.txt" ]; then
  if grep -rlFf "$OUT/secrets.txt" "$OUT"/*.log "$DIR"/build/selftest/logs 2>/dev/null; then
    echo "::error::기록에 토큰이나 연결 코드가 남았습니다"
    exit 1
  fi
  rm "$OUT/secrets.txt"
fi
