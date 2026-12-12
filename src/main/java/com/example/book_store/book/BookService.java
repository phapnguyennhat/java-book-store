package com.example.book_store.book;

import com.example.book_store.shop.ShopService;
import com.example.book_store.shop.ShopSummary;
import com.example.book_store.storage.FileStorage;
import com.example.book_store.web.ApiErrors;
import com.example.book_store.web.CursorPage;
import com.example.book_store.web.Cursors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;
import java.util.stream.Collectors;

/** A seller's own catalog (scoped to the caller's KYC-approved shop), and the public storefront listing. */
@Slf4j
@Service
@RequiredArgsConstructor
public class BookService {
    static final int MAX_IMAGES = 5;
    static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;
    private static final int MAX_SLUG = 80; // column is 100: room for a -n suffix
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);
    private static final Duration DOWNLOAD_TTL = Duration.ofHours(1);
    /** What the rich-text editor produces: paragraphs, headings, lists, emphasis, quotes and links (rel=nofollow). */
    private static final Safelist HTML = Safelist.basic().addTags("h2", "h3", "s");
    /** Start of a newest-first keyset walk: after every real row (and still a valid Postgres timestamptz). */
    /** Modulus of the SUGGESTED shuffle (BookRepository.SHUFFLED): 2^31 - 1, prime. */
    private static final long SHUFFLE_PRIME = 2_147_483_647L;
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final BookRepository books;
    private final ShopService shops;
    private final FileStorage storage;

    /** Keys are scoped to the shop, so a seller can't attach another shop's uploads. */
    BookImageUploadResponse uploadUrl(Long ownerId, BookImageUploadRequest r) {
        Long shopId = shops.sellingShopId(ownerId);
        if (!IMAGE_TYPES.contains(r.contentType())) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "book.content-type", "Content type not allowed", r.contentType());
        }
        String key = "books/" + shopId + "/" + UUID.randomUUID();
        return new BookImageUploadResponse(key, storage.uploadUrl(key, r.contentType(), r.size(), UPLOAD_TTL),
                Map.of("Content-Type", r.contentType(), "Content-Length", String.valueOf(r.size())),
                Instant.now().plus(UPLOAD_TTL));
    }

    /** Newest first; the client's sort is ignored. Hidden books are included, deleted ones are not. */
    @Transactional(readOnly = true)
    PagedModel<BookResponse> list(Long ownerId, Pageable pageable) {
        Long shopId = shops.sellingShopId(ownerId);
        var page = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), NEWEST_FIRST);
        return new PagedModel<>(books.findByShopIdAndDeletedAtIsNull(shopId, page).map(this::toResponse));
    }

    /**
     * Visible books only (see BookRepository.findOnStorefront). NEW and DEALS are newest first, DEALS only discounted.
     * shortcut: SUGGESTED is a random order (pages may repeat books); rank by orders once the orders module exists.
     */
    @Transactional(readOnly = true)
    PagedModel<StorefrontBookResponse> storefront(Shelf shelf, Pageable pageable) {
        Sort sort = shelf == Shelf.SUGGESTED ? JpaSort.unsafe("random()") : NEWEST_FIRST;
        var page = books.findOnStorefront(shelf == Shelf.DEALS,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort));
        Map<Long, ShopSummary> sellers = shops.summaries(page.map(Book::getShopId).toSet());
        return new PagedModel<>(page.map(b -> toStorefront(b, sellers)));
    }

    /** Offset pages of one storefront shop's visible books, optionally filtered by category. */
    @Transactional(readOnly = true)
    PagedModel<StorefrontBookResponse> byShop(String shopSlug, Long categoryId, Sort sort, Pageable pageable) {
        Long shopId = shops.storefrontShopId(shopSlug);
        var page = books.findShopOnStorefront(shopId, categoryId,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort));
        Map<Long, ShopSummary> sellers = page.isEmpty() ? Map.of() : shops.summaries(List.of(shopId));
        return new PagedModel<>(page.map(b -> toStorefront(b, sellers)));
    }

    /**
     * Keyset (cursor) pages of a shelf, for infinite scroll; same books and order as {@link #storefront}, except
     * SUGGESTED is a seeded shuffle (the seed rides in the cursor) so scrolling on never repeats or skips a book.
     */
    @Transactional(readOnly = true)
    CursorPage<StorefrontBookResponse> feed(Shelf shelf, String cursor, int size) {
        int n = CursorPage.clamp(size);
        Limit limit = Limit.of(n + 1);
        boolean deals = shelf == Shelf.DEALS;
        List<Book> rows;
        Function<Book, String> next;
        if (shelf == Shelf.SUGGESTED) {
            record Key(long a, long c, long position) {
            }
            // first page: a fresh shuffle; position -1 is before every book
            var random = ThreadLocalRandom.current();
            Key k = cursor == null ? new Key(random.nextLong(1, SHUFFLE_PRIME), random.nextLong(SHUFFLE_PRIME), -1)
                    : Cursors.decode(cursor, shelf.name(), 3, v -> new Key(Long.parseLong(v[0]), Long.parseLong(v[1]), Long.parseLong(v[2])));
            rows = books.findOnStorefrontShuffled(deals, k.a(), k.c(), k.position(), limit);
            next = b -> Cursors.encode(shelf.name(), k.a(), k.c(), (b.getId() * k.a() + k.c()) % SHUFFLE_PRIME);
        } else {
            record Key(Instant createdAt, long id) {
            }
            Key k = cursor == null ? new Key(FAR_FUTURE, Long.MAX_VALUE)
                    : Cursors.decode(cursor, shelf.name(), 2, v -> new Key(Instant.parse(v[0]), Long.parseLong(v[1])));
            rows = books.findOnStorefrontAfter(deals, k.createdAt(), k.id(), limit);
            next = b -> Cursors.encode(shelf.name(), b.getCreatedAt(), b.getId());
        }
        Map<Long, ShopSummary> sellers = shops.summaries(rows.stream().map(Book::getShopId).collect(Collectors.toSet()));
        return CursorPage.of(rows, n, b -> toStorefront(b, sellers), next);
    }

    /**
     * Same visibility as the shelves. shortcut: shop slugs are editable, so renaming a shop 404s its old book URLs;
     * keep old shop slugs and 301 from them if that starts to cost search traffic.
     */
    @Transactional(readOnly = true)
    BookDetailResponse detail(String shopSlug, String slug) {
        Book b = books.findOnStorefront(false, shopSlug, slug).orElseThrow(BookService::notFound);
        List<String> urls = b.getImageKeys().stream().map(k -> storage.downloadUrl(k, DOWNLOAD_TTL).toString()).toList();
        return new BookDetailResponse(b.getId(), b.getSlug(), b.getTitle(), b.getAuthor(), b.getDescription(),
                b.getLanguage(), b.getPrice(), b.getDiscountedPrice(), b.getStock(), urls,
                shops.summaries(List.of(b.getShopId())).get(b.getShopId()));
    }

    @Transactional(readOnly = true)
    public Optional<Book> storefrontBook(Long id) {
        return books.findOnStorefrontById(false, id);
    }

    @Transactional(readOnly = true)
    public Map<Long, Book> findAllByIds(Collection<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return books.findAllById(ids).stream().collect(Collectors.toMap(Book::getId, Function.identity()));
    }

    @Transactional(readOnly = true)
    public Set<Long> storefrontBookIds(Collection<Long> ids) {
        if (ids.isEmpty()) return Set.of();
        return books.findOnStorefrontIds(ids);
    }

    private StorefrontBookResponse toStorefront(Book b, Map<Long, ShopSummary> sellers) {
        ShopSummary shop = sellers.get(b.getShopId());
        return new StorefrontBookResponse(b.getId(), b.getSlug(), b.getTitle(), b.getAuthor(), b.getPrice(),
                b.getDiscountedPrice(), storage.downloadUrl(b.getImageKeys().getFirst(), DOWNLOAD_TTL).toString(),
                shop.name(), shop.slug());
    }

    // Not @Transactional on create/update: the image check calls S3, which must not run inside a transaction.
    BookResponse create(Long ownerId, BookRequest r) {
        Long shopId = shops.sellingShopId(ownerId);
        checkImages(shopId, r.imageKeys());
        Book b = new Book();
        b.setShopId(shopId);
        b.setSlug(freeSlug(shopId, slugify(r.title())));
        b.setCreatedAt(Instant.now());
        return save(b, r);
    }

    /**
     * "Đắc Nhân Tâm!" → "dac-nhan-tam": diacritics dropped (đ by hand, it has no decomposition), runs of anything
     * else become one hyphen, at most MAX_SLUG chars; "book" when nothing is left (e.g. a Japanese title).
     * V19 backfills old rows with the SQL equivalent.
     */
    static String slugify(String title) {
        String ascii = Normalizer.normalize(title.replace('đ', 'd').replace('Đ', 'D'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        String slug = ascii.replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (slug.length() > MAX_SLUG) slug = slug.substring(0, MAX_SLUG).replaceAll("-$", "");
        return slug.isEmpty() ? "book" : slug;
    }

    /** {@code base}, or base-2, base-3... when the shop already has it (deleted books keep theirs: no URL reuse). */
    private String freeSlug(Long shopId, String base) {
        Set<String> taken = books.findSlugsLike(shopId, base);
        String slug = base;
        for (int n = 2; taken.contains(slug); n++) slug = base + "-" + n;
        return slug;
    }

    /** Images dropped from the list (replaced or removed) are deleted from storage once the new list is saved. */
    BookResponse update(Long ownerId, Long id, BookRequest r) {
        Book b = owned(shops.sellingShopId(ownerId), id);
        checkImages(b.getShopId(), r.imageKeys());
        List<String> dropped = new ArrayList<>(b.getImageKeys());
        dropped.removeAll(r.imageKeys());
        BookResponse saved = save(b, r);
        dropped.forEach(this::deleteImage);
        return saved;
    }

    @Transactional
    BookResponse setHidden(Long ownerId, Long id, boolean hidden) {
        Book b = owned(shops.sellingShopId(ownerId), id);
        b.setHidden(hidden);
        return toResponse(b);
    }

    /** Soft delete: the row stays for past orders, but the book is gone from the console and the storefront. */
    @Transactional
    void delete(Long ownerId, Long id) {
        owned(shops.sellingShopId(ownerId), id).setDeletedAt(Instant.now());
    }

    private BookResponse save(Book b, BookRequest r) {
        b.setTitle(r.title().trim());
        b.setAuthor(r.author().trim());
        b.setCategoryId(r.categoryId());
        b.setLanguage(r.language());
        b.setDescription(r.description() == null ? "" : Jsoup.clean(r.description(), HTML));
        b.setStock(r.stock());
        b.setPrice(r.price());
        b.setDiscountedPrice(r.discountedPrice());
        b.setImageKeys(new ArrayList<>(r.imageKeys()));
        try {
            return toResponse(books.saveAndFlush(b));
        } catch (DataIntegrityViolationException e) {
            // freeSlug checked first, so a slug clash means a concurrent create of the same title in this shop
            if (String.valueOf(e.getMessage()).contains("uq_books_shop_slug")) {
                throw ApiErrors.of(HttpStatus.CONFLICT, "book.slug-taken", "A book with the same title was just added");
            }
            // the other constraints are validated above: an unknown category
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "book.category-invalid", "Category not found");
        }
    }

    private Book owned(Long shopId, Long id) {
        return books.findByIdAndShopIdAndDeletedAtIsNull(id, shopId).orElseThrow(BookService::notFound);
    }

    private static ErrorResponseException notFound() {
        return ApiErrors.of(HttpStatus.NOT_FOUND, "book.not-found", "Book not found");
    }

    private void checkImages(Long shopId, List<String> keys) {
        String pattern = "books/" + shopId + "/[0-9a-f-]{36}";
        if (Set.copyOf(keys).size() != keys.size()
                || !keys.stream().allMatch(k -> k.matches(pattern) && storage.exists(k))) {
            throw imageInvalid();
        }
    }

    /**
     * Best effort, after the save committed: the book no longer references the file, so a failure only leaves an
     * orphan in the bucket and must not fail the seller's save.
     */
    private void deleteImage(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Could not delete replaced book image {}", key, e);
        }
    }

    private static ErrorResponseException imageInvalid() {
        return ApiErrors.of(HttpStatus.BAD_REQUEST, "book.image-invalid", "An image is missing or was not uploaded");
    }

    private BookResponse toResponse(Book b) {
        List<String> urls = b.getImageKeys().stream()
                .map(k -> storage.downloadUrl(k, DOWNLOAD_TTL).toString()).toList();
        // shortcut: orderCount is always 0, fill it from the orders table once the orders module exists.
        return new BookResponse(b.getId(), b.getSlug(), b.getTitle(), b.getAuthor(), b.getCategoryId(), b.getLanguage(),
                b.getDescription(), b.getStock(), b.getPrice(), b.getDiscountedPrice(), List.copyOf(b.getImageKeys()),
                urls, b.isHidden(), 0, b.getCreatedAt());
    }
}
