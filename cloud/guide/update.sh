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
main() {
  for c in curl unzip sha256sum systemctl; do command -v "$c" >/dev/null || die "$c 이 없습니다"; done
  [ -x "$INSTALL_DIR/bin/jamsu-cloud" ] || die "설치 폴더가 아닙니다: $INSTALL_DIR (INSTALL_DIR 을 확인하세요)"

  echo "최신 클라우드 릴리스를 찾습니다 ($REPO)"
  # 앱의 build-N 릴리스와 섞이지 않게 cloud-N 만 봅니다. 목록은 최신이 먼저이므로 첫 번째가 최신입니다
  TAG="$(curl -fsSL "https://api.github.com/repos/$REPO/releases?per_page=50" | grep -o '"tag_name": *"cloud-[0-9][0-9]*"' | head -n 1 | grep -o 'cloud-[0-9][0-9]*' || true)"
  [ -n "$TAG" ] || die "cloud-N 릴리스를 찾지 못했습니다 (인터넷 연결·REPO=$REPO 확인)"
  echo "받을 릴리스: $TAG"

  WORK="$(mktemp -d "${TMPDIR:-/tmp}/jamsu-up.XXXXXX")"
  trap 'rm -rf "$WORK"' EXIT
  trap 'exit 130' INT TERM HUP
  BASE="https://github.com/$REPO/releases/download/$TAG"
  curl -fsSL -o "$WORK/jamsu-cloud.zip" "$BASE/jamsu-cloud.zip" || die "jamsu-cloud.zip 을 받지 못했습니다"
  curl -fsSL -o "$WORK/jamsu-cloud.zip.sha256" "$BASE/jamsu-cloud.zip.sha256" || die "jamsu-cloud.zip.sha256 을 받지 못했습니다"
  ( cd "$WORK" && sha256sum -c jamsu-cloud.zip.sha256 ) || die "sha256 이 맞지 않습니다. 파일을 바꾸지 않았습니다"

  unzip -q "$WORK/jamsu-cloud.zip" -d "$WORK/new"
  NEW="$WORK/new/jamsu-cloud"
  [ -x "$NEW/bin/jamsu-cloud" ] && [ -d "$NEW/lib" ] || die "받은 zip 의 모양이 이상합니다. 파일을 바꾸지 않았습니다"

  echo "업데이트 전에 백업합니다"
  "$INSTALL_DIR/bin/backup.sh" || die "백업에 실패해 업데이트하지 않습니다 (위 이유를 먼저 고치세요)"

  echo "서비스를 끕니다: $SERVICE"
  systemctl stop "$SERVICE"
  # 지우고 새로 복사 = 새 파일(실행 중인 이 스크립트의 옛 파일은 그대로 남음). cloud.properties·data·backup.pass·ops.env 는 목록에 없습니다
  for item in bin lib docs README.txt ASK-CLAUDE.txt; do
    rm -rf "${INSTALL_DIR:?}/$item"
    if [ -e "$NEW/$item" ]; then cp -a "$NEW/$item" "$INSTALL_DIR/$item"; fi
  done
  echo "서비스를 켭니다"
  systemctl start "$SERVICE"
  sleep 3
  systemctl --no-pager status "$SERVICE" | head -n 12 || true
  echo "[업데이트 완료] $TAG — 로그 확인: journalctl -u $SERVICE -n 30 --no-pager"
}
main "$@"
exit $?
