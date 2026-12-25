-- After an outage an external copy can be processed before the group ad it was copied from. Every
-- new ad is therefore compared once more with the external messages stored before it.
ALTER TABLE ad_fingerprints
    ADD COLUMN external_check_pending boolean NOT NULL DEFAULT false;

CREATE INDEX ix_ad_fingerprints_external_check
    ON ad_fingerprints (created_at) WHERE external_check_pending;

-- text_tokens: needed to judge a stored message again (see MIN_DISTINCTIVE_TOKENS).
-- content_since: set when an edit replaced the text, which then is younger than published_at.
ALTER TABLE external_messages
    ADD COLUMN text_tokens   integer NOT NULL DEFAULT 0,
    ADD COLUMN content_since timestamptz;

CREATE INDEX ix_external_messages_content_since
    ON external_messages (content_since) WHERE content_since IS NOT NULL;
