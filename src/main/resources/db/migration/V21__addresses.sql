CREATE EXTENSION IF NOT EXISTS postgis;

-- A user's saved delivery addresses. lat/lng are what the API reads and writes; location is derived from them
-- (a generated geography point) so PostGIS queries (distance, radius) and the GiST index work without app code.
CREATE TABLE addresses (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT           NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    recipient_name VARCHAR(100)     NOT NULL,
    phone          VARCHAR(16)      NOT NULL,
    address        VARCHAR(500)     NOT NULL, -- full text, from the map search
    detail         VARCHAR(200),             -- what the map can't know: flat, floor, gate code
    lat            DOUBLE PRECISION NOT NULL CHECK (lat BETWEEN -90 AND 90),
    lng            DOUBLE PRECISION NOT NULL CHECK (lng BETWEEN -180 AND 180),
    location       geography(Point, 4326) GENERATED ALWAYS AS (ST_SetSRID(ST_MakePoint(lng, lat), 4326)::geography) STORED,
    is_default     BOOLEAN          NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ      NOT NULL DEFAULT now()
);

CREATE INDEX addresses_user_idx ON addresses (user_id);
CREATE INDEX addresses_location_idx ON addresses USING GIST (location);
CREATE UNIQUE INDEX addresses_one_default_idx ON addresses (user_id) WHERE is_default;
