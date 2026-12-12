package com.example.book_store.address;

import com.example.book_store.web.ApiErrors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
class AddressService {
    static final int MAX_PER_USER = 10;

    private final AddressRepository addresses;

    @Transactional(readOnly = true)
    List<AddressResponse> list(Long userId) {
        return addresses.findByUserIdOrderByIsDefaultDescIdDesc(userId).stream().map(AddressResponse::of).toList();
    }

    @Transactional
    AddressResponse create(Long userId, AddressRequest r) {
        long count = addresses.countByUserId(userId);
        if (count >= MAX_PER_USER)
            throw ApiErrors.of(HttpStatus.CONFLICT, "address.limit", "You can save up to {0} addresses", MAX_PER_USER);
        boolean makeDefault = r.makeDefault() || count == 0; // the first address is the default
        if (makeDefault) addresses.clearDefault(userId);
        return AddressResponse.of(addresses.saveAndFlush(apply(Address.builder().userId(userId).isDefault(makeDefault).build(), r)));
    }

    @Transactional
    AddressResponse update(Long userId, Long id, AddressRequest r) {
        Address a = owned(userId, id);
        if (r.makeDefault() && !a.isDefault()) {
            addresses.clearDefault(userId);
            a.setDefault(true);
        }
        return AddressResponse.of(addresses.saveAndFlush(apply(a, r)));
    }

    @Transactional
    AddressResponse setDefault(Long userId, Long id) {
        Address a = owned(userId, id);
        if (!a.isDefault()) {
            addresses.clearDefault(userId);
            a.setDefault(true);
            addresses.saveAndFlush(a);
        }
        return AddressResponse.of(a);
    }

    @Transactional
    void delete(Long userId, Long id) {
        Address a = owned(userId, id);
        addresses.delete(a);
        addresses.flush();
        if (a.isDefault()) addresses.findFirstByUserIdOrderByIdDesc(userId).ifPresent(next -> next.setDefault(true));
    }

    private Address owned(Long userId, Long id) { // someone else's address is a 404, not a 403: ids are not leaked
        return addresses.findByIdAndUserId(id, userId)
                .orElseThrow(() -> ApiErrors.of(HttpStatus.NOT_FOUND, "address.not-found", "Address not found"));
    }

    private static Address apply(Address a, AddressRequest r) {
        a.setRecipientName(r.recipientName().trim());
        a.setPhone(r.phone());
        a.setAddress(r.address().trim());
        a.setDetail(r.detail() == null || r.detail().isBlank() ? null : r.detail().trim());
        a.setLat(r.lat());
        a.setLng(r.lng());
        return a;
    }
}
