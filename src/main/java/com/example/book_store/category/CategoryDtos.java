package com.example.book_store.category;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.net.URL;
import java.time.Instant;
import java.util.List;
import java.util.Map;

record CategoryRequest(@NotBlank @Size(max = 100) String nameEn, @NotBlank @Size(max = 100) String nameVi,
                       @NotBlank @Size(max = 255) String imageKey) {
}

/**
 * {@code imageUrl} is a short-lived presigned GET (null for the seeded fallback, which has no image). {@code imageKey}
 * lets an edit that keeps the image send it back unchanged.
 */
record CategoryResponse(Long id, String nameEn, String nameVi, String imageKey, String imageUrl, boolean fallback) {
}

/** Storefront view: no storage key. {@code imageUrl} is a presigned GET valid for an hour, null until an admin adds one. */
record PublicCategoryResponse(Long id, String nameEn, String nameVi, String imageUrl) {
}

/** Every category id, in the new display order. */
record CategoryOrderRequest(@NotNull List<@NotNull Long> ids) {
}

record ImageUploadRequest(@NotBlank String contentType, @Positive @Max(CategoryService.MAX_IMAGE_SIZE) long size) {
}

/** Client uploads with {@code PUT uploadUrl}, sending exactly these headers, then submits {@code key} as imageKey. */
record ImageUploadResponse(String key, URL uploadUrl, Map<String, String> headers, Instant expiresAt) {
}
