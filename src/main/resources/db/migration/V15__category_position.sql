-- Admin-chosen display order (0 = first). Existing rows keep their id order, with the "Other" catch-all last.
ALTER TABLE categories ADD COLUMN position INT NOT NULL DEFAULT 0;
UPDATE categories c SET position = o.n
FROM (SELECT id, row_number() OVER (ORDER BY id = 1, id) - 1 AS n FROM categories) o
WHERE c.id = o.id;
ALTER TABLE categories ALTER COLUMN position DROP DEFAULT;
