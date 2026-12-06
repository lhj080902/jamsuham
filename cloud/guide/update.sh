#!/usr/bin/env bash
# 잠수크래프트 클라우드 — 최신 cloud-N 릴리스로 업데이트합니다 (노트북 운영용, systemd 서비스 기준).
#   순서: 최신 릴리스 찾기 → jamsu-cloud.zip 과 .sha256 받아 확인 → backup.sh → 서비스 끄기 → bin·lib·README.txt·ASK-CLAUDE.txt·docs 만 바꿈 → 서비스 켜기
#   cloud.properties · data/ · backup.pass · ops.env 는 건드리지 않습니다. 서비스를 다루므로 sudo 로 (또는 서비스 계정으로 systemctl 권한이 있는 채로) 실행하세요.
set -euo pipefail

INSTALL_DIR="${INSTALL_DIR:-/opt/jamsu-cloud}"
SERVICE="${SERVICE:-jamsu-cloud}"
REPO="${REPO:-lhj080902/jamsuham}"
BACKUP_DIR="${BACKUP_DIR:-/mnt/backup/jamsu}"
BACKUP_PASS_FILE="${BACKUP_PASS_FILE:-$INSTALL_DIR/backup.pass}"
KEEP="${KEEP:-14}"
if [ -f "$INSTALL_DIR/ops.env" ]; then . "$INSTALL_DIR/ops.env"; fi
export INSTALL_DIR SERVICE REPO BACKUP_DIR BACKUP_PASS_FILE KEEP

die() { echo "[업데이트 실패] $*" >&2; exit 1; }

# 실행 중에 이 파일(bin/update.sh)이 새 파일로 바뀌어도 안전하도록 전체를 함수 하나로 두고 끝에서 바로 나갑니다
ITEMS="bin lib docs README.txt ASK-CLAUDE.txt"
BACKUP_FILE=""

# 서비스를 끈 뒤에 하는 일: 미리 준비해 둔 .new 를 제자리로 바꾸고 켠다. 어느 단계든 실패하면 1 (set -e 에 기대지 않고 직접 확인)
swap_and_start() {
  local item
  echo "서비스를 끕니다: $SERVICE"
  systemctl stop "$SERVICE" || return 1
  for item in $ITEMS; do
    rm -rf "${INSTALL_DIR:?}/$item.old"
    if [ -e "$INSTALL_DIR/$item" ]; then mv "$INSTALL_DIR/$item" "$INSTALL_DIR/$item.old" || return 1; fi
    if [ -e "$INSTALL_DIR/$item.new" ]; then mv "$INSTALL_DIR/$item.new" "$INSTALL_DIR/$item" || return 1; fi
  done
  echo "서비스를 켭니다"
  systemctl start "$SERVICE" || return 1
}

# 서비스를 끈 뒤에 실패했을 때: 옛 파일을 되돌리고 가능하면 서비스를 다시 켜서, 무엇이 일어났고 무엇을 하면 되는지 알려 준다
fail_after_stop() {
  local item
  echo >&2
  echo "[업데이트 실패] 서비스를 끈 뒤 파일을 바꾸거나 켜는 중 오류가 났습니다 (디스크 공간·권한을 확인하세요)." >&2
  for item in $ITEMS; do
    if [ -e "$INSTALL_DIR/$item.old" ]; then
      rm -rf "${INSTALL_DIR:?}/$item"
      mv "$INSTALL_DIR/$item.old" "$INSTALL_DIR/$item" || echo "  되돌리지 못한 항목: $item (옛 것은 $INSTALL_DIR/$item.old)" >&2
    fi
  done
  if [ -x "$INSTALL_DIR/bin/jamsu-cloud" ] && systemctl start "$SERVICE"; then
    echo "  옛 버전으로 되돌려 서비스를 다시 켰습니다. 데이터(data/)는 건드리지 않았습니다." >&2
  else
    echo "  서비스가 꺼져 있을 수 있습니다. 원인을 고친 뒤 직접 켜세요:  sudo systemctl start $SERVICE" >&2
    echo "  상태 확인:  sudo systemctl status $SERVICE   /   journalctl -u $SERVICE -n 50 --no-pager" >&2
  fi
  echo "  업데이트 직전 백업: ${BACKUP_FILE:-$BACKUP_DIR 안의 가장 새 jamsu-backup-*.tar.gz.enc}  (되살리기: docs/CLOUD.md 17번, bin/restore.sh)" >&2
  exit 1
}

main() {
  for c in curl unzip sha256sum systemctl; do command -v "$c" >/dev/null || die "$c 이 없습니다"; done
  [ -x "$INSTALL_DIR/bin/jamsu-cloud" ] || die "설치 폴더가 아닙니다: $INSTALL_DIR (INSTALL_DIR 을 확인하세요)"

  echo "최신 클라우드 릴리스를 찾습니다 ($REPO)"
  # 앱의 build-N 릴리스와 섞이지 않게 cloud-N 만 봅니다. 목록은 최신이 먼저이고, 앱 릴리스가 많이 쌓였을 수 있어 100개씩 최대 5쪽까지 훑어 처음 나온 것을 씁니다
  TAG=""
  for page in 1 2 3 4 5; do
    LIST="$(curl -fsSL "https://api.github.com/repos/$REPO/releases?per_page=100&page=$page")" || die "릴리스 목록을 받지 못했습니다 (인터넷 연결·REPO=$REPO 확인)"
    # 주의: pipefail 아래에서 일찍 끝나는 읽는 쪽(grep -q, head)을 파이프 뒤에 두면 쓰는 쪽이 SIGPIPE(141)로 죽어 큰 쪽에서 오작동한다.
    # 그래서 읽는 쪽이 끝까지 읽는 것만 쓰고(sed 는 전부 읽음), 있는지 없는지는 case 로 본다
    TAG="$(grep -o '"tag_name": *"cloud-[0-9][0-9]*"' <<<"$LIST" | sed -n '1s/.*"\(cloud-[0-9][0-9]*\)"$/\1/p' || true)"
    if [ -n "$TAG" ]; then break; fi
    case "$LIST" in *'"tag_name"'*) ;; *) break ;; esac   # 더 이상 릴리스가 없다
  done
  [ -n "$TAG" ] || die "cloud-N 릴리스를 찾지 못했습니다 (인터넷 연결·REPO=$REPO 확인)"
  echo "받을 릴리스: $TAG"

  WORK="$(mktemp -d "${TMPDIR:-/tmp}/jamsu-up.XXXXXX")"
  cleanup() {
    rm -rf "$WORK"
    for item in $ITEMS; do rm -rf "${INSTALL_DIR:?}/$item.new"; done
  }
  trap cleanup EXIT
  trap 'exit 130' INT TERM HUP
  BASE="https://github.com/$REPO/releases/download/$TAG"
  curl -fsSL -o "$WORK/jamsu-cloud.zip" "$BASE/jamsu-cloud.zip" || die "jamsu-cloud.zip 을 받지 못했습니다"
  curl -fsSL -o "$WORK/jamsu-cloud.zip.sha256" "$BASE/jamsu-cloud.zip.sha256" || die "jamsu-cloud.zip.sha256 을 받지 못했습니다"
  ( cd "$WORK" && sha256sum -c jamsu-cloud.zip.sha256 ) || die "sha256 이 맞지 않습니다. 파일을 바꾸지 않았습니다"

  unzip -q "$WORK/jamsu-cloud.zip" -d "$WORK/new" || die "압축을 풀지 못했습니다 (디스크 공간을 확인하세요). 파일을 바꾸지 않았습니다"
  NEW="$WORK/new/jamsu-cloud"
  [ -x "$NEW/bin/jamsu-cloud" ] && [ -d "$NEW/lib" ] || die "받은 zip 의 모양이 이상합니다. 파일을 바꾸지 않았습니다"

  # 서비스를 끄기 전에 새 파일을 모두 설치 폴더 옆(.new)에 준비한다: 여기서 실패하면 서비스는 켜진 채 그대로입니다
  for item in $ITEMS; do
    rm -rf "${INSTALL_DIR:?}/$item.new"
    if [ -e "$NEW/$item" ]; then
      cp -a "$NEW/$item" "$INSTALL_DIR/$item.new" || die "새 파일을 준비하지 못했습니다 ($item). 디스크 공간·권한을 확인하세요. 서비스는 그대로 켜져 있고 파일도 바뀌지 않았습니다"
    fi
  done

  echo "업데이트 전에 백업합니다"
  BK_OUT="$("$INSTALL_DIR/bin/backup.sh")" || die "백업에 실패해 업데이트하지 않습니다 (위 이유를 먼저 고치세요). 서비스는 그대로 켜져 있습니다"
  echo "$BK_OUT"
  BACKUP_FILE="$(printf '%s' "$BK_OUT" | sed -n 's/^\[백업 완료\] \([^ ]*\) .*/\1/p' | tail -n 1)"

  # cloud.properties·data·backup.pass·ops.env 는 ITEMS 에 없으므로 그대로 남습니다.
  # 파일 소유자: 지금 계정(sudo 면 root)이 만든 파일이 됩니다. 서비스 계정은 읽고 실행만 하면 되므로(rwxr-xr-x) 상관없고, 쓰는 곳은 data/ 와 cloud.properties 뿐이라 건드리지 않습니다
  swap_and_start || fail_after_stop
  for item in $ITEMS; do rm -rf "${INSTALL_DIR:?}/$item.old"; done
  sleep 3
  systemctl --no-pager status "$SERVICE" | head -n 12 || true
  echo "[업데이트 완료] $TAG — 로그 확인: journalctl -u $SERVICE -n 30 --no-pager"
}
main "$@"
exit $?
