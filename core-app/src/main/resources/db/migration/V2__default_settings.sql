INSERT INTO settings (id, setting_key, setting_value, description, created_at, updated_at, version)
VALUES
    ('01950000-0000-7000-8000-000000000001',
     'detection.thresholds',
     '{"simhashMinSimilarity": 0.85, "matchWindowHours": 24, "a2MaxDelaySeconds": 30, "a2MinCountIn24h": 3, "b1JoinWindowMinutes": 5, "b1MinWaveSize": 5, "c2RecentJoinHours": 72}'::jsonb,
     'Signal detection thresholds and matching parameters',
     now(), now(), 0),
    ('01950000-0000-7000-8000-000000000002',
     'telegram.admin_ids',
     '{"adminTelegramUserIds": []}'::jsonb,
     'Authorized Telegram user IDs allowed to execute moderation actions',
     now(), now(), 0)
ON CONFLICT (setting_key) DO NOTHING;
