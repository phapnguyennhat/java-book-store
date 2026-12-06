-- Bilingual categories. Row 1 is the fallback: deleting a category moves its books there (ON DELETE SET DEFAULT).
CREATE TABLE categories (
    id        BIGSERIAL PRIMARY KEY,
    name_en   VARCHAR(100) NOT NULL,
    name_vi   VARCHAR(100) NOT NULL,
    image_key VARCHAR(255)
);
CREATE UNIQUE INDEX uq_categories_name_en ON categories (lower(name_en));
CREATE UNIQUE INDEX uq_categories_name_vi ON categories (lower(name_vi));

INSERT INTO categories (id, name_en, name_vi) VALUES (1, 'Other', 'Khác');
SELECT setval(pg_get_serial_sequence('categories', 'id'), 1);

ALTER TABLE books ADD COLUMN category_id BIGINT NOT NULL DEFAULT 1 REFERENCES categories (id) ON DELETE SET DEFAULT;
CREATE INDEX idx_books_category ON books (category_id);
