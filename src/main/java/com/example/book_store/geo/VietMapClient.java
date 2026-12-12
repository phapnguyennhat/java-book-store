package com.example.book_store.geo;

import com.example.book_store.web.ApiErrors;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** VietMap v4 search APIs. The key stays here; browsers only ever talk to /api/geo/*. */
@Component
class VietMapClient {
    private final RestClient http;
    private final String apiKey;

    VietMapClient(VietMapProperties props) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        factory.setReadTimeout(Duration.ofSeconds(5)); // a slow provider must not hang request threads
        this.http = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
        this.apiKey = props.apiKey();
    }

    List<Suggestion> autocomplete(String text, Double focusLat, Double focusLng) {
        VmSuggestion[] found = get(VmSuggestion[].class, b -> {
            b.path("/autocomplete/v4").queryParam("text", text);
            if (focusLat != null && focusLng != null) b.queryParam("focus", focusLat + "," + focusLng);
            return b;
        });
        return found == null ? List.of() : Arrays.stream(found)
                .map(s -> new Suggestion(s.refId(), s.name(), s.address(), s.display())).toList();
    }

    Place place(String refId) {
        return toPlace(get(VmPlace.class, b -> b.path("/place/v4").queryParam("refid", refId)));
    }

    Place reverse(double lat, double lng) {
        VmPlace[] found = get(VmPlace[].class, b -> b.path("/reverse/v4").queryParam("lat", lat).queryParam("lng", lng));
        return found == null || found.length == 0 ? toPlace(null) : toPlace(found[0]);
    }

    private static Place toPlace(VmPlace p) {
        if (p == null || p.lat() == null || p.lng() == null || p.display() == null || p.display().isBlank())
            throw ApiErrors.of(HttpStatus.NOT_FOUND, "geo.not-found", "No address found here");
        return new Place(p.display(), p.lat(), p.lng());
    }

    private <T> T get(Class<T> type, Function<UriBuilder, UriBuilder> uri) {
        if (apiKey.isBlank()) throw unavailable();
        try {
            return http.get().uri(b -> uri.apply(b).queryParam("apikey", apiKey).build()).retrieve().body(type);
        } catch (RestClientException e) { // 401 bad key, 423 quota used up, timeouts: all are "provider down" to the caller
            throw unavailable();
        }
    }

    private static ErrorResponseException unavailable() {
        // the exception message can carry the request URL, and with it the key, so it is deliberately not logged here
        return ApiErrors.of(HttpStatus.SERVICE_UNAVAILABLE, "geo.unavailable", "Address search is unavailable, try again later");
    }
}
