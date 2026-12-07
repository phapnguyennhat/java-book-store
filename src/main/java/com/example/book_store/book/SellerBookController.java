package com.example.book_store.book;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

/** The signed-in seller's books. 404 shop.not-found without a shop, 403 shop.not-approved until KYC is approved. */
@RestController
@RequestMapping("/api/my-shop/books")
@RequiredArgsConstructor
class SellerBookController {
    private final BookService books;

    /** Newest first, page size capped at 100. Includes hidden books. */
    @GetMapping
    PagedModel<BookResponse> list(@AuthenticationPrincipal Jwt jwt, Pageable pageable) {
        return books.list(userId(jwt), pageable);
    }

    /** Step 1 per image: get a presigned URL, PUT the image to it directly, then send the key in imageKeys. */
    @PostMapping("/upload-urls")
    BookImageUploadResponse uploadUrl(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BookImageUploadRequest r) {
        return books.uploadUrl(userId(jwt), r);
    }

    @PostMapping
    ResponseEntity<BookResponse> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BookRequest r) {
        BookResponse b = books.create(userId(jwt), r);
        return ResponseEntity.created(URI.create("/api/my-shop/books/" + b.id())).body(b);
    }

    @PutMapping("/{id}")
    BookResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id, @Valid @RequestBody BookRequest r) {
        return books.update(userId(jwt), id, r);
    }

    /** {"hidden":true} takes the book off the storefront without deleting it. */
    @PutMapping("/{id}/visibility")
    BookResponse visibility(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id, @Valid @RequestBody VisibilityRequest r) {
        return books.setHidden(userId(jwt), id, r.hidden());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        books.delete(userId(jwt), id);
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
