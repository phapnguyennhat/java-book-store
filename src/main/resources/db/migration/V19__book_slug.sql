-- SEO URL /books/{shop slug}/{book slug}: the book slug is unique within its shop and never changes after create
-- (BookService.slugify), so links and search indexes stay valid when the title is edited.
CREATE EXTENSION IF NOT EXISTS unaccent; -- strips Vietnamese diacritics, đ included, for the backfill

ALTER TABLE books ADD COLUMN slug VARCHAR(100);

-- Same shape as slugify: ascii words joined by single hyphens, "book" when nothing is left, -2, -3... on repeats.
WITH base AS (
    SELECT id, shop_id,
           COALESCE(NULLIF(trim(BOTH '-' FROM left(
                   trim(BOTH '-' FROM regexp_replace(unaccent(lower(title)), '[^a-z0-9]+', '-', 'g')), 80)), ''),
               'book') AS slug
    FROM books),
     numbered AS (
         SELECT id, slug, row_number() OVER (PARTITION BY shop_id, slug ORDER BY id) AS n FROM base)
UPDATE books b
SET slug = CASE WHEN n.n = 1 THEN n.slug ELSE n.slug || '-' || n.n END
FROM numbered n
WHERE n.id = b.id;

ALTER TABLE books
    ALTER COLUMN slug SET NOT NULL,
    ADD CONSTRAINT uq_books_shop_slug UNIQUE (shop_id, slug); -- also the index for the storefront lookup
