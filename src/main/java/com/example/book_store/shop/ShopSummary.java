package com.example.book_store.shop;

/** A shop as other modules show it. {@code logoUrl} is presigned for an hour, null without a logo. */
public record ShopSummary(String name, String slug, String logoUrl) {
}
