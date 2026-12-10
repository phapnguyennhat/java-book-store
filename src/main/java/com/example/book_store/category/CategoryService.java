package com.example.book_store.category;

import com.example.book_store.shop.ShopService;
import com.example.book_store.storage.FileStorage;
import com.example.book_store.web.ApiErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
class CategoryService {
    static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;
    private static final Set<String> IMAGE_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);
    private static final Duration DOWNLOAD_TTL = Duration.ofHours(1);

    private final CategoryRepository categories;
    private final ShopService shops;
    private final FileStorage storage;

    ImageUploadResponse uploadUrl(ImageUploadRequest r) {
        if (!IMAGE_TYPES.contains(r.contentType())) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "category.content-type", "Content type not allowed", r.contentType());
        }
        String key = "categories/" + UUID.randomUUID();
        return new ImageUploadResponse(key, storage.uploadUrl(key, r.contentType(), r.size(), UPLOAD_TTL),
                Map.of("Content-Type", r.contentType(), "Content-Length", String.valueOf(r.size())),
                Instant.now().plus(UPLOAD_TTL));
    }

    @Transactional(readOnly = true)
    List<CategoryResponse> list() {
        return categories.findAllByOrderByPositionAscIdAsc().stream().map(this::toResponse).toList();
    }

    /** Same order as the admin list. */
    @Transactional(readOnly = true)
    List<PublicCategoryResponse> publicList() {
        return list().stream()
                .map(c -> new PublicCategoryResponse(c.id(), c.nameEn(), c.nameVi(), c.imageUrl()))
                .toList();
    }

    /** Categories in which this approved, unlocked shop currently has storefront-visible books; same display order. */
    @Transactional(readOnly = true)
    List<PublicCategoryResponse> forShop(String shopSlug) {
        Long shopId = shops.storefrontShopId(shopSlug);
        return categories.findForShop(shopId).stream()
                .map(this::toResponse)
                .map(c -> new PublicCategoryResponse(c.id(), c.nameEn(), c.nameVi(), c.imageUrl()))
                .toList();
    }

    // Not @Transactional on create/update: the image check calls S3, which must not run inside a transaction.
    CategoryResponse create(CategoryRequest r) {
        checkImage(r.imageKey());
        Category c = new Category();
        c.setPosition(categories.nextPosition()); // new categories go last
        return save(c, r);
    }

    CategoryResponse update(Long id, CategoryRequest r) {
        Category c = find(id);
        checkImage(r.imageKey());
        return save(c, r);
    }

    /** The ids must be exactly the current categories, each once: a stale list would silently misplace the rest. */
    @Transactional
    List<CategoryResponse> reorder(List<Long> ids) {
        List<Category> all = categories.findAll();
        Map<Long, Category> byId = new HashMap<>();
        all.forEach(c -> byId.put(c.getId(), c));
        if (ids.size() != all.size() || !byId.keySet().equals(new HashSet<>(ids))) {
            throw ApiErrors.of(HttpStatus.CONFLICT, "category.order-stale", "The category list changed, reload and try again");
        }
        for (int i = 0; i < ids.size(); i++) byId.get(ids.get(i)).setPosition(i);
        categories.flush();
        return list();
    }

    /** Books of the category fall back to "Other" in the database (FK ON DELETE SET DEFAULT). */
    @Transactional
    void delete(Long id) {
        Category c = find(id);
        if (c.getId() == Category.FALLBACK_ID) {
            throw ApiErrors.of(HttpStatus.CONFLICT, "category.fallback", "The fallback category cannot be deleted");
        }
        categories.delete(c);
        categories.flush();
    }

    private CategoryResponse save(Category c, CategoryRequest r) {
        c.setNameEn(r.nameEn().trim());
        c.setNameVi(r.nameVi().trim());
        c.setImageKey(r.imageKey());
        try {
            return toResponse(categories.saveAndFlush(c));
        } catch (DataIntegrityViolationException e) { // the only constraints: case-insensitive unique names
            throw ApiErrors.of(HttpStatus.CONFLICT, "category.name-taken", "A category with this name already exists");
        }
    }

    private Category find(Long id) {
        return categories.findById(id).orElseThrow(
                () -> ApiErrors.of(HttpStatus.NOT_FOUND, "category.not-found", "Category not found"));
    }

    private void checkImage(String key) {
        if (!key.matches("categories/[0-9a-f-]{36}") || !storage.exists(key)) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "category.image-invalid", "Image is missing or was not uploaded");
        }
    }

    private CategoryResponse toResponse(Category c) {
        String url = c.getImageKey() == null ? null : storage.downloadUrl(c.getImageKey(), DOWNLOAD_TTL).toString();
        return new CategoryResponse(c.getId(), c.getNameEn(), c.getNameVi(), c.getImageKey(), url, c.getId() == Category.FALLBACK_ID);
    }
}
