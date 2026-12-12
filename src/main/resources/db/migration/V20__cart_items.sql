CREATE TABLE cart_items (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    book_id    BIGINT      NOT NULL REFERENCES books (id) ON DELETE CASCADE,
    quantity   INT         NOT NULL CHECK (quantity > 0),
    selected   BOOLEAN     NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_cart_items_user_book UNIQUE (user_id, book_id)
);

CREATE INDEX idx_cart_items_user_order ON cart_items (user_id, created_at DESC, id DESC);
