package com.example.book_store.geo;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Signed-in only (the default Security rule): every call costs a VietMap transaction. */
@RestController
@RequiredArgsConstructor
class GeoController {
    private final VietMapClient vietmap;

    @GetMapping("/api/geo/autocomplete")
    List<Suggestion> autocomplete(@RequestParam @NotBlank @Size(min = 2, max = 200) String text,
                                  @RequestParam(required = false) Double focusLat,
                                  @RequestParam(required = false) Double focusLng) {
        return vietmap.autocomplete(text, focusLat, focusLng);
    }

    /** Coordinates of a suggestion the user picked. */
    @GetMapping("/api/geo/place")
    Place place(@RequestParam @NotBlank @Size(max = 200) String refId) {
        return vietmap.place(refId);
    }

    /** The address nearest to a point the user clicked on the map. */
    @GetMapping("/api/geo/reverse")
    Place reverse(@RequestParam @DecimalMin("-90") @DecimalMax("90") double lat,
                  @RequestParam @DecimalMin("-180") @DecimalMax("180") double lng) {
        return vietmap.reverse(lat, lng);
    }
}
