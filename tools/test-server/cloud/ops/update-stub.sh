#!/usr/bin/env bash
# 클라우드 서버 업데이트 스크립트(bin/update.sh) 시험 — 가짜 curl·systemctl·cp·mv 로 돌린다 (이 PC 에는 systemd 가 없다).
# 시험하는 것은 빌드한 zip 안의 bin/update.sh (원본 cloud/guide/update.sh). 가짜 GitHub 릴리스 쪽은 옆의 genpages.py 가 만든다.
# 보는 것 (13개):
#   A. 최신 cloud-N 이 릴리스 목록 2쪽에 있어도(1쪽은 앱 릴리스뿐) 찾고 2쪽까지만 요청, 새 파일로 바꾸고 data·설정은 그대로, 끄기 → 켜기 순서
#   B. 새 파일을 준비하다 cp 가 실패하면 이유를 말하고 멈춤 (서비스를 끄지 않고 옛 파일·백업도 그대로)
#   C. 끈 뒤 mv 가 실패하면 옛 파일로 되돌려 다시 켜고, 백업 파일 이름을 안내
#   D. 서비스를 다시 못 켜면 직접 켜는 명령을 안내
#   E. cloud-N 이 없거나 sha256 이 맞지 않으면 아무것도 바꾸지 않음
# 준비: 윈도우 Git Bash (cygpath·/usr/bin/cp 를 쓴다), python, unzip, sha256sum, 빌드한 zip
#   ./gradlew -p tools/corebuild :cloud:distZip   → cloud/build/distributions/jamsu-cloud.zip
# 실행: bash tools/test-server/cloud/ops/update-stub.sh [작업 폴더]
#   작업 폴더를 안 주면 mktemp -d 로 만든다. 그 안의 upd/ 는 돌릴 때마다 지우고 새로 만들며, 경우별 출력 사본 upd-A.txt … upd-D.txt 를 남긴다
# 끝: 항목마다 PASS/FAIL 줄, 마지막 줄 "RESULT updatestub 통과/전체" (모두 통과면 0 으로 끝남)
set -u
HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
ROOT=$(cd "$HERE/../../../.." && pwd)
WORK=${1:-$(mktemp -d)}; mkdir -p "$WORK"; WORK=$(cd "$WORK" && pwd)
ZIP=$ROOT/cloud/build/distributions/jamsu-cloud.zip
[ -f "$ZIP" ] || { echo "빌드한 zip 이 없습니다: $ZIP — 먼저 ./gradlew -p tools/corebuild :cloud:distZip"; exit 2; }
echo "작업 폴더: $WORK"
U=$WORK/upd; PASSF=$(cygpath -m "$U")/inst/backup.pass
n=0; fail=0
check() { n=$((n+1)); if [ "$2" = "0" ]; then echo "PASS $n $1"; else echo "FAIL $n $1"; fail=$((fail+1)); fi; }
rm -rf "$U"; mkdir -p "$U/stub" "$U/rel" "$U/bk"
cp "$ZIP" "$U/rel/"; (cd "$U/rel" && sha256sum jamsu-cloud.zip > jamsu-cloud.zip.sha256)
cp "$U/rel/jamsu-cloud.zip.sha256" "$U/rel/good.sha256"
# 실제 크기의 가짜 GitHub 쪽 (각 300KB 이상): 1쪽 = build-N 만, 2쪽 = build-N + cloud-12, cloud-3. 작은 쪽으로는 SIGPIPE 가 안 생겨 놓치기 쉽다
python -I "$(cygpath -m "$HERE")/genpages.py" "$(cygpath -m "$U")"
[ "$(wc -c < "$U/page1.json")" -ge 300000 ] && [ "$(wc -c < "$U/page2.json")" -ge 300000 ]; check "가짜 쪽 크기 300KB 이상" $?
cat > "$U/stub/curl" <<EOS
#!/usr/bin/env bash
out=""; url=""
while [ \$# -gt 0 ]; do case "\$1" in -o) out="\$2"; shift 2;; -*) shift;; *) url="\$1"; shift;; esac; done
echo "\$url" >> "$U/curl.log"
case "\$url" in
  *releases?per_page=100\&page=1) cat "$U/page1.json";;
  *releases?per_page=100\&page=2) if [ -n "\${STUB_NONE:-}" ]; then cat "$U/page2none.json"; else cat "$U/page2.json"; fi;;
  *releases?per_page=100\&page=*) printf '[]';;
  *cloud-12/jamsu-cloud.zip.sha256) cp "$U/rel/jamsu-cloud.zip.sha256" "\$out";;
  *cloud-12/jamsu-cloud.zip) cp "$U/rel/jamsu-cloud.zip" "\$out";;
  *) echo "unexpected \$url" >&2; exit 22;;
esac
EOS
cat > "$U/stub/systemctl" <<EOS
#!/usr/bin/env bash
echo "systemctl \$*" >> "$U/systemctl.log"; [ "\$1" = "--no-pager" ] && echo "stub active (running)"; exit 0
EOS
cat > "$U/stub/cp" <<EOS
#!/usr/bin/env bash
if [ -n "\${STUB_CP_FAIL:-}" ]; then for a in "\$@"; do case "\$a" in *.new) echo "cp: stub 디스크 부족" >&2; exit 1;; esac; done; fi
exec /usr/bin/cp "\$@"
EOS
cat > "$U/stub/mv" <<EOS
#!/usr/bin/env bash
if [ -n "\${STUB_MV_FAIL:-}" ]; then for a in "\$@"; do case "\$a" in *"\$STUB_MV_FAIL") echo "mv: stub 권한 없음" >&2; exit 1;; esac; done; fi
exec /usr/bin/mv "\$@"
EOS
chmod +x "$U"/stub/*
fresh() { rm -rf "$U/inst" "$U/bk"; mkdir -p "$U/bk" "$U/x"; unzip -q "$U/rel/jamsu-cloud.zip" -d "$U/x"; mv "$U/x/jamsu-cloud" "$U/inst"; rmdir "$U/x"
  echo OLD > "$U/inst/lib/old-marker.txt"; echo OLDREADME > "$U/inst/README.txt"; mkdir -p "$U/inst/data"; echo '{"x":1}' > "$U/inst/data/keys.json"
  echo 'port=1' > "$U/inst/cloud.properties"; echo pw > "$U/inst/backup.pass"; printf 'BACKUP_DIR=%s\n' "$U/bk" > "$U/inst/ops.env"; : > "$U/systemctl.log"; : > "$U/curl.log"; cp "$U/rel/good.sha256" "$U/rel/jamsu-cloud.zip.sha256"; }
# 윈도우는 실행 중인 스크립트가 든 폴더의 이름을 못 바꾸므로(리눅스는 가능) 스크립트 복사본을 설치 폴더 밖에서 돌린다
run() { mkdir -p "$U/runner"; cp "$U/inst/bin/update.sh" "$U/runner/update.sh"; PATH="$U/stub:$PATH" INSTALL_DIR="$U/inst" BACKUP_PASS_FILE="$PASSF" bash "$U/runner/update.sh" > "$U/out.txt" 2>&1; echo $?; }
leftovers() { ls -d "$U"/inst/*.new "$U"/inst/*.old 2>/dev/null | wc -l; }

# A: cloud-N 이 2쪽에 있음 (1쪽은 앱 릴리스뿐)
fresh; rc=$(run); cp "$U/out.txt" "$WORK/upd-A.txt"
[ "$rc" = 0 ] && grep -q '받을 릴리스: cloud-12' "$U/out.txt"; check "A: cloud-N 이 2쪽에 있어도 찾음" $?
grep -c 'page=' "$U/curl.log" | grep -q '^2$'; check "A: 2쪽까지만 요청(찾으면 멈춤)" $?
[ ! -e "$U/inst/lib/old-marker.txt" ] && [ "$(cat "$U/inst/data/keys.json")" = '{"x":1}' ] && [ -f "$U/inst/cloud.properties" ] && [ -f "$U/inst/ops.env" ] && [ "$(leftovers)" = 0 ]; check "A: 새 파일로 바뀜, data·설정 그대로, .new/.old 정리됨" $?
[ "$(sed -n '1p;2p' "$U/systemctl.log" | tr '\n' ' ')" = "systemctl stop jamsu-cloud systemctl start jamsu-cloud " ]; check "A: stop -> start 순서" $?
# B: 준비 단계에서 cp 실패 -> 서비스를 끄지 않음
fresh; rc=$(STUB_CP_FAIL=1 run); cp "$U/out.txt" "$WORK/upd-B.txt"
[ "$rc" != 0 ] && grep -q '새 파일을 준비하지 못했습니다' "$U/out.txt"; check "B: cp 실패 -> 이유를 말하고 멈춤" $?
[ ! -s "$U/systemctl.log" ] && [ -e "$U/inst/lib/old-marker.txt" ] && [ "$(cat "$U/inst/README.txt")" = OLDREADME ] && [ "$(leftovers)" = 0 ] && [ -z "$(ls "$U/bk")" ]; check "B: 서비스 안 끔·옛 파일 그대로·.new 없음·백업도 안 만듦" $?
# C: 끈 뒤 mv 실패 -> 되돌림 + 안내 + 다시 켜기
fresh; rc=$(STUB_MV_FAIL=lib.new run); cp "$U/out.txt" "$WORK/upd-C.txt"
[ "$rc" != 0 ] && grep -q '서비스를 끈 뒤 파일을 바꾸거나 켜는 중 오류' "$U/out.txt" && grep -q 'jamsu-backup-.*tar.gz.enc' "$U/out.txt" && grep -q '옛 버전으로 되돌려 서비스를 다시 켰습니다' "$U/out.txt"; check "C: 실패 안내(백업 파일 이름·되돌림) 출력" $?
[ -e "$U/inst/lib/old-marker.txt" ] && [ "$(cat "$U/inst/README.txt")" = OLDREADME ] && [ -x "$U/inst/bin/jamsu-cloud" ] && [ "$(leftovers)" = 0 ]; check "C: 옛 bin·lib·README 로 되돌려짐, .new/.old 없음" $?
[ "$(tr '\n' ' ' < "$U/systemctl.log")" = "systemctl stop jamsu-cloud systemctl start jamsu-cloud " ]; check "C: 끈 뒤 되돌리고 다시 켬" $?
# D: 서비스를 못 켜는 경우 -> 직접 켜는 명령 안내
fresh; cat > "$U/stub/systemctl" <<EOS
#!/usr/bin/env bash
echo "systemctl \$*" >> "$U/systemctl.log"; [ "\$1" = "start" ] && exit 1; exit 0
EOS
rc=$(run); cp "$U/out.txt" "$WORK/upd-D.txt"
[ "$rc" != 0 ] && grep -q 'sudo systemctl start jamsu-cloud' "$U/out.txt"; check "D: 켜기 실패 -> 직접 켜는 명령 안내" $?
# E: cloud-N 이 없음 / sha256 불일치
fresh; rc=$(STUB_NONE=1 run); [ "$rc" != 0 ] && grep -q 'cloud-N 릴리스를 찾지 못했습니다' "$U/out.txt" && [ ! -s "$U/systemctl.log" ]; check "E: cloud-N 없으면 분명한 오류" $?
cat > "$U/stub/systemctl" <<EOS
#!/usr/bin/env bash
echo "systemctl \$*" >> "$U/systemctl.log"; exit 0
EOS
fresh; echo "0000000000000000000000000000000000000000000000000000000000000000  jamsu-cloud.zip" > "$U/rel/jamsu-cloud.zip.sha256"; rc=$(run)
[ "$rc" != 0 ] && grep -q 'sha256 이 맞지 않습니다' "$U/out.txt" && [ ! -s "$U/systemctl.log" ] && [ -e "$U/inst/lib/old-marker.txt" ]; check "E: sha256 불일치 -> 아무것도 안 바꿈" $?
echo "RESULT updatestub $((n-fail))/$n"; [ $fail -eq 0 ]
