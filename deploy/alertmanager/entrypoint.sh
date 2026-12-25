#!/bin/sh
# Writes the Telegram settings from the environment into tmpfs and starts Alertmanager.
set -eu
umask 077

RUN_DIR="${ALERTMANAGER_RUN_DIR:-/run/alertmanager}"
TEMPLATE="${ALERTMANAGER_TEMPLATE:-/etc/alertmanager/alertmanager.yml.tmpl}"

if [ -z "${TELEGRAM_BOT_TOKEN:-}" ]; then
  echo "alertmanager: TELEGRAM_BOT_TOKEN is empty" >&2
  exit 1
fi
# Rejects anything but an optional minus sign followed by digits.
case "${TELEGRAM_CHAT_ID:-}" in
  '' | - | *[!0-9-]* | ?*-*)
    echo "alertmanager: TELEGRAM_CHAT_ID must be a numeric chat id" >&2
    exit 1
    ;;
esac

printf '%s' "$TELEGRAM_BOT_TOKEN" > "$RUN_DIR/bot_token"
sed "s/\${TELEGRAM_CHAT_ID}/${TELEGRAM_CHAT_ID}/" "$TEMPLATE" > "$RUN_DIR/alertmanager.yml"
unset TELEGRAM_BOT_TOKEN

exec "${ALERTMANAGER_BIN:-/bin/alertmanager}" \
  --config.file="$RUN_DIR/alertmanager.yml" \
  --storage.path=/alertmanager \
  "$@"
