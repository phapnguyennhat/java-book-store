package com.example.book_store.book;

import jakarta.validation.constraints.*;

import java.net.URL;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** {@code description} is HTML; tags outside a small safe list are stripped. Prices are whole VND. */
record BookRequest(
        @NotBlank @Size(max = 255) String title,
        @NotBlank @Size(max = 255) String author,
        @NotNull Long categoryId,
        @NotNull BookLanguage language,
        @Size(max = 20_000) String description,
        @NotNull @PositiveOrZero @Max(1_000_000) Integer stock,
        @NotNull @Positive @Max(1_000_000_000) Long price,
        @Positive Long discountedPrice,
        @NotNull @Size(min = 1, max = BookService.MAX_IMAGES) List<@NotBlank String> imageKeys) {

    /** Reported as field "discountedPrice": a discount must be lower than the price. */
    @AssertTrue
    boolean isDiscountedPrice() {
        return discountedPrice == null || price == null || discountedPrice < price;
    }
}

/**
 * {@code imageUrls} are presigned GETs valid for an hour, in the same order as {@code imageKeys} (sent back unchanged
 * by an edit that keeps them).
 */
record BookResponse(Long id, String title, String author, Long categoryId, BookLanguage language, String description,
                    int stock, long price, Long discountedPrice, List<String> imageKeys, List<String> imageUrls,
                    boolean hidden, long orderCount, Instant createdAt) {
}

/** A book on the storefront. {@code price} is the list price; the buyer pays {@code discountedPrice} when set. */
record StorefrontBookResponse(Long id, String title, String author, long price, Long discountedPrice, String coverUrl,
                              String shopName) {
}

/** Storefront shelves; see BookService.storefront. */
enum Shelf {
    NEW, DEALS, SUGGESTED
}

record VisibilityRequest(@NotNull Boolean hidden) {
}

record BookImageUploadRequest(@NotBlank String contentType, @Positive @Max(BookService.MAX_IMAGE_SIZE) long size) {
}

/** Client uploads with {@code PUT uploadUrl}, sending exactly these headers, then sends {@code key} in imageKeys. */
record BookImageUploadResponse(String key, URL uploadUrl, Map<String, String> headers, Instant expiresAt) {
}
