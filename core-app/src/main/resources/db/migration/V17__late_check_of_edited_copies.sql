-- A copy edited away before its original is processed is compared by the text it had: the late check
-- needs the number of words of that text, and finds it by its time.
ALTER TABLE external_message_versions
    ADD COLUMN text_tokens integer NOT NULL DEFAULT 0;

CREATE INDEX ix_external_message_versions_content_since
    ON external_message_versions (content_since);
