#!/usr/bin/env bash
set -euo pipefail

# Restores a custom-format PostgreSQL dump created by backup-postgres.sh.
# WARNING: replaces objects in the target database. Stop core-app and monitor-worker first!
# Usage: ./restore-postgres.sh <dump_file> [target_db]

if [[ $# -lt 1 ]]; then
  echo "Usage: $0 <path_to_backup.dump> [target_db]" >&2
  exit 1
fi

DUMP_FILE="$1"
if [[ ! -f "${DUMP_FILE}" ]]; then
  echo "Backup file not found: ${DUMP_FILE}" >&2
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEPLOY_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
ENV_FILE="${DEPLOY_DIR}/../.env"
CONTAINER="${POSTGRES_CONTAINER:-anti-userbot-postgres}"

if [[ -f "${ENV_FILE}" ]]; then
  set -a
  # shellcheck source=/dev/null
  source <(sed -e '1s/^\xEF\xBB\xBF//' -e 's/\r$//' "${ENV_FILE}")
  set +a
fi

POSTGRES_USER="${POSTGRES_USER:-anti_userbot_owner}"
TARGET_DB="${2:-${POSTGRES_DB:-anti_userbot}}"

# Single transaction: a failed restore leaves the target database unchanged.
docker exec -i "${CONTAINER}" \
  pg_restore -U "${POSTGRES_USER}" -d "${TARGET_DB}" --clean --if-exists --no-owner \
  --single-transaction --exit-on-error \
  < "${DUMP_FILE}"

echo "Restore completed into ${TARGET_DB} from: ${DUMP_FILE}"
