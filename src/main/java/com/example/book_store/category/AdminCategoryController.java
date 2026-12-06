package com.example.book_store.category;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;

/** ADMIN only (SecurityConfig: /api/admin/**). */
@RestController
@RequestMapping("/api/admin/categories")
@RequiredArgsConstructor
class AdminCategoryController {
    private final CategoryService categories;

    @GetMapping
    List<CategoryResponse> list() {
        return categories.list();
    }

    /** Step 1: get a presigned URL, PUT the image to it directly, then send the returned key as imageKey. */
    @PostMapping("/upload-urls")
    ImageUploadResponse uploadUrl(@Valid @RequestBody ImageUploadRequest r) {
        return categories.uploadUrl(r);
    }

    @PostMapping
    ResponseEntity<CategoryResponse> create(@Valid @RequestBody CategoryRequest r) {
        CategoryResponse c = categories.create(r);
        return ResponseEntity.created(URI.create("/api/admin/categories/" + c.id())).body(c);
    }

    /** Send every id in the new order; 409 category.order-stale if the list no longer matches (added/deleted meanwhile). */
    @PutMapping("/order")
    List<CategoryResponse> reorder(@Valid @RequestBody CategoryOrderRequest r) {
        return categories.reorder(r.ids());
    }

    @PutMapping("/{id}")
    CategoryResponse update(@PathVariable Long id, @Valid @RequestBody CategoryRequest r) {
        return categories.update(id, r);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable Long id) {
        categories.delete(id);
    }
}
