-- V20: Allow assigning client roles by @username before the user starts the bot.
-- Once the user opens the bot (or appears in a monitored chat), their numeric telegram_user_id
-- is claimed permanently and all subsequent checks match strictly by numeric ID.

ALTER TABLE client_chat_roles
    ALTER COLUMN telegram_user_id DROP NOT NULL;

ALTER TABLE client_chat_roles
    ADD CONSTRAINT chk_client_chat_roles_identity
    CHECK (
        telegram_user_id IS NOT NULL
        OR (telegram_username IS NOT NULL AND btrim(telegram_username) <> '')
    );

DROP INDEX IF EXISTS ux_client_chat_roles_chat_user;

CREATE UNIQUE INDEX ux_client_chat_roles_chat_user
    ON client_chat_roles (monitored_chat_id, telegram_user_id)
    WHERE telegram_user_id IS NOT NULL;

CREATE UNIQUE INDEX ux_client_chat_roles_chat_username
    ON client_chat_roles (monitored_chat_id, lower(telegram_username))
    WHERE telegram_username IS NOT NULL AND telegram_user_id IS NULL;
