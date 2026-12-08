package com.example.book_store.book;

import com.example.book_store.web.CursorPage;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public (SecurityConfig permitAll): the storefront's books, by page number or by cursor. */
@RestController
@RequiredArgsConstructor
class BookController {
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
