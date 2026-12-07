package com.example.book_store.book;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

interface BookRepository extends JpaRepository<Book, Long> {
    Page<Book> findByShopIdAndDeletedAtIsNull(Long shopId, Pageable pageable);

    Optional<Book> findByIdAndShopIdAndDeletedAtIsNull(Long id, Long shopId);
}
