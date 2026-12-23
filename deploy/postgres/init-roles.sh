#!/bin/sh
set -eu
APP_USER="${APP_DB_USER:-anti_userbot_app}"
APP_PASS="${APP_DB_PASSWORD:-anti_userbot_app_dev}"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
  -v app_user="$APP_USER" -v app_pass="$APP_PASS" <<'EOSQL'
SELECT format(
  'DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = %L) THEN CREATE ROLE %I LOGIN PASSWORD %L; ELSE ALTER ROLE %I WITH LOGIN PASSWORD %L; END IF; END $$;',
  :'app_user', :'app_user', :'app_pass', :'app_user', :'app_pass'
) \gexec
EOSQL
