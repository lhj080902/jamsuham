#!/usr/bin/env bash
# 잠수크래프트 클라우드 — 백업(backup.sh 가 만든 .tar.gz.enc)을 되살립니다.
#   사용법: restore.sh <백업 파일> <되살릴 폴더> [--force]
#   <되살릴 폴더>/data 에 풉니다. 이미 data 가 있으면 --force 없이는 멈추고, --force 면 옛 것을 data.replaced-<시각> 으로 옮겨 둡니다 (지우지 않음).
#   백업 파일 옆의 .sha256 이 맞는지 먼저 확인하고, 비밀번호는 $BACKUP_PASS_FILE (backup.sh 와 같은 파일) 로 읽습니다.
set -euo pipefail

INSTALL_DIR="${INSTALL_DIR:-/opt/jamsu-cloud}"
SERVICE="${SERVICE:-jamsu-cloud}"
REPO="${REPO:-lhj080902/jamsuham}"
BACKUP_DIR="${BACKUP_DIR:-/mnt/backup/jamsu}"
BACKUP_PASS_FILE="${BACKUP_PASS_FILE:-$INSTALL_DIR/backup.pass}"
KEEP="${KEEP:-14}"
if [ -f "$INSTALL_DIR/ops.env" ]; then . "$INSTALL_DIR/ops.env"; fi

die() { echo "[되살리기 실패] $*" >&2; exit 1; }
FORCE=0; ARGS=()
for a in "$@"; do if [ "$a" = "--force" ]; then FORCE=1; else ARGS+=("$a"); fi; done
[ "${#ARGS[@]}" -eq 2 ] || die "사용법: restore.sh <백업 파일> <되살릴 폴더> [--force]"
FILE="${ARGS[0]}"; TARGET="${ARGS[1]}"

command -v openssl >/dev/null || die "openssl 이 없습니다 (sudo apt install openssl)"
[ -f "$FILE" ] || die "백업 파일이 없습니다: $FILE"
[ -f "$FILE.sha256" ] || die "확인 파일이 없습니다: $FILE.sha256 (백업 파일과 같은 폴더에 두세요)"
[ -s "$BACKUP_PASS_FILE" ] || die "비밀번호 파일이 없거나 비어 있습니다: $BACKUP_PASS_FILE (백업할 때 쓴 비밀번호 한 줄을 적고 chmod 600 하세요. 다른 파일이면 BACKUP_PASS_FILE=... 로 지정)"

# 1) 파일이 그대로인지 (복호화하기 전에)
WANT="$(awk '{print $1; exit}' "$FILE.sha256")"
GOT="$(sha256sum "$FILE" | awk '{print $1}')"
[ -n "$WANT" ] && [ "$WANT" = "$GOT" ] || die "sha256 이 맞지 않습니다 (파일이 깨졌거나 바뀌었습니다). 되살리지 않습니다"

mkdir -p "$TARGET"
if [ -e "$TARGET/data" ] && [ "$FORCE" -ne 1 ]; then
  die "$TARGET/data 가 이미 있습니다. 덮어쓰려면 --force 를 붙이세요 (옛 것은 data.replaced-<시각> 으로 옮겨 둡니다)"
fi

# 2) 대상 폴더 안의 임시 폴더로 풀기 (같은 디스크라 마지막에 이름만 바꿈). 풀린 평문은 어떻게 끝나든 지웁니다
STAGE="$(mktemp -d "$TARGET/.jamsu-restore.XXXXXX")"
cleanup() { rm -rf "$STAGE"; }
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
umask 077
if ! openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$BACKUP_PASS_FILE" -in "$FILE" | tar xzf - --no-same-owner -C "$STAGE"; then
  die "복호화하지 못했습니다 (비밀번호가 백업할 때와 다르거나 파일이 깨졌습니다)"
fi
[ -d "$STAGE/data" ] || die "백업 안에 data 폴더가 없습니다"

if [ -e "$TARGET/data" ]; then
  OLD="$TARGET/data.replaced-$(date +%Y%m%d-%H%M%S)"
  mv "$TARGET/data" "$OLD"
  echo "옛 data 는 $OLD 로 옮겨 두었습니다 (필요 없으면 직접 지우세요)"
fi
mv "$STAGE/data" "$TARGET/data"

# 소유자: 백업 안의 숫자 uid 를 따르지 않고(--no-same-owner) 되살리는 사람의 것이 됩니다. root 로 실행했다면 서비스 계정이 data 를 쓸 수 있게
# 되살릴 폴더의 소유자로 맞춥니다 (새 컴퓨터에서는 jamsu 의 uid 가 옛 컴퓨터와 다를 수 있음). 폴더 소유자가 root 면 맞출 수 없으니 안내만 합니다
if [ "$(id -u)" = "0" ]; then
  OWNER="$(stat -c '%u:%g' "$TARGET")"
  if [ "$OWNER" = "0:0" ]; then
    echo "[주의] $TARGET 의 소유자가 root 입니다. 서비스 계정이 data 를 쓸 수 있게 직접 맞추세요:  sudo chown -R jamsu $TARGET"
  else
    chown -R "$OWNER" "$TARGET/data" || die "data 의 소유자를 바꾸지 못했습니다: sudo chown -R jamsu $TARGET/data"
    echo "data 의 소유자를 $TARGET 의 소유자($OWNER)로 맞췄습니다"
  fi
else
  echo "소유자: 지금 계정($(id -un))입니다. 서비스를 다른 계정(예: jamsu)으로 돌린다면 sudo -u jamsu 로 실행했어야 합니다 — 아니면:  sudo chown -R jamsu $TARGET/data"
fi

echo "[되살리기 완료] $TARGET/data"
echo
echo "다음 순서로 켜세요:"
echo "  1) 이 컴퓨터에 같은 버전의 프로그램(jamsu-cloud.zip 의 cloud-N)을 설치하고, cloud.properties(publicUrl·admins 등)를 옛 컴퓨터의 것과 같게 둡니다."
echo "  2) 켭니다. 켜질 때 서버가 이용 기간을 기록 파일(ledger.jsonl)에 맞춰 줍니다."
echo "  3) **옛 컴퓨터는 켜지 마세요.** 두 곳에서 같은 데이터로 동시에 돌리면 같은 마인크래프트 계정이 서로 튕겨 내고 이용 기간·키가 갈라집니다."
