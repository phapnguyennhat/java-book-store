package com.example.book_store.cart;

import com.example.book_store.web.CursorPage;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** The signed-in buyer's shopping cart. SecurityConfig requires authentication for every endpoint here. */
@RestController
@RequestMapping("/api/cart")
@RequiredArgsConstructor
class CartController {
    private final CartService cart;

    @GetMapping
    CartSummaryResponse summary(@AuthenticationPrincipal Jwt jwt) {
        return cart.summary(userId(jwt));
    }

    /**
     * Cursor pages of cart items, newest added first, for infinite scroll in the header preview and cart page.
     * Pass {@code nextCursor} back as {@code ?cursor=} until it is null.
     */
    @GetMapping("/items")
    CursorPage<CartItemResponse> list(@AuthenticationPrincipal Jwt jwt,
                                      @RequestParam(required = false) String cursor,
                                      @RequestParam(defaultValue = "" + CursorPage.DEFAULT_SIZE) int size) {
        return cart.list(userId(jwt), cursor, size);
    }

    @PostMapping("/items")
    CartItemResponse add(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddCartItemRequest r) {
        return cart.addItem(userId(jwt), r);
    }

    @PatchMapping("/items/{id}")
    CartItemResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id,
                            @Valid @RequestBody UpdateCartItemRequest r) {
        return cart.updateItem(userId(jwt), id, r);
    }

    @PatchMapping("/selection")
    CartSummaryResponse select(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody UpdateCartSelectionRequest r) {
        return cart.updateSelection(userId(jwt), r);
    }

    @DeleteMapping("/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        cart.deleteItem(userId(jwt), id);
    }

    @DeleteMapping("/selected")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteSelected(@AuthenticationPrincipal Jwt jwt) {
        cart.deleteSelected(userId(jwt));
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
