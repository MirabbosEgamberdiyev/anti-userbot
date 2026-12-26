-- An edit that replaces the ad no longer overwrites its fingerprint: copies of the earlier text can
-- arrive later. replaced_at marks the versions that are not the current text of the message.
ALTER TABLE ad_fingerprints
    ADD COLUMN replaced_at timestamptz;

DROP INDEX ux_ad_fingerprints_group_message_id;

CREATE UNIQUE INDEX ux_ad_fingerprints_current_version
    ON ad_fingerprints (group_message_id) WHERE replaced_at IS NULL;

CREATE INDEX ix_ad_fingerprints_group_message_id ON ad_fingerprints (group_message_id);
