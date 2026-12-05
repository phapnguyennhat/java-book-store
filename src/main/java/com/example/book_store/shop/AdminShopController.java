package com.example.book_store.shop;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** ADMIN only (SecurityConfig: /api/admin/**). */
@RestController
@RequestMapping("/api/admin/shops/{shopId}")
@RequiredArgsConstructor
class AdminShopController {
    private final ShopService shops;

    @PostMapping("/lock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void lock(@PathVariable Long shopId) {
        shops.setLocked(shopId, true);
    }

    @PostMapping("/unlock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void unlock(@PathVariable Long shopId) {
        shops.setLocked(shopId, false);
    }
}
