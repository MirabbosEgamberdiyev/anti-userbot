-- Set while the bot itself is lifting a ban: Telegram may report the membership change before it
-- answers the unban request, and that update must not be recorded as an unban made by hand. The
-- mark expires by itself if the bot crashes in between.
ALTER TABLE moderation_decisions
    ADD COLUMN unban_pending_until timestamptz;
