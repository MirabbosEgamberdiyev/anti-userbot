-- Set when an edit wrote or replaced the ad: its text is then younger than the message, and copies
-- must be measured from the edit. NULL means the ad is as old as the message.
ALTER TABLE ad_fingerprints
    ADD COLUMN content_since timestamptz;

CREATE INDEX ix_ad_fingerprints_content_since
    ON ad_fingerprints (content_since) WHERE content_since IS NOT NULL;
