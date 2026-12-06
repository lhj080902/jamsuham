#!/usr/bin/env bash
# 잠수크래프트 클라우드 — data/ 폴더를 암호화해서 백업합니다 (켜져 있는 채로 해도 됩니다).
#   결과: $BACKUP_DIR/jamsu-backup-<yyyyMMdd-HHmm>.tar.gz.enc  +  .sha256
#   비밀번호는 $BACKUP_PASS_FILE 에 한 줄로 적어 두고 chmod 600 (명령줄에는 절대 적지 않습니다). 이 비밀번호를 잃으면 백업을 못 엽니다 → 다른 곳에도 적어 두세요.
#   하루 한 번 돌리는 법(systemd timer / cron)은 docs/CLOUD.md "백업과 되살리기".
set -euo pipefail

# ---- 사용자 환경에 맞추는 값. 환경 변수로 덮어쓰거나, 업데이트(bin/ 이 새 파일로 바뀜)에 지워지지 않게 $INSTALL_DIR/ops.env 에 적습니다 ----
INSTALL_DIR="${INSTALL_DIR:-/opt/jamsu-cloud}"
SERVICE="${SERVICE:-jamsu-cloud}"
REPO="${REPO:-lhj080902/jamsuham}"
BACKUP_DIR="${BACKUP_DIR:-/mnt/backup/jamsu}"
BACKUP_PASS_FILE="${BACKUP_PASS_FILE:-$INSTALL_DIR/backup.pass}"
KEEP="${KEEP:-14}"
if [ -f "$INSTALL_DIR/ops.env" ]; then . "$INSTALL_DIR/ops.env"; fi

die() { echo "[백업 실패] $*" >&2; exit 1; }
command -v openssl >/dev/null || die "openssl 이 없습니다 (sudo apt install openssl)"
[ -d "$INSTALL_DIR/data" ] || die "데이터 폴더가 없습니다: $INSTALL_DIR/data (INSTALL_DIR 을 확인하세요)"
[ -d "$BACKUP_DIR" ] || die "백업 폴더가 없습니다: $BACKUP_DIR (외장 디스크가 연결·마운트돼 있는지, BACKUP_DIR 이 맞는지 확인하세요)"
[ -s "$BACKUP_PASS_FILE" ] || die "비밀번호 파일이 없거나 비어 있습니다: $BACKUP_PASS_FILE (한 줄짜리 비밀번호를 적고 chmod 600 하세요)"
case "$KEEP" in ''|*[!0-9]*|0) die "KEEP 은 1 이상의 숫자여야 합니다: $KEEP";; esac

NAME="jamsu-backup-$(date +%Y%m%d-%H%M).tar.gz.enc"
TMP="$(mktemp -d "${TMPDIR:-/tmp}/jamsu-bk.XXXXXX")"
PARTIAL="$BACKUP_DIR/.${NAME}.partial.$$"
# 어떻게 끝나든(실패·Ctrl+C·끊김) 암호화 안 된 복사본과 쓰다 만 파일을 남기지 않습니다
cleanup() { rm -rf "$TMP"; rm -f "$PARTIAL"; }
trap cleanup EXIT
trap 'exit 130' INT TERM HUP
umask 077

cp -a "$INSTALL_DIR/data" "$TMP/data"
# 기록 파일은 맨 마지막에 한 번 더 복사: 회원 파일보다 늦게 찍혀야, 되살릴 때 서버가 이용 기간을 기록 파일에 맞춰 줍니다
if [ -f "$INSTALL_DIR/data/ledger.jsonl" ]; then cp -a "$INSTALL_DIR/data/ledger.jsonl" "$TMP/data/ledger.jsonl"; fi

tar czf - -C "$TMP" data | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$BACKUP_PASS_FILE" -out "$PARTIAL"
[ -s "$PARTIAL" ] || die "암호화한 파일이 비어 있습니다"
mv "$PARTIAL" "$BACKUP_DIR/$NAME"
( cd "$BACKUP_DIR" && sha256sum "$NAME" > "$NAME.sha256" )

# 오래된 것부터 지워 KEEP 개만 남깁니다 (이름에 시각이 들어 있어 이름 순서 = 시간 순서)
COUNT=0
while IFS= read -r old; do
  rm -f "$BACKUP_DIR/$old" "$BACKUP_DIR/$old.sha256"; COUNT=$((COUNT + 1))
done < <(cd "$BACKUP_DIR" && ls -1 | grep -E '^jamsu-backup-[0-9]{8}-[0-9]{4}\.tar\.gz\.enc$' | sort | head -n "-$KEEP" || true)

echo "[백업 완료] $BACKUP_DIR/$NAME ($(du -h "$BACKUP_DIR/$NAME" | cut -f1)), 오래된 백업 ${COUNT}개 지움 (최대 $KEEP 개 보관)"
