-- Soft delete: a deleted account keeps its row (shops and KYC reviews reference it) but disappears from the app.
ALTER TABLE users ADD COLUMN deleted_at TIMESTAMPTZ;

-- A deleted account's email can sign up again, so uniqueness only covers live accounts.
ALTER TABLE users DROP CONSTRAINT users_email_key;
CREATE UNIQUE INDEX users_email_live_key ON users (email) WHERE deleted_at IS NULL;
