package com.example.book_store.cart;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

interface CartItemRepository extends JpaRepository<CartItem, Long> {
    Optional<CartItem> findByUserIdAndBookId(Long userId, Long bookId);

    Optional<CartItem> findByIdAndUserId(Long id, Long userId);

    List<CartItem> findByUserId(Long userId);

    /** Keyset page, newest added first: items after ({@code createdAt}, {@code id}). */
    @Query("""
            select c from CartItem c
            where c.userId = :userId
              and (c.createdAt < :createdAt or (c.createdAt = :createdAt and c.id < :id))
            order by c.createdAt desc, c.id desc""")
    List<CartItem> findAfter(Long userId, Instant createdAt, long id, Limit limit);

    void deleteByUserIdAndSelectedTrue(Long userId);
}
