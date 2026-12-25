-- A ban is claimed in one transaction, sent to Telegram outside any transaction and confirmed in a
-- second one. Between the two the active-ban row is only a claim: pending_until says how long it
-- may be trusted, after which another attempt takes it over (the first one crashed).
ALTER TABLE moderation_decisions
    ADD COLUMN pending_until timestamptz;
