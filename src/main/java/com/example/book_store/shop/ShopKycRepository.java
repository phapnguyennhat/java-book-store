package com.example.book_store.shop;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;

interface ShopKycRepository extends JpaRepository<ShopKyc, Long> {
    @Query("""
            select new com.example.book_store.shop.KycSummary(k.shopId, s.name, s.email, s.phone, s.createdAt, s.locked,
                (select count(b) from Book b where b.shopId = s.id and b.deletedAt is null), k.sellerType, k.legalName, k.status, k.submittedAt)
            from ShopKyc k join Shop s on s.id = k.shopId
            where k.status in :statuses and (:locked is null or s.locked = :locked)
              and (:pattern is null or lower(s.name) like :pattern escape '\\' or s.email like :pattern escape '\\'
                   or s.phone like :pattern escape '\\')""")
    Page<KycSummary> findSummaries(Collection<KycStatus> statuses, Boolean locked, String pattern, Pageable pageable);

    @Query("select k.status, count(k) from ShopKyc k where k.status in :statuses group by k.status")
    List<Object[]> countByStatus(Collection<KycStatus> statuses);

    @Query("select count(k) from ShopKyc k join Shop s on s.id = k.shopId where s.locked and k.status in :statuses")
    long countLocked(Collection<KycStatus> statuses);
}
