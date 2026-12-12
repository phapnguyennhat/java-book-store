package com.example.book_store.geo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** One search suggestion. {@code refId} goes back to /api/geo/place to get coordinates. */
record Suggestion(String refId, String name, String address, String display) {
}

/** A resolved point: the full address text and where it is. */
record Place(String display, double lat, double lng) {
}

// VietMap's own response shapes (only the fields we read)
@JsonIgnoreProperties(ignoreUnknown = true)
record VmSuggestion(@JsonProperty("ref_id") String refId, String name, String address, String display) {
}

@JsonIgnoreProperties(ignoreUnknown = true)
record VmPlace(String display, Double lat, Double lng) {
}
