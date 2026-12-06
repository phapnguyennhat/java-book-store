-- The eight genres the storefront home page shows. No image yet: an admin adds one when editing the category.
-- DO NOTHING skips a genre an admin already created under the same name (unique, case-insensitive).
INSERT INTO categories (name_en, name_vi) VALUES
    ('Literature',     'Văn học'),
    ('Manga & comics', 'Manga & truyện tranh'),
    ('Children''s',    'Thiếu nhi'),
    ('History',        'Lịch sử'),
    ('Science',        'Khoa học'),
    ('Business',       'Kinh doanh'),
    ('Self-help',      'Phát triển bản thân'),
    ('Second-hand',    'Sách cũ')
ON CONFLICT DO NOTHING;
