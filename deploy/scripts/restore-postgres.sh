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

# Tables created by migrations newer than the dump are not in it, but their foreign keys would
# block the restore, so every table is dropped first. The dump becomes a script before anything is
# touched (a damaged file fails here), and all changes are one transaction: a failed restore leaves
# the target database unchanged. The script holds personal data and is removed on exit.
docker exec -i "${CONTAINER}" bash -c '
  set -euo pipefail
  umask 077
  script="$(mktemp)"
  trap "rm -f \"${script}\"" EXIT
  pg_restore --clean --if-exists --no-owner --file="${script}"
  psql -X -q -U "$1" -d "$2" -v ON_ERROR_STOP=1 --single-transaction --output=/dev/null \
    -c "SET client_min_messages = warning" \
    -c "DO \$\$ DECLARE t text; BEGIN
          FOR t IN SELECT tablename FROM pg_tables WHERE schemaname = \$q\$public\$q\$ LOOP
            EXECUTE format(\$q\$DROP TABLE public.%I CASCADE\$q\$, t);
          END LOOP; END \$\$" \
    -f "${script}"
' restore "${POSTGRES_USER}" "${TARGET_DB}" < "${DUMP_FILE}"

echo "Restore completed into ${TARGET_DB} from: ${DUMP_FILE}"
