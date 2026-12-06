package com.example.book_store.category;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Public (SecurityConfig permitAll): the storefront's genre list. */
@RestController
@RequestMapping("/api/categories")
@RequiredArgsConstructor
class CategoryController {
    private final CategoryService categories;

    @GetMapping
    List<PublicCategoryResponse> list() {
        return categories.publicList();
    }
}
