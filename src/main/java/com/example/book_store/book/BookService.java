package com.example.book_store.book;

import com.example.book_store.shop.ShopService;
import com.example.book_store.storage.FileStorage;
import com.example.book_store.web.ApiErrors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A seller's own catalog (scoped to the caller's KYC-approved shop), and the public storefront listing. */
@Slf4j
@Service
@RequiredArgsConstructor
class BookService {
    static final int MAX_IMAGES = 5;
    static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);
    private static final Duration DOWNLOAD_TTL = Duration.ofHours(1);
    /** What the rich-text editor produces: paragraphs, headings, lists, emphasis, quotes and links (rel=nofollow). */
    private static final Safelist HTML = Safelist.basic().addTags("h2", "h3", "s");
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
        Map<Long, String> shopNames = shops.names(page.map(Book::getShopId).toSet());
        return new PagedModel<>(page.map(b -> new StorefrontBookResponse(b.getId(), b.getTitle(), b.getAuthor(),
                b.getPrice(), b.getDiscountedPrice(), storage.downloadUrl(b.getImageKeys().getFirst(), DOWNLOAD_TTL).toString(),
                shopNames.get(b.getShopId()))));
    }

    // Not @Transactional on create/update: the image check calls S3, which must not run inside a transaction.
    BookResponse create(Long ownerId, BookRequest r) {
        Long shopId = shops.sellingShopId(ownerId);
        checkImages(shopId, r.imageKeys());
        Book b = new Book();
        b.setShopId(shopId);
        b.setCreatedAt(Instant.now());
        return save(b, r);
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
        } catch (DataIntegrityViolationException e) { // the other constraints are validated above: an unknown category
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "book.category-invalid", "Category not found");
        }
    }

    private Book owned(Long shopId, Long id) {
        return books.findByIdAndShopIdAndDeletedAtIsNull(id, shopId).orElseThrow(
                () -> ApiErrors.of(HttpStatus.NOT_FOUND, "book.not-found", "Book not found"));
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
        return new BookResponse(b.getId(), b.getTitle(), b.getAuthor(), b.getCategoryId(), b.getLanguage(),
                b.getDescription(), b.getStock(), b.getPrice(), b.getDiscountedPrice(), List.copyOf(b.getImageKeys()),
                urls, b.isHidden(), 0, b.getCreatedAt());
    }
}
