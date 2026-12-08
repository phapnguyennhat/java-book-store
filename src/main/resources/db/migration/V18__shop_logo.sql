-- Key into the private S3 bucket; NULL = no logo.
ALTER TABLE shops ADD COLUMN logo_key VARCHAR(255);
