package com.example.book_store.shop;

import com.example.book_store.auth.AccountDeleted;
import com.example.book_store.storage.FileStorage;
import com.example.book_store.web.ApiErrors;
import com.example.book_store.web.CursorPage;
import com.example.book_store.web.Cursors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class ShopService {
    static final long MAX_LOGO_SIZE = 5 * 1024 * 1024;
    private static final Set<String> LOGO_TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final Duration UPLOAD_TTL = Duration.ofMinutes(10);
    /** Stands in for a missing reviewedAt in the feed's keyset (sorts last); FAR_FUTURE starts the walk. */
    private static final Instant NEVER = Instant.EPOCH;
    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");

    private final ShopRepository shops;
    private final ShopKycRepository kycs;
    private final FileStorage storage;

    MyShopResponse create(Long ownerId, ShopRequest r) {
        if (shops.existsByOwnerId(ownerId)) throw alreadyExists();
        if (shops.existsBySlug(r.slug())) throw slugTaken();
        Shop shop = apply(Shop.builder().ownerId(ownerId).build(), r);
        try {
            return MyShopResponse.of(shops.saveAndFlush(shop), null, null);
        } catch (DataIntegrityViolationException e) { // a concurrent request won the unique owner/slug
            throw shops.existsByOwnerId(ownerId) ? alreadyExists() : slugTaken();
        }
    }

    @Transactional
    MyShopResponse update(Long ownerId, ShopRequest r) {
        Shop shop = owned(ownerId);
        if (shops.existsBySlugAndIdNot(r.slug(), shop.getId())) throw slugTaken();
        try {
            shops.saveAndFlush(apply(shop, r)); // UPDATE now, not at commit, so a unique violation is caught here
        } catch (DataIntegrityViolationException e) { // a concurrent request took the slug after our check
            throw slugTaken();
        }
        return MyShopResponse.of(shop, kycs.findById(shop.getId()).orElse(null), logoUrl(shop));
    }

    @Transactional(readOnly = true)
    MyShopResponse mine(Long ownerId) {
        Shop shop = owned(ownerId);
        return MyShopResponse.of(shop, kycs.findById(shop.getId()).orElse(null), logoUrl(shop));
    }

    UploadUrlResponse logoUploadUrl(Long ownerId, LogoUploadRequest r) {
        Long shopId = owned(ownerId).getId();
        if (!LOGO_TYPES.contains(r.contentType())) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "shop.logo-content-type", "Content type not allowed",
                    r.contentType());
        }
        // the shop id in the key is what later proves the image was uploaded for this shop
        String key = "shops/%d/%s".formatted(shopId, UUID.randomUUID());
        return new UploadUrlResponse(key, storage.uploadUrl(key, r.contentType(), r.size(), UPLOAD_TTL),
                Map.of("Content-Type", r.contentType(), "Content-Length", String.valueOf(r.size())),
                Instant.now().plus(UPLOAD_TTL));
    }

    // Not @Transactional: the S3 calls must not run inside a transaction.
    MyShopResponse setLogo(Long ownerId, String key) {
        Shop shop = owned(ownerId);
        if (!key.matches("shops/" + shop.getId() + "/[0-9a-f-]{36}") || !storage.exists(key)) {
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "shop.logo-invalid", "Image is missing or was not uploaded");
        }
        shops.updateLogoKey(shop.getId(), key);
        String old = shop.getLogoKey();
        if (old != null && !old.equals(key)) deleteLogo(old);
        return mine(ownerId);
    }

    /** Best effort, after the save committed: a failure only leaves an orphan in the bucket. */
    private void deleteLogo(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Could not delete replaced shop logo {}", key, e);
        }
    }

    /** Only approved, unlocked shops are public; anything else looks like it does not exist. */
    @Transactional(readOnly = true)
    ShopResponse publicBySlug(String slug) {
        Shop shop = shops.findBySlug(slug).filter(s -> !s.isLocked()).orElseThrow(ShopService::notFound);
        ShopKyc kyc = kycs.findById(shop.getId()).filter(k -> k.getStatus() == KycStatus.APPROVED)
                .orElseThrow(ShopService::notFound);
        return ShopResponse.of(shop, logoUrl(shop), kyc.getReviewedAt());
    }

    /** Id of an approved, unlocked shop by slug; 404 shop.not-found otherwise. */
    @Transactional(readOnly = true)
    public Long storefrontShopId(String slug) {
        return shops.findBySlug(slug).filter(s -> !s.isLocked())
                .filter(s -> kycs.findById(s.getId()).map(k -> k.getStatus() == KycStatus.APPROVED).orElse(false))
                .map(Shop::getId)
                .orElseThrow(ShopService::notFound);
    }

    /**
     * The storefront's shops, most recently verified first; the client's sort is ignored.
     * shortcut: not ranked by sales yet; rank by orders once the orders module exists.
     */
    @Transactional(readOnly = true)
    PagedModel<StorefrontShopResponse> storefront(Pageable pageable) {
        var page = shops.findOnStorefront(PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
        Map<Long, Instant> verifiedAt = verifiedAt(page.map(Shop::getId).toList());
        return new PagedModel<>(page.map(s -> toStorefront(s, verifiedAt)));
    }

    /** Keyset (cursor) pages of {@link #storefront}, for infinite scroll. */
    @Transactional(readOnly = true)
    CursorPage<StorefrontShopResponse> feed(String cursor, int size) {
        record Key(Instant verifiedAt, long id) {
        }
        int n = CursorPage.clamp(size);
        Key k = cursor == null ? new Key(FAR_FUTURE, Long.MAX_VALUE)
                : Cursors.decode(cursor, "SHOPS", 2, v -> new Key(Instant.parse(v[0]), Long.parseLong(v[1])));
        List<Shop> rows = shops.findOnStorefrontAfter(NEVER, k.verifiedAt(), k.id(), Limit.of(n + 1));
        Map<Long, Instant> verifiedAt = verifiedAt(rows.stream().map(Shop::getId).toList());
        return CursorPage.of(rows, n, s -> toStorefront(s, verifiedAt),
                s -> Cursors.encode("SHOPS", Objects.requireNonNullElse(verifiedAt.get(s.getId()), NEVER), s.getId()));
    }

    /** KYC approval time by shop id; values may be null (approved outside the review flow), hence a HashMap. */
    private Map<Long, Instant> verifiedAt(List<Long> shopIds) {
        Map<Long, Instant> verifiedAt = new HashMap<>();
        kycs.findAllById(shopIds).forEach(k -> verifiedAt.put(k.getShopId(), k.getReviewedAt()));
        return verifiedAt;
    }

    private StorefrontShopResponse toStorefront(Shop s, Map<Long, Instant> verifiedAt) {
        return new StorefrontShopResponse(s.getId(), s.getName(), s.getSlug(), logoUrl(s), verifiedAt.get(s.getId()));
    }

    /** Admin lock/unlock. Idempotent: locking a locked shop is not an error. */
    @Transactional
    void setLocked(Long shopId, boolean locked) {
        shops.findById(shopId).orElseThrow(ShopService::notFound).setLocked(locked);
    }

    /** A deleted owner can't fulfil orders: hide the shop (and its contact details) from the storefront. */
    @EventListener
    void onAccountDeleted(AccountDeleted e) {
        shops.findByOwnerId(e.userId()).ifPresent(shop -> {
            shop.setLocked(true);
            shops.saveAndFlush(shop);
        });
    }

    /** The seller of each shop id, for books on the storefront. */
    @Transactional(readOnly = true)
    public Map<Long, ShopSummary> summaries(Collection<Long> ids) {
        return shops.findAllById(ids).stream().collect(Collectors.toMap(Shop::getId,
                s -> new ShopSummary(s.getName(), s.getSlug(), logoUrl(s))));
    }

    /** The owner's shop id, for selling: 404 shop.not-found without a shop, 403 shop.not-approved until KYC is approved. */
    @Transactional(readOnly = true)
    public Long sellingShopId(Long ownerId) {
        Shop shop = owned(ownerId);
        boolean approved = kycs.findById(shop.getId()).map(k -> k.getStatus() == KycStatus.APPROVED).orElse(false);
        if (!approved) throw ApiErrors.of(HttpStatus.FORBIDDEN, "shop.not-approved", "Your shop is not approved yet");
        return shop.getId();
    }

    Shop owned(Long ownerId) {
        return shops.findByOwnerId(ownerId).orElseThrow(ShopService::notFound);
    }

    private String logoUrl(Shop s) {
        return s.getLogoKey() == null ? null : storage.downloadUrl(s.getLogoKey(), Duration.ofHours(1)).toString();
    }

    private static Shop apply(Shop s, ShopRequest r) {
        s.setName(r.name().trim());
        s.setSlug(r.slug());
        s.setDescription(r.description());
        s.setPhone(r.phone());
        s.setEmail(r.email().trim().toLowerCase());
        s.setPickupAddress(r.pickupAddress().trim());
        s.setPickupLat(r.pickupLat());
        s.setPickupLng(r.pickupLng());
        return s;
    }

    static ErrorResponseException notFound() {
        return ApiErrors.of(HttpStatus.NOT_FOUND, "shop.not-found", "Shop not found");
    }

    private static ErrorResponseException alreadyExists() {
        return ApiErrors.of(HttpStatus.CONFLICT, "shop.already-exists", "You already have a shop");
    }

    private static ErrorResponseException slugTaken() {
        return ApiErrors.of(HttpStatus.CONFLICT, "shop.slug-taken", "Slug is already taken");
    }
}
