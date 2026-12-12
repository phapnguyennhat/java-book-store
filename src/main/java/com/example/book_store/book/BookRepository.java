package com.example.book_store.book;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

interface BookRepository extends JpaRepository<Book, Long> {
    /** What the storefront may show: not deleted or hidden, with a cover, from an unlocked shop whose KYC is approved. */
    String ON_STOREFRONT = """
            select b from Book b where b.deletedAt is null and b.hidden = false and b.imageKeys is not empty
            and (:discountedOnly = false or b.discountedPrice is not null)
            and exists (select 1 from Shop s, ShopKyc k where s.id = b.shopId and k.shopId = s.id
                        and s.locked = false and k.status = com.example.book_store.shop.KycStatus.APPROVED)""";
    /**
     * A deterministic shuffle: (id * a + c) mod p, p = 2^31 - 1 (prime). With 0 < a < p it gives every id below p its
     * own position, so the same (a, c) always gives the same order and a cursor can continue it.
     */
    String SHUFFLED = "mod(b.id * :a + :c, 2147483647)";

    Page<Book> findByShopIdAndDeletedAtIsNull(Long shopId, Pageable pageable);

    Optional<Book> findByIdAndShopIdAndDeletedAtIsNull(Long id, Long shopId);

    @Query(ON_STOREFRONT)
    Page<Book> findOnStorefront(boolean discountedOnly, Pageable pageable);

    /** Visible books of one approved, unlocked shop (verified by the caller), optionally filtered by category. */
    @Query("""
            select b from Book b
            where b.shopId = :shopId and b.deletedAt is null and b.hidden = false and b.imageKeys is not empty
              and (:categoryId is null or b.categoryId = :categoryId)""")
    Page<Book> findShopOnStorefront(Long shopId, Long categoryId, Pageable pageable);

    /** One storefront book by its URL. Pass discountedOnly false: ON_STOREFRONT only needs it bound. */
    @Query(ON_STOREFRONT + " and b.slug = :slug and b.shopId = (select s2.id from Shop s2 where s2.slug = :shopSlug)")
    Optional<Book> findOnStorefront(boolean discountedOnly, String shopSlug, String slug);

    /** The shop's slugs equal to {@code base} or {@code base-...}; base is [a-z0-9-], so nothing to escape in LIKE. */
    @Query("select b.slug from Book b where b.shopId = :shopId and (b.slug = :base or b.slug like concat(:base, '-%'))")
    Set<String> findSlugsLike(Long shopId, String base);

    /** Keyset page, newest first: the books after ({@code createdAt}, {@code id}). */
    @Query(ON_STOREFRONT + """
             and (b.createdAt < :createdAt or (b.createdAt = :createdAt and b.id < :id))
            order by b.createdAt desc, b.id desc""")
    List<Book> findOnStorefrontAfter(boolean discountedOnly, Instant createdAt, long id, Limit limit);

    /** Keyset page of the (a, c) shuffle: the books whose shuffle position is after {@code position}. */
    @Query(ON_STOREFRONT + " and " + SHUFFLED + " > :position order by " + SHUFFLED)
    List<Book> findOnStorefrontShuffled(boolean discountedOnly, long a, long c, long position, Limit limit);

    @Query(ON_STOREFRONT + " and b.id = :id")
    Optional<Book> findOnStorefrontById(boolean discountedOnly, Long id);

    @Query("""
            select b.id from Book b where b.id in :ids and b.deletedAt is null and b.hidden = false and b.imageKeys is not empty
            and exists (select 1 from Shop s, ShopKyc k where s.id = b.shopId and k.shopId = s.id
                        and s.locked = false and k.status = com.example.book_store.shop.KycStatus.APPROVED)""")
    Set<Long> findOnStorefrontIds(Collection<Long> ids);
}
