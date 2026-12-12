package com.example.book_store.cart;

import com.example.book_store.book.Book;
import com.example.book_store.book.BookService;
import com.example.book_store.shop.ShopService;
import com.example.book_store.shop.ShopSummary;
import com.example.book_store.storage.FileStorage;
import com.example.book_store.web.ApiErrors;
import com.example.book_store.web.CursorPage;
import com.example.book_store.web.Cursors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
class CartService {
    static final int MAX_QUANTITY = 1000;
    private static final String CURSOR_KIND = "CART";
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");
    private static final Duration DOWNLOAD_TTL = Duration.ofHours(1);

    private final CartItemRepository cartItems;
    private final BookService books;
    private final ShopService shops;
    private final FileStorage storage;

    @Transactional(readOnly = true)
    CartSummaryResponse summary(Long userId) {
        List<CartItem> items = cartItems.findByUserId(userId);
        if (items.isEmpty()) {
            return new CartSummaryResponse(0, 0, 0, 0, 0, 0);
        }
        Set<Long> bookIds = items.stream().map(CartItem::getBookId).collect(Collectors.toSet());
        Map<Long, Book> booksById = books.findAllByIds(bookIds);
        Set<Long> storefrontIds = books.storefrontBookIds(bookIds);
        return computeSummary(items, booksById, storefrontIds);
    }

    @Transactional(readOnly = true)
    CursorPage<CartItemResponse> list(Long userId, String cursor, int size) {
        record Key(Instant createdAt, long id) {
        }
        int n = CursorPage.clamp(size);
        Key k = cursor == null ? new Key(FAR_FUTURE, Long.MAX_VALUE)
                : Cursors.decode(cursor, CURSOR_KIND, 2, v -> new Key(Instant.parse(v[0]), Long.parseLong(v[1])));
        List<CartItem> rows = cartItems.findAfter(userId, k.createdAt(), k.id(), Limit.of(n + 1));
        List<CartItem> slice = rows.size() > n ? rows.subList(0, n) : rows;
        if (slice.isEmpty()) {
            return new CursorPage<>(List.of(), null);
        }
        Set<Long> bookIds = slice.stream().map(CartItem::getBookId).collect(Collectors.toSet());
        Map<Long, Book> booksById = books.findAllByIds(bookIds);
        Set<Long> storefrontIds = books.storefrontBookIds(bookIds);
        Set<Long> shopIds = booksById.values().stream().map(Book::getShopId).collect(Collectors.toSet());
        Map<Long, ShopSummary> sellers = shopIds.isEmpty() ? Map.of() : shops.summaries(shopIds);
        return CursorPage.of(rows, n,
                item -> toResponse(item, booksById.get(item.getBookId()), storefrontIds, sellers),
                item -> Cursors.encode(CURSOR_KIND, item.getCreatedAt(), item.getId()));
    }

    @Transactional
    CartItemResponse addItem(Long userId, AddCartItemRequest r) {
        Book book = books.storefrontBook(r.bookId()).orElseThrow(CartService::bookNotFound);
        if (book.getStock() <= 0) {
            throw ApiErrors.of(HttpStatus.CONFLICT, "cart.out-of-stock", "This book is out of stock");
        }
        CartItem item = cartItems.findByUserIdAndBookId(userId, r.bookId()).orElse(null);
        int newQty = (item == null ? 0 : item.getQuantity()) + r.quantity();
        if (newQty > book.getStock()) {
            throw insufficientStock(book.getStock());
        }
        if (newQty > MAX_QUANTITY) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "cart.max-quantity",
                    "You can hold at most {0} copies of a book", MAX_QUANTITY);
        }
        Instant now = Instant.now();
        if (item == null) {
            item = new CartItem();
            item.setUserId(userId);
            item.setBookId(book.getId());
            item.setCreatedAt(now);
        }
        item.setQuantity(newQty);
        item.setSelected(true);
        item.setUpdatedAt(now);
        try {
            CartItem saved = cartItems.saveAndFlush(item);
            Map<Long, ShopSummary> sellers = shops.summaries(List.of(book.getShopId()));
            return toResponse(saved, book, Set.of(book.getId()), sellers);
        } catch (DataIntegrityViolationException e) {
            throw ApiErrors.of(HttpStatus.CONFLICT, "cart.conflict", "Cart changed, please try again");
        }
    }

    @Transactional
    CartItemResponse updateItem(Long userId, Long itemId, UpdateCartItemRequest r) {
        CartItem item = cartItems.findByIdAndUserId(itemId, userId).orElseThrow(CartService::itemNotFound);
        Book book = books.findAllByIds(List.of(item.getBookId())).get(item.getBookId());
        Set<Long> storefrontIds = book == null ? Set.of() : books.storefrontBookIds(List.of(book.getId()));
        boolean available = isAvailable(book, storefrontIds);

        if (r.quantity() != null) {
            if (!available) throw bookUnavailable();
            if (r.quantity() > book.getStock()) throw insufficientStock(book.getStock());
            item.setQuantity(r.quantity());
        }
        if (r.selected() != null) {
            if (r.selected()) {
                if (!available) throw bookUnavailable();
                if (item.getQuantity() > book.getStock()) throw insufficientStock(book.getStock());
            }
            item.setSelected(r.selected());
        }
        item.setUpdatedAt(Instant.now());
        CartItem saved = cartItems.saveAndFlush(item);
        Map<Long, ShopSummary> sellers = book == null ? Map.of() : shops.summaries(List.of(book.getShopId()));
        return toResponse(saved, book, storefrontIds, sellers);
    }

    @Transactional
    CartSummaryResponse updateSelection(Long userId, UpdateCartSelectionRequest r) {
        List<CartItem> items = cartItems.findByUserId(userId);
        if (items.isEmpty()) {
            return new CartSummaryResponse(0, 0, 0, 0, 0, 0);
        }
        Set<Long> bookIds = items.stream().map(CartItem::getBookId).collect(Collectors.toSet());
        Map<Long, Book> booksById = books.findAllByIds(bookIds);
        Set<Long> storefrontIds = books.storefrontBookIds(bookIds);
        Instant now = Instant.now();

        for (CartItem item : items) {
            Book b = booksById.get(item.getBookId());
            if (r.shopId() != null && (b == null || !r.shopId().equals(b.getShopId()))) {
                continue;
            }
            boolean nextSelected = r.selected() && isSelectable(b, item, storefrontIds);
            if (item.isSelected() != nextSelected) {
                item.setSelected(nextSelected);
                item.setUpdatedAt(now);
            }
        }
        cartItems.saveAllAndFlush(items);
        return computeSummary(items, booksById, storefrontIds);
    }

    @Transactional
    void deleteItem(Long userId, Long itemId) {
        CartItem item = cartItems.findByIdAndUserId(itemId, userId).orElseThrow(CartService::itemNotFound);
        cartItems.delete(item);
    }

    @Transactional
    void deleteSelected(Long userId) {
        cartItems.deleteByUserIdAndSelectedTrue(userId);
    }

    private CartSummaryResponse computeSummary(List<CartItem> items, Map<Long, Book> booksById,
                                               Set<Long> storefrontIds) {
        int totalQuantity = 0;
        int selectedItemCount = 0;
        int selectedQuantity = 0;
        long selectedSubtotal = 0;
        long selectedSavings = 0;

        for (CartItem item : items) {
            totalQuantity += item.getQuantity();
            if (!item.isSelected()) continue;
            Book b = booksById.get(item.getBookId());
            if (!isSelectable(b, item, storefrontIds)) continue;
            long unitPrice = effectivePrice(b);
            selectedItemCount++;
            selectedQuantity += item.getQuantity();
            selectedSubtotal += unitPrice * item.getQuantity();
            selectedSavings += (b.getPrice() - unitPrice) * item.getQuantity();
        }
        return new CartSummaryResponse(items.size(), totalQuantity, selectedItemCount, selectedQuantity,
                selectedSubtotal, selectedSavings);
    }

    private CartItemResponse toResponse(CartItem item, Book b, Set<Long> storefrontIds,
                                        Map<Long, ShopSummary> sellers) {
        if (b == null) {
            return new CartItemResponse(item.getId(), item.getBookId(), "", "", "", null, 0, null, 0,
                    item.getQuantity(), false, false, null, "", "", null, item.getCreatedAt());
        }
        boolean available = isAvailable(b, storefrontIds);
        String coverUrl = b.getImageKeys().isEmpty() ? null
                : storage.downloadUrl(b.getImageKeys().getFirst(), DOWNLOAD_TTL).toString();
        ShopSummary shop = sellers.get(b.getShopId());
        return new CartItemResponse(
                item.getId(),
                b.getId(),
                b.getSlug(),
                b.getTitle(),
                b.getAuthor(),
                coverUrl,
                b.getPrice(),
                b.getDiscountedPrice(),
                b.getStock(),
                item.getQuantity(),
                item.isSelected() && available && item.getQuantity() <= b.getStock(),
                available,
                b.getShopId(),
                shop == null ? "" : shop.name(),
                shop == null ? "" : shop.slug(),
                shop == null ? null : shop.logoUrl(),
                item.getCreatedAt());
    }

    private static boolean isAvailable(Book b, Set<Long> storefrontIds) {
        return b != null && storefrontIds.contains(b.getId()) && b.getStock() > 0;
    }

    private static boolean isSelectable(Book b, CartItem item, Set<Long> storefrontIds) {
        return isAvailable(b, storefrontIds) && item.getQuantity() <= b.getStock();
    }

    private static long effectivePrice(Book b) {
        return b.getDiscountedPrice() != null ? b.getDiscountedPrice() : b.getPrice();
    }

    private static ErrorResponseException bookNotFound() {
        return ApiErrors.of(HttpStatus.NOT_FOUND, "book.not-found", "Book not found");
    }

    private static ErrorResponseException itemNotFound() {
        return ApiErrors.of(HttpStatus.NOT_FOUND, "cart.item-not-found", "Cart item not found");
    }

    private static ErrorResponseException bookUnavailable() {
        return ApiErrors.of(HttpStatus.CONFLICT, "cart.book-unavailable", "This book is no longer available");
    }

    private static ErrorResponseException insufficientStock(int stock) {
        return ApiErrors.of(HttpStatus.CONFLICT, "cart.insufficient-stock",
                "Only {0} copies left in stock", stock);
    }
}
