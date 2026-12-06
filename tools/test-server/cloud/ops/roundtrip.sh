#!/usr/bin/env bash
# 백업 → 되살리기 → 켜기 시험 (다른 컴퓨터로 옮기기 연습, docs/CLOUD.md 17·18번) — cloud/guide 의 backup.sh·restore.sh 를 그대로 돌린다.
# 보는 것 (24개): 옛 서버를 시험 로그인(-Djamsu.devLogin=true)으로 켜 회원 3명·키·기간 지정을 만들고 끈 뒤
#   bash -n (backup·restore·update.sh), 백업(.tar.gz.enc + .sha256, 암호화돼 있어 그냥 tar 로 안 열리고 평문 키가 안 보임),
#   되살리기(data/ 가 ledger.jsonl 까지 같음, 이미 data/ 가 있으면 --force 없이 멈춤, 변조된 백업은 sha256 에서 멈춤, 임시 폴더가 안 남음),
#   되살린 폴더로 켜서 운영자 회원 목록(기한 포함)·회원 기록·키 목록이 옛 서버와 같은지,
#   보관 개수(KEEP=2), 백업 폴더·비밀번호 파일이 없을 때 이유를 말하고 멈추는지, 쓰다 만 파일·임시 폴더가 안 남는지
# 준비: 윈도우 Git Bash (netstat·taskkill·cygpath 를 쓴다), python, openssl, curl, 빌드한 설치 폴더
#   ./gradlew -p tools/corebuild :cloud:installDist   → cloud/build/install/jamsu-cloud
#   포트 18801 이 비어 있어야 한다 (끝날 때 18801 에서 듣는 프로그램을 끈다)
# 실행: bash tools/test-server/cloud/ops/roundtrip.sh [작업 폴더]
#   작업 폴더를 안 주면 mktemp -d 로 만든다. 그 안의 work/ 는 돌릴 때마다 지우고 새로 만든다 (서버 기록 work/old/server.log·work/new/server.log)
# 끝: 항목마다 PASS/FAIL 줄, 마지막 줄 "RESULT roundtrip 통과/전체" (모두 통과면 0 으로 끝남)
set -u
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
INST=$ROOT/cloud/build/install/jamsu-cloud
WORK=${1:-$(mktemp -d)}; mkdir -p "$WORK"; WORK=$(cd "$WORK" && pwd)
W=$WORK/work
PORT=18801
[ -f "$INST/bin/jamsu-cloud" ] || { echo "빌드한 설치 폴더가 없습니다: $INST — 먼저 ./gradlew -p tools/corebuild :cloud:installDist"; exit 2; }
if netstat -ano | grep ":$PORT " | grep -q LISTENING; then echo "포트 $PORT 를 이미 쓰는 프로그램이 있습니다 — 끄고 다시 돌려 주세요"; exit 2; fi
echo "작업 폴더: $WORK"
fail=0; n=0
check() { n=$((n+1)); if [ "$2" = "0" ]; then echo "PASS $n $1"; else echo "FAIL $n $1"; fail=$((fail+1)); fi; }
killport() { local pid; pid=$(netstat -ano | grep ":$PORT " | grep LISTENING | awk '{print $5}' | head -1); [ -n "$pid" ] && taskkill //F //PID "$pid" >/dev/null 2>&1; sleep 1; return 0; }
trap killport EXIT

rm -rf "$W"; mkdir -p "$W/old" "$W/bk" "$W/new"
UUID=$(python -I -c "
import hashlib,uuid
d=bytearray(hashlib.md5(b'OfflinePlayer:Boss').digest()); d[6]=(d[6]&0x0f)|0x30; d[8]=(d[8]&0x3f)|0x80
print(uuid.UUID(bytes=bytes(d)))")
mkprops() { printf 'port=%s\nadmins=%s\nallowPrivateTargets=true\n' "$PORT" "$UUID" > "$1/cloud.properties"; }
start() { # $1 = 폴더
  (cd "$1" && JAVA_OPTS=-Djamsu.devLogin=true nohup "$INST/bin/jamsu-cloud" "$1/cloud.properties" > "$1/server.log" 2>&1 &)
  for i in $(seq 1 60); do curl -s -o /dev/null "http://127.0.0.1:$PORT/api/info" && return 0; sleep 1; done; return 1
}
api() { # method path token [json]
  curl -s -X "$1" "http://127.0.0.1:$PORT/api/$2" -H "Authorization: Bearer $3" -H 'Content-Type: application/json' ${4:+-d "$4"}
}
login() { curl -s -X POST "http://127.0.0.1:$PORT/api/login/dev" -H 'X-Jamsu: 1' -H 'Content-Type: application/json' -d "{\"name\":\"$1\",\"client\":\"app\"}" | python -I -c "import sys,json;print(json.load(sys.stdin)['token'])"; }
jget() { python -I -c "import sys,json;d=json.load(sys.stdin);print($1)"; }

mkprops "$W/old"
start "$W/old"; check "옛 서버 켜짐" $?
BOSS=$(login Boss); M1=$(login Memone); M2=$(login Memtwo)
for t in $BOSS $M1 $M2; do api POST terms "$t" '{"version":1,"age":"adult"}' >/dev/null; done
KEYS=$(api POST admin/keys "$BOSS" '{"days":30,"count":2,"sessions":2,"memo":"roundtrip"}')
K1=$(echo "$KEYS" | jget "d['keys'][0]['key']")
api POST license/redeem "$M1" "{\"key\":\"$K1\"}" >/dev/null
MID2=$(api GET admin/members "$BOSS" | jget "[m['id'] for m in d['members'] if m['name']=='Memtwo'][0]")
api POST admin/members/$MID2/set "$BOSS" '{"ref":"roundtrip-set-0001","until":1893456000000,"sessions":3,"note":"rt"}' >/dev/null
api GET admin/members "$BOSS" > "$W/members-old.json"
api GET admin/members/$MID2/ledger "$BOSS" > "$W/ledger2-old.json"
api GET admin/keys "$BOSS" > "$W/keys-old.json"
python -I -c "
import json,sys;d=json.load(open(sys.argv[1]));sys.exit(0 if len(d['members'])==3 else 1)" "$W/members-old.json"; check "시험 데이터 (회원 3명)" $?
killport

# --- 백업 ---
export INSTALL_DIR="$W/old" BACKUP_DIR="$W/bk" BACKUP_PASS_FILE="$(cygpath -m "$W")/pass.txt" KEEP=14 SERVICE=none
echo 'roundtrip-secret-pass' > "$W/pass.txt"; chmod 600 "$W/pass.txt"
for f in backup restore update; do bash -n "$ROOT/cloud/guide/$f.sh"; check "bash -n $f.sh" $?; done
bash "$ROOT/cloud/guide/backup.sh" > "$W/backup.out" 2>&1; check "backup.sh 끝남" $?
ENC=$(ls "$W"/bk/jamsu-backup-*.tar.gz.enc 2>/dev/null | head -1)
[ -n "$ENC" ] && [ -f "$ENC.sha256" ]; check "백업 파일 + .sha256" $?
[ -s "$ENC" ] && ! tar tzf "$ENC" >/dev/null 2>&1; check "백업은 암호화돼 있음(그냥 tar 로 안 열림)" $?
[ -s "$ENC" ] && ! grep -aq 'JAMSU-' "$ENC"; check "백업 안에 평문 키가 안 보임" $?

# --- 되살리기 ---
bash "$ROOT/cloud/guide/restore.sh" "$ENC" "$W/new" > "$W/restore.out" 2>&1; check "restore.sh 끝남" $?
diff -r "$W/old/data" "$W/new/data" > "$W/diff.txt" 2>&1; check "diff -r data (ledger 포함) 같음" $?
cmp -s "$W/old/data/ledger.jsonl" "$W/new/data/ledger.jsonl"; check "ledger.jsonl 같음" $?
bash "$ROOT/cloud/guide/restore.sh" "$ENC" "$W/new" > "$W/restore2.out" 2>&1; rc=$?; [ -s "$ENC" ] && [ $rc -ne 0 ] && [ -f "$W/new/data/ledger.jsonl" ]; check "이미 data/ 있으면 --force 없이 멈춤" $?
bash "$ROOT/cloud/guide/restore.sh" --force "$ENC" "$W/new" > /dev/null 2>&1 || bash "$ROOT/cloud/guide/restore.sh" "$ENC" "$W/new" --force > /dev/null 2>&1; check "--force 로 덮어쓰기" $?
cp "$ENC" "$W/bad.enc" && cp "$ENC.sha256" "$W/bad.enc.sha256" && printf 'x' >> "$W/bad.enc"
bash "$ROOT/cloud/guide/restore.sh" "$W/bad.enc" "$W/bad-out" > "$W/restore-bad.out" 2>&1; rc=$?; [ -s "$W/bad.enc" ] && [ $rc -ne 0 ] && grep -q 'sha256' "$W/restore-bad.out" && [ ! -d "$W/bad-out/data" ]; check "변조된 백업은 sha256 에서 멈춤" $?
find "${TMPDIR:-/tmp}" -maxdepth 1 -name 'jamsu-*' 2>/dev/null | grep -q .; [ $? -ne 0 ]; check "임시 폴더가 남지 않음" $?

# --- 되살린 폴더로 켜기 ---
mkprops "$W/new"
start "$W/new"; check "되살린 폴더로 켜짐" $?
api GET admin/members "$BOSS" > "$W/members-new.json"
api GET admin/members/$MID2/ledger "$BOSS" > "$W/ledger2-new.json"
api GET admin/keys "$BOSS" > "$W/keys-new.json"
cmp -s "$W/members-old.json" "$W/members-new.json"; check "운영자 회원 목록(기한 포함) 같음" $?
cmp -s "$W/ledger2-old.json" "$W/ledger2-new.json"; check "회원 기록 같음" $?
cmp -s "$W/keys-old.json" "$W/keys-new.json"; check "키 목록 같음" $?
killport

# --- 보관 개수·멈추는 경우·임시 파일 ---
touch "$W/bk/jamsu-backup-20200101-0000.tar.gz.enc" "$W/bk/jamsu-backup-20200101-0000.tar.gz.enc.sha256" "$W/bk/jamsu-backup-20200102-0000.tar.gz.enc" "$W/bk/other.txt"
KEEP=2 bash "$ROOT/cloud/guide/backup.sh" > "$W/prune.out" 2>&1
[ "$(ls "$W/bk" | grep -c 'tar.gz.enc$')" = 2 ] && [ ! -e "$W/bk/jamsu-backup-20200101-0000.tar.gz.enc.sha256" ] && [ -e "$W/bk/other.txt" ]; check "KEEP=2: 오래된 것과 .sha256 만 지움, 다른 파일은 그대로" $?
BACKUP_DIR="$W/nonexist" bash "$ROOT/cloud/guide/backup.sh" > "$W/e1.out" 2>&1; [ $? -ne 0 ] && grep -q '백업 폴더가 없습니다' "$W/e1.out"; check "백업 폴더 없으면 이유를 말하고 멈춤" $?
BACKUP_PASS_FILE="$W/none" bash "$ROOT/cloud/guide/backup.sh" > "$W/e2.out" 2>&1; [ $? -ne 0 ] && grep -q '비밀번호 파일' "$W/e2.out"; check "비밀번호 파일 없으면 이유를 말하고 멈춤" $?
[ -z "$(find "$W/bk" "$W/new" -maxdepth 1 \( -name '.jamsu-restore.*' -o -name '*.partial.*' \))" ] && [ -z "$(ls -d /tmp/jamsu-bk.* /tmp/jamsu-up.* 2>/dev/null)" ]; check "쓰다 만 파일·임시 폴더 없음" $?
echo "RESULT roundtrip $((n-fail))/$n"
[ $fail -eq 0 ]
