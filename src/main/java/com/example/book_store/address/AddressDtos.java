package com.example.book_store.address;

import jakarta.validation.constraints.*;

record AddressRequest(
        @NotBlank @Size(max = 100) String recipientName,
        @NotBlank @Pattern(regexp = "\\+?\\d{9,15}") String phone,
        @NotBlank @Size(max = 500) String address,
        @Size(max = 200) String detail,
        @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
        @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng,
        boolean makeDefault) {
}

record AddressResponse(Long id, String recipientName, String phone, String address, String detail,
                       double lat, double lng, boolean isDefault) {
    static AddressResponse of(Address a) {
        return new AddressResponse(a.getId(), a.getRecipientName(), a.getPhone(), a.getAddress(), a.getDetail(),
                a.getLat(), a.getLng(), a.isDefault());
    }
}
