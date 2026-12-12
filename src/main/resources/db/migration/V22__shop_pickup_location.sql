-- Where the shop ships from, picked on the map. Nullable: shops created before this have only the text address
-- and are asked to pick a location the next time they save their profile. pickup_location is generated, as in addresses.
ALTER TABLE shops
    ADD COLUMN pickup_lat DOUBLE PRECISION CHECK (pickup_lat BETWEEN -90 AND 90),
    ADD COLUMN pickup_lng DOUBLE PRECISION CHECK (pickup_lng BETWEEN -180 AND 180),
    ADD COLUMN pickup_location geography(Point, 4326) GENERATED ALWAYS AS (
        CASE WHEN pickup_lat IS NULL OR pickup_lng IS NULL THEN NULL
             ELSE ST_SetSRID(ST_MakePoint(pickup_lng, pickup_lat), 4326)::geography END) STORED;

CREATE INDEX shops_pickup_location_idx ON shops USING GIST (pickup_location);
