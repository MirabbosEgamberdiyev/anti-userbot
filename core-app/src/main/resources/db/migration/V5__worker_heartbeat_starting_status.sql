ALTER TABLE worker_heartbeats
    DROP CONSTRAINT IF EXISTS worker_heartbeats_status_check;

ALTER TABLE worker_heartbeats
    ADD CONSTRAINT worker_heartbeats_status_check
        CHECK (status IN ('STARTING', 'UP', 'DOWN', 'AUTH_REQUIRED', 'DEGRADED'));
