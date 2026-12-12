package com.example.book_store.cart;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Instant;

record AddCartItemRequest(
        @NotNull Long bookId,
        @NotNull @Positive @Max(CartService.MAX_QUANTITY) Integer quantity) {
}

record UpdateCartItemRequest(
        @Positive @Max(CartService.MAX_QUANTITY) Integer quantity,
        Boolean selected) {
    /** Reported as field "anyFieldPresent": at least one of quantity or selected must be supplied. */
    @AssertTrue
    boolean isAnyFieldPresent() {
        return quantity != null || selected != null;
    }
}

record UpdateCartSelectionRequest(
        @NotNull Boolean selected,
        Long shopId) {
}

record CartItemResponse(
        Long id,
        Long bookId,
        String bookSlug,
        String title,
        String author,
        String coverUrl,
        long price,
        Long discountedPrice,
        int stock,
        int quantity,
        boolean selected,
        boolean available,
        Long shopId,
        String shopName,
        String shopSlug,
        String shopLogoUrl,
        Instant createdAt) {
}

record CartSummaryResponse(
        int itemCount,
        int totalQuantity,
        int selectedItemCount,
        int selectedQuantity,
        long selectedSubtotal,
        long selectedSavings) {
}
