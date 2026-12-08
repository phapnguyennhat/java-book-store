package com.example.book_store.shop;

import com.example.book_store.auth.AccountDeleted;
import com.example.book_store.web.ApiErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ShopService {
    private final ShopRepository shops;
    private final ShopKycRepository kycs;

    MyShopResponse create(Long ownerId, ShopRequest r) {
        if (shops.existsByOwnerId(ownerId)) throw alreadyExists();
        if (shops.existsBySlug(r.slug())) throw slugTaken();
        Shop shop = apply(Shop.builder().ownerId(ownerId).build(), r);
        try {
            return MyShopResponse.of(shops.saveAndFlush(shop), null);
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
        return MyShopResponse.of(shop, kycs.findById(shop.getId()).orElse(null));
    }

    @Transactional(readOnly = true)
    MyShopResponse mine(Long ownerId) {
        Shop shop = owned(ownerId);
        return MyShopResponse.of(shop, kycs.findById(shop.getId()).orElse(null));
    }

    /** Only approved, unlocked shops are public; anything else looks like it does not exist. */
    @Transactional(readOnly = true)
    ShopResponse publicBySlug(String slug) {
        return shops.findBySlug(slug).filter(s -> !s.isLocked())
                .filter(s -> kycs.findById(s.getId()).map(k -> k.getStatus() == KycStatus.APPROVED).orElse(false))
                .map(ShopResponse::of).orElseThrow(ShopService::notFound);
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

    /** Shop names by id, for listings that show the seller. */
    @Transactional(readOnly = true)
    public Map<Long, String> names(Collection<Long> ids) {
        return shops.findAllById(ids).stream().collect(Collectors.toMap(Shop::getId, Shop::getName));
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

    private static Shop apply(Shop s, ShopRequest r) {
        s.setName(r.name().trim());
        s.setSlug(r.slug());
        s.setDescription(r.description());
        s.setPhone(r.phone());
        s.setEmail(r.email().trim().toLowerCase());
        s.setPickupAddress(r.pickupAddress().trim());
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
