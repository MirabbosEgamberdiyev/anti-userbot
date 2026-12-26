-- V19: Allow WAITING_ADMIN status for admin pre-registered groups/channels
-- that automatically become ACTIVE the moment the chat owner grants bot admin rights.

DO $$
DECLARE
    con_name text;
BEGIN
    SELECT c.conname INTO con_name
    FROM pg_constraint c
    WHERE c.conrelid = 'monitored_chats'::regclass
      AND c.contype = 'c'
      AND pg_get_constraintdef(c.oid) LIKE '%status%';
    IF con_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE monitored_chats DROP CONSTRAINT %I', con_name);
    END IF;
    ALTER TABLE monitored_chats
        ADD CONSTRAINT chk_monitored_chats_status
        CHECK (status IN (
            'PENDING_APPROVAL', 'WAITING_ADMIN', 'ACTIVE', 'PAUSED', 'REJECTED', 'UNLINKED'
        ));
END
$$;
