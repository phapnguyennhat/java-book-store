package com.example.book_store.shop;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface ShopRepository extends JpaRepository<Shop, Long> {
    Optional<Shop> findByOwnerId(Long ownerId);

    Optional<Shop> findBySlug(String slug);

    boolean existsByOwnerId(Long ownerId);

    boolean existsBySlug(String slug);

    boolean existsBySlugAndIdNot(String slug, Long id);

    /** Shops the storefront shows (KYC approved, not locked), most recently verified first. */
    @Query(value = """
            select s from Shop s, ShopKyc k where k.shopId = s.id and s.locked = false
            and k.status = com.example.book_store.shop.KycStatus.APPROVED
            order by k.reviewedAt desc nulls last, s.id desc""",
            countQuery = """
            select count(s) from Shop s, ShopKyc k where k.shopId = s.id and s.locked = false
            and k.status = com.example.book_store.shop.KycStatus.APPROVED""")
    Page<Shop> findOnStorefront(Pageable pageable);

    /**
     * Keyset page of the same list: the shops after ({@code verifiedAt}, {@code id}). A shop never reviewed through
     * the admin flow counts as verified at {@code never}, which sorts it last as in findOnStorefront.
     */
    @Query("""
            select s from Shop s, ShopKyc k where k.shopId = s.id and s.locked = false
            and k.status = com.example.book_store.shop.KycStatus.APPROVED
            and (coalesce(k.reviewedAt, :never) < :verifiedAt
                 or (coalesce(k.reviewedAt, :never) = :verifiedAt and s.id < :id))
            order by coalesce(k.reviewedAt, :never) desc, s.id desc""")
    List<Shop> findOnStorefrontAfter(Instant never, Instant verifiedAt, long id, Limit limit);

    /** Writes only this column, so it cannot undo a concurrent lock or edit. */
    @Transactional
    @Modifying
    @Query("update Shop s set s.logoKey = :key where s.id = :id")
    void updateLogoKey(Long id, String key);
}
