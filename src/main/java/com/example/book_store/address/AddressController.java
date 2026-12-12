package com.example.book_store.address;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;

/** The signed-in user's address book (max 10). Exactly one address is the default once there is any. */
@RestController
@RequestMapping("/api/addresses")
@RequiredArgsConstructor
class AddressController {
    private final AddressService addresses;

    @GetMapping
    List<AddressResponse> list(@AuthenticationPrincipal Jwt jwt) {
        return addresses.list(userId(jwt));
    }

    @PostMapping
    ResponseEntity<AddressResponse> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddressRequest r) {
        AddressResponse created = addresses.create(userId(jwt), r);
        return ResponseEntity.created(URI.create("/api/addresses/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    AddressResponse update(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id, @Valid @RequestBody AddressRequest r) {
        return addresses.update(userId(jwt), id, r);
    }

    @PutMapping("/{id}/default")
    AddressResponse setDefault(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return addresses.setDefault(userId(jwt), id);
    }

    /** Deleting the default promotes the newest remaining address. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        addresses.delete(userId(jwt), id);
    }

    private static Long userId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
