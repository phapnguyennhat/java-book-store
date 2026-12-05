-- Admins can lock a shop: it disappears from the storefront until unlocked.
ALTER TABLE shops ADD COLUMN locked BOOLEAN NOT NULL DEFAULT FALSE;
