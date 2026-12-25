-- The bot never asked Telegram about profile photos, so every stored "false" is a guess. NULL now
-- means "not checked"; true and false are written only after getUserProfilePhotos answered.
ALTER TABLE members
    ALTER COLUMN has_profile_photo DROP NOT NULL,
    ALTER COLUMN has_profile_photo DROP DEFAULT;

UPDATE members SET has_profile_photo = NULL WHERE has_profile_photo = false;
