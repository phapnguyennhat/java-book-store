-- Every book is sold by one shop. NOT NULL is safe: books was still empty when this ran.
ALTER TABLE books ADD COLUMN shop_id BIGINT NOT NULL REFERENCES shops (id) ON DELETE CASCADE;
CREATE INDEX idx_books_shop ON books (shop_id);
