package com.example.book_store.bank;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

interface BankRepository extends JpaRepository<Bank, String> {
    List<BankResponse> findAllByOrderByShortNameAsc();
}
