package com.example.book_store.book;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

interface BookRepository extends JpaRepository<Book, Long> {
    Page<Book> findByShopIdAndDeletedAtIsNull(Long shopId, Pageable pageable);

    Optional<Book> findByIdAndShopIdAndDeletedAtIsNull(Long id, Long shopId);

    /** What the storefront may show: not deleted or hidden, with a cover, from an unlocked shop whose KYC is approved. */
    @Query("""
            select b from Book b where b.deletedAt is null and b.hidden = false and b.imageKeys is not empty
            and (:discountedOnly = false or b.discountedPrice is not null)
            and exists (select 1 from Shop s, ShopKyc k where s.id = b.shopId and k.shopId = s.id
                        and s.locked = false and k.status = com.example.book_store.shop.KycStatus.APPROVED)""")
    Page<Book> findOnStorefront(boolean discountedOnly, Pageable pageable);
}
