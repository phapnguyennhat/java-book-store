package com.example.book_store.book;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public (SecurityConfig permitAll): the storefront's books. */
@RestController
@RequestMapping("/api/books")
@RequiredArgsConstructor
class BookController {
    private final BookService books;

    /** {@code ?shelf=NEW|DEALS|SUGGESTED} (default NEW), page size capped at 100; the client's sort is ignored. */
    @GetMapping
    PagedModel<StorefrontBookResponse> list(@RequestParam(defaultValue = "NEW") Shelf shelf, Pageable pageable) {
        return books.storefront(shelf, pageable);
    }
}
