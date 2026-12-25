-- Set when admins were told that the worker cannot open the source; cleared once it can, so each
-- failure is reported once.
ALTER TABLE external_sources
    ADD COLUMN unopened_notified_at timestamptz;
