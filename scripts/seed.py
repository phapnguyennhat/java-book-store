#!/usr/bin/env python3
"""Seed demo sellers, shops and books into the LOCAL database and LocalStack from assets/.

Usage (after the app has run once, so Flyway has created the schema):  python3 scripts/seed.py
Safe to re-run: existing rows are left alone and images are re-uploaded to the same keys,
which also restores them after a LocalStack restart. Needs only python3, psql and the aws CLI.
Seed sellers log in with <slug>@seed.example.com / seed-password-123.
"""
import base64
import html
import os
import re
import subprocess
import tempfile
import unicodedata
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "assets"
ENV = dict(line.split("=", 1) for line in (ROOT / ".env").read_text().splitlines()
           if "=" in line and not line.startswith("#"))

# Argon2 hash of "seed-password-123", made with the app's own Argon2PasswordEncoder.
PASSWORD_HASH = "$argon2id$v=19$m=16384,t=2,p=1$oisFE2F7iGktaQ3/5SAIJg$3UwhPoi5iAp0tWJL+HwYtq9a5FhrRbYXbPBjWZopWHw"
# Made-up sellers: slug, name, legal name. assets/books.tsv says who sells what.
# Their logos (assets/shops/) are real Shopee sellers' avatars: local demo use only.
SHOPS = [
    ("nha-sach-hoa-sen", "Nhà Sách Hoa Sen", "NGUYEN VAN SEN"),
    ("tiem-sach-may", "Tiệm Sách Mây", "TRAN THI MAY"),
    ("sach-tri-thuc", "Sách Tri Thức", "LE VAN TRI"),
    ("goc-sach-cu", "Góc Sách Cũ", "PHAM THI CUC"),
    ("vuon-van-chuong", "Vườn Văn Chương", "HOANG VAN VUON"),
    ("hieu-sach-trang-khuya", "Hiệu Sách Trăng Khuya", "VO THI TRANG"),
    ("the-gioi-truyen-tranh", "Thế Giới Truyện Tranh", "DANG VAN TRANH"),
    ("nha-sach-tuoi-tho", "Nhà Sách Tuổi Thơ", "BUI THI THO"),
    ("tiem-sach-bap-cai", "Tiệm Sách Bắp Cải", "DO VAN CAI"),
    ("sach-song-dep", "Sách Sống Đẹp", "HO THI DEP"),
    ("goc-binh-yen", "Góc Bình Yên", "NGO VAN YEN"),
    ("sach-doanh-nhan", "Sách Doanh Nhân", "DUONG THI NHAN"),
    ("nha-sach-dong-thoi-gian", "Nhà Sách Dòng Thời Gian", "LY VAN GIAN"),
    ("sach-kham-pha", "Sách Khám Phá", "MAI THI PHA"),
    ("tiem-sach-ba-lo", "Tiệm Sách Ba Lô", "TRINH VAN LO"),
]
# 1x1 PNG standing in for the KYC documents
PLACEHOLDER = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==")


def slugify(title):
    """Same as BookService.slugify: "Đắc Nhân Tâm" -> "dac-nhan-tam"."""
    ascii_ = unicodedata.normalize("NFD", title.replace("đ", "d").replace("Đ", "D"))
    ascii_ = "".join(c for c in ascii_ if not unicodedata.combining(c)).lower()
    slug = re.sub(r"[^a-z0-9]+", "-", ascii_).strip("-")[:80].rstrip("-")
    return slug or "book"


def q(value):
    """SQL literal."""
    if value is None:
        return "NULL"
    return str(value) if isinstance(value, int) else "'" + value.replace("'", "''") + "'"


def sql(statements):
    """Run statements in one transaction and return the output rows."""
    env = {**os.environ, "PGPASSWORD": ENV["POSTGRES_PASSWORD"], "PGCLIENTENCODING": "UTF8"}
    out = subprocess.run(
        ["psql", "-h", ENV["POSTGRES_HOST"], "-p", ENV["POSTGRES_PORT"], "-U", ENV["POSTGRES_USER"],
         "-d", ENV["POSTGRES_DB"], "-v", "ON_ERROR_STOP=1", "-qAt", "-1"],
        input=statements, env=env, check=True, stdout=subprocess.PIPE, text=True)
    return out.stdout.split()


def aws(*args, **kwargs):
    env = {**os.environ, "AWS_ACCESS_KEY_ID": ENV["AWS_ACCESS_KEY_ID"],
           "AWS_SECRET_ACCESS_KEY": ENV["AWS_SECRET_ACCESS_KEY"], "AWS_DEFAULT_REGION": ENV["S3_REGION"]}
    return subprocess.run(["aws", "--endpoint-url", ENV["S3_ENDPOINT"], *args], env=env, **kwargs)


def content_type(path):
    head = path.read_bytes()[:12]
    if head.startswith(b"\x89PNG"):
        return "image/png"
    if head[8:12] == b"WEBP":
        return "image/webp"
    assert head.startswith(b"\xff\xd8"), f"{path} is not a jpeg, png or webp"
    return "image/jpeg"


def upload(path, prefix, name):
    """The key is derived from the name, so re-runs overwrite instead of piling up copies."""
    key = f"{prefix}/{uuid.uuid5(uuid.NAMESPACE_URL, name)}"
    aws("s3api", "put-object", "--bucket", ENV["S3_BUCKET"], "--key", key, "--body", str(path),
        "--content-type", content_type(path), check=True, stdout=subprocess.DEVNULL)
    return key


def exists(key):
    return aws("s3api", "head-object", "--bucket", ENV["S3_BUCKET"], "--key", key,
               capture_output=True).returncode == 0


def load_books():
    books = []
    for line in (ASSETS / "books.tsv").read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        shop, category, item, title, author, price, discounted, description = line.split("|")
        images = sorted((ASSETS / "books").glob(f"{item}-*.jpg"))
        assert 1 <= len(images) <= 5, f"{title}: needs 1-5 images, found {len(images)}"
        discounted = int(discounted) if discounted else None
        assert discounted is None or discounted < int(price), f"{title}: discount is not below the price"
        assert shop in {s[0] for s in SHOPS}, f"{title}: unknown shop {shop}"
        books.append((shop, category, title, author, int(price), discounted, description, images))
    return books


def main():
    # a known password and approved KYC must never reach a shared environment
    assert ENV["POSTGRES_HOST"] in ("localhost", "127.0.0.1"), "refusing to seed a non-local database"
    assert ENV.get("S3_ENDPOINT", "").startswith(("http://localhost:", "http://127.0.0.1:")), \
        "refusing to seed a non-local S3"
    books = load_books()  # fail on bad data before writing anything
    logos = {slug: ASSETS / "shops" / f"{slug}.jpg" for slug, _, _ in SHOPS}
    assert all(path.exists() for path in logos.values()), "every shop needs assets/shops/<slug>.jpg"

    with tempfile.NamedTemporaryFile(suffix=".png") as f:
        f.write(PLACEHOLDER)
        f.flush()
        for n, (slug, name, legal_name) in enumerate(SHOPS, 1):
            email = f"{slug}@seed.example.com"
            owner_id, shop_id = sql(f"""
                INSERT INTO users (full_name, email, password_hash, date_of_birth, sex, email_verified_at)
                SELECT {q(legal_name)}, {q(email)}, {q(PASSWORD_HASH)}, '1990-01-01', 'OTHER', now()
                WHERE NOT EXISTS (SELECT 1 FROM users WHERE email = {q(email)} AND deleted_at IS NULL);
                INSERT INTO shops (owner_id, name, slug, description, phone, email, pickup_address)
                SELECT id, {q(name)}, {q(slug)}, {q("Cửa hàng mẫu: " + name)}, '09{n:08d}', {q(email)},
                       '{n} Đường Sách, Quận 1, TP. Hồ Chí Minh'
                FROM users WHERE email = {q(email)} AND deleted_at IS NULL
                ON CONFLICT DO NOTHING;
                SELECT u.id || ' ' || s.id FROM users u JOIN shops s ON s.owner_id = u.id
                WHERE u.email = {q(email)} AND u.deleted_at IS NULL;
            """)
            # a logo the seller uploaded and that still exists wins; the seeded one is re-uploaded (same key)
            current = sql(f"SELECT logo_key FROM shops WHERE id = {shop_id} AND logo_key IS NOT NULL;")
            seeded = f"shops/{shop_id}/{uuid.uuid5(uuid.NAMESPACE_URL, f'{slug}/logo')}"
            if not current or current == [seeded] or not exists(current[0]):
                logo = upload(logos[slug], f"shops/{shop_id}", f"{slug}/logo")
                sql(f"UPDATE shops SET logo_key = {q(logo)} WHERE id = {shop_id};")
            docs = [upload(Path(f.name), f"kyc/{owner_id}/{t}", f"{slug}/{t}")
                    for t in ("ID_FRONT", "ID_BACK", "SELFIE")]
            sql(f"""
                INSERT INTO shop_kycs (shop_id, seller_type, status, legal_name, id_number, id_issue_date,
                    id_issue_place, date_of_birth, permanent_address, id_front_key, id_back_key, selfie_key,
                    bank_code, account_number, account_holder, submitted_at, reviewed_at)
                VALUES ({shop_id}, 'INDIVIDUAL', 'APPROVED', {q(legal_name)}, '{n:012d}', '2021-01-01',
                    'Cục Cảnh sát QLHC về TTXH', '1990-01-01', 'Địa chỉ mẫu, TP. Hồ Chí Minh',
                    {", ".join(map(q, docs))}, 'VCB', '{n:010d}', {q(legal_name)}, now(), now())
                ON CONFLICT DO NOTHING;
            """)

            for i, (shop, category, title, author, price, discounted, description, images) in enumerate(books):
                if shop != slug:
                    continue
                keys = [upload(p, f"books/{shop_id}", p.name) for p in images]
                rows = ", ".join(f"({pos}, {q(k)})" for pos, k in enumerate(keys))
                # a book already seeded (matched by title, even if soft-deleted) is not touched
                sql(f"""
                    WITH book AS (
                        INSERT INTO books (shop_id, slug, title, author, category_id, description, language, price,
                                           discounted_price, stock)
                        SELECT {shop_id}, {q(slugify(title))}, {q(title)}, {q(author)},
                               COALESCE((SELECT id FROM categories WHERE name_en = {q(category)}), 1),
                               {q("<p>" + html.escape(description) + "</p>")}, 'VI', {price}, {q(discounted)},
                               {5 + i * 7 % 46}
                        WHERE NOT EXISTS (SELECT 1 FROM books WHERE shop_id = {shop_id} AND title = {q(title)})
                        RETURNING id)
                    INSERT INTO book_images (book_id, position, image_key)
                    SELECT book.id, v.position, v.image_key FROM book, (VALUES {rows}) AS v(position, image_key);
                """)
            print(f"{name}: shop {shop_id}, login {email}")

    # Category images: assets/categories/<slug of name_en>.jpg. An image an admin set and that still exists wins.
    for row in sql("""SELECT id || '|' || regexp_replace(replace(lower(name_en), '''', ''), '[^a-z0-9]+', '-', 'g')
                      || '|' || COALESCE(image_key, '') FROM categories;"""):
        category_id, slug, current = row.split("|")
        path = ASSETS / "categories" / f"{slug}.jpg"
        if path.exists() and not (current and exists(current)):
            key = upload(path, "categories", f"category/{slug}")
            sql(f"UPDATE categories SET image_key = {q(key)} WHERE id = {int(category_id)};")
            print(f"category image set: {slug}")

    # self-check: every seeded book has rows and every image it points to is really in S3
    emails = ", ".join(q(f"{s[0]}@seed.example.com") for s in SHOPS)
    mine = f"FROM books b JOIN shops s ON s.id = b.shop_id WHERE s.email IN ({emails})"
    titles = ", ".join(q(b[2]) for b in books)
    [count] = sql(f"SELECT count(*) {mine} AND b.title IN ({titles});")
    assert int(count) == len(books), f"expected {len(books)} seeded books, found {count}"
    keys = sql(f"SELECT i.image_key FROM book_images i WHERE i.book_id IN (SELECT b.id {mine} AND b.deleted_at IS NULL);")
    logo_keys = sql(f"SELECT logo_key FROM shops WHERE email IN ({emails}) AND logo_key IS NOT NULL;")
    assert len(logo_keys) == len(SHOPS), f"expected {len(SHOPS)} shop logos, found {len(logo_keys)}"
    missing = [k for k in keys + logo_keys if not exists(k)]
    assert not missing, f"images missing in S3: {missing}"
    print(f"OK: {count} books, {len(keys)} book images, {len(logo_keys)} shop logos")


if __name__ == "__main__":
    main()
