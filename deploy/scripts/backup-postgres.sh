#!/usr/bin/env bash
set -euo pipefail

# PostgreSQL custom-format compressed backup for anti-userbot, verified before it is kept.
# Usage: ./backup-postgres.sh [output_dir] [retain_days]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
ENV_FILE="${DEPLOY_DIR}/../.env"
BACKUP_DIR="${1:-${DEPLOY_DIR}/backups}"
RETAIN_DAYS="${2:-14}"
CONTAINER="${POSTGRES_CONTAINER:-anti-userbot-postgres}"

if [[ -f "${ENV_FILE}" ]]; then
  set -a
  # Tolerates a UTF-8 BOM and CRLF line endings in .env.
  # shellcheck source=/dev/null
  source <(sed -e '1s/^\xEF\xBB\xBF//' -e 's/\r$//' "${ENV_FILE}")
  set +a
fi

POSTGRES_USER="${POSTGRES_USER:-anti_userbot_owner}"
POSTGRES_DB="${POSTGRES_DB:-anti_userbot}"
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_FILE="${BACKUP_DIR}/anti_userbot_${TIMESTAMP}.dump"
TMP_FILE="${OUT_FILE}.partial"

mkdir -p "${BACKUP_DIR}"
umask 077
trap 'rm -f "${TMP_FILE}"' EXIT

# Runs inside the container over the local socket (no password on the command line).
docker exec "${CONTAINER}" \
  pg_dump -U "${POSTGRES_USER}" -d "${POSTGRES_DB}" --format=custom --no-owner \
  > "${TMP_FILE}"

# Integrity check: the archive must be readable and carry the data of the core tables.
TOC="$(docker exec -i "${CONTAINER}" pg_restore --list < "${TMP_FILE}")"
for table in monitored_chats client_chat_roles member_notes members admin_alerts evidence admin_audit_log canary_traps scraper_watchlist_patterns user_preferences revoked_jwt_tokens premium_requests subscriptions detection_feedback flyway_schema_history; do
  if ! grep -q "TABLE DATA public ${table} " <<<"${TOC}"; then
    echo "Backup verification failed: table ${table} missing from archive" >&2
    exit 1
  fi
done

mv "${TMP_FILE}" "${OUT_FILE}"
chmod 600 "${OUT_FILE}"
find "${BACKUP_DIR}" -type f -name 'anti_userbot_*.dump' -mtime +"${RETAIN_DAYS}" -delete

echo "Backup written and verified: ${OUT_FILE}"
