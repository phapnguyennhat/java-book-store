package com.example.book_store.category;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Public (SecurityConfig permitAll): the storefront's genre list and per-shop genres. */
@RestController
@RequiredArgsConstructor
class CategoryController {
    private final CategoryService categories;

    @GetMapping("/api/categories")
    List<PublicCategoryResponse> list() {
        return categories.publicList();
    }

    @GetMapping("/api/shops/{slug}/categories")
    List<PublicCategoryResponse> forShop(@PathVariable String slug) {
        return categories.forShop(slug);
    }
}
