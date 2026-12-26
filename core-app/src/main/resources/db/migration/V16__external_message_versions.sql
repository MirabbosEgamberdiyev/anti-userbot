-- What an external message said before an edit replaced its text. Whoever posted an ad outside before
-- it appeared in the group is its author, also after they edited that post.
CREATE TABLE external_message_versions (
    id                   uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    external_message_id  uuid        NOT NULL REFERENCES external_messages (id) ON DELETE CASCADE,
    route                text        NOT NULL,
    phone_hmac           bytea,
    simhash              bigint      NOT NULL,
    normalized_text_hash bytea,
    content_since        timestamptz NOT NULL
);

CREATE INDEX ix_external_message_versions_message
    ON external_message_versions (external_message_id);

DO
$$
DECLARE
    app_role text := '${app_db_user}';
BEGIN
    IF app_role IS NULL OR app_role = '' OR app_role = current_user THEN
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        RETURN;
    END IF;
    EXECUTE format(
        'GRANT SELECT, INSERT, UPDATE, DELETE ON external_message_versions TO %I', app_role);
END
$$;
