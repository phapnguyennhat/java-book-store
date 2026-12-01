package com.example.book_store.bank;

import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
class BankController {
    private final BankRepository banks;

    /** All banks (~80 rows), unpaginated; public, used e.g. by the KYC bank picker. */
    @GetMapping("/api/banks")
    @Transactional(readOnly = true)
    List<BankResponse> list() {
        return banks.findAllByOrderByShortNameAsc();
    }
}
