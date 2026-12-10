package com.example.book_store.book;

import com.example.book_store.web.CursorPage;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Public (SecurityConfig permitAll): the storefront's books, by page number or by cursor. */
@RestController
@RequiredArgsConstructor
class BookController {
    /**
     * Client sort keys for a shop's catalog, mapped to JPQL expressions. Only these are accepted: the expressions go
     * into the query unescaped ({@link JpaSort#unsafe}), so client input must never reach it directly.
     */
    private static final Map<String, String> SHOP_SORTS = Map.of(
            "createdAt", "b.createdAt",
            "price", "coalesce(b.discountedPrice, b.price)",
            "title", "lower(b.title)");

    private final BookService books;

    /**
     * Offset pages, for numbered results (search): {@code ?shelf=NEW|DEALS|SUGGESTED} (default NEW), page size capped
     * at 100; the client's sort is ignored.
     */
    @GetMapping("/api/books")
    PagedModel<StorefrontBookResponse> list(@RequestParam(defaultValue = "NEW") Shelf shelf, Pageable pageable) {
        return books.storefront(shelf, pageable);
    }

    /**
     * Offset pages of one storefront shop's visible books, optionally filtered by {@code categoryId}. Sortable by
     * {@code sort=createdAt|price|title[,asc|desc]} (default newest first), unknown keys ignored. 404
     * {@code shop.not-found} when the shop isn't on the storefront.
     */
    @GetMapping("/api/shops/{slug}/books")
    PagedModel<StorefrontBookResponse> byShop(@PathVariable String slug,
                                              @RequestParam(required = false) Long categoryId,
                                              Pageable pageable) {
        return books.byShop(slug, categoryId, shopSort(pageable), pageable);
    }

    private static Sort shopSort(Pageable pageable) {
        Sort sort = Sort.unsorted();
        for (Sort.Order o : pageable.getSort()) {
            String expression = SHOP_SORTS.get(o.getProperty());
            if (expression != null) sort = sort.and(JpaSort.unsafe(o.getDirection(), expression));
        }
        if (sort.isUnsorted()) sort = JpaSort.unsafe(Sort.Direction.DESC, "b.createdAt");
        return sort.and(JpaSort.unsafe(Sort.Direction.DESC, "b.id"));
    }

    /** One book's page, by its URL {@code /books/{shopSlug}/{slug}}; 404 book.not-found when it isn't on the storefront. */
    @GetMapping("/api/books/{shopSlug}/{slug}")
    BookDetailResponse detail(@PathVariable String shopSlug, @PathVariable String slug) {
        return books.detail(shopSlug, slug);
    }

    /**
     * Cursor pages, for infinite scroll (carousels): first call without {@code cursor}, then pass back
     * {@code nextCursor} until it is null. {@code size} defaults to 12, capped at 100; 400 cursor.invalid for a cursor
     * that was not issued for this shelf.
     */
    @GetMapping("/api/feed/books")
    CursorPage<StorefrontBookResponse> feed(@RequestParam(defaultValue = "NEW") Shelf shelf,
                                            @RequestParam(required = false) String cursor,
                                            @RequestParam(defaultValue = "" + CursorPage.DEFAULT_SIZE) int size) {
        return books.feed(shelf, cursor, size);
    }
}
