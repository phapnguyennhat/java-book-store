package com.example.book_store.geo;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code app.vietmap.*}; an empty key leaves the geo endpoints answering 503 instead of failing startup. */
@ConfigurationProperties(prefix = "app.vietmap")
record VietMapProperties(
        @DefaultValue("") String apiKey,
        @DefaultValue("https://maps.vietmap.vn/api") String baseUrl) {
}
