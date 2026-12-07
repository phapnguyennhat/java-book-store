-- Seller catalog. Defaults only fill rows written before this (and bare test inserts); the API always sends every field.
-- Prices are whole VND.
ALTER TABLE books
    ADD COLUMN description      TEXT        NOT NULL DEFAULT '',
    ADD COLUMN language         VARCHAR(10) NOT NULL DEFAULT 'VI',
    ADD COLUMN price            BIGINT      NOT NULL DEFAULT 0 CHECK (price >= 0),
    ADD COLUMN discounted_price BIGINT CHECK (discounted_price >= 0 AND discounted_price < price),
    ADD COLUMN stock            INT         NOT NULL DEFAULT 0 CHECK (stock >= 0),
    ADD COLUMN hidden           BOOLEAN     NOT NULL DEFAULT false,
    ADD COLUMN created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN deleted_at       TIMESTAMPTZ; -- soft delete: orders will reference books, so rows are never removed

-- Up to 5 per book (checked by the app), position 0 is the cover. Keys point into the private S3 bucket.
CREATE TABLE book_images (
    book_id   BIGINT       NOT NULL REFERENCES books (id) ON DELETE CASCADE,
    position  INT          NOT NULL,
    image_key VARCHAR(255) NOT NULL,
    PRIMARY KEY (book_id, position)
);
