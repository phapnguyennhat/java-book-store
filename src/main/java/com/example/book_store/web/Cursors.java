package com.example.book_store.web;

import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.function.Function;

/**
 * Opaque cursors: base64url of {@code kind|value|value...}. Clients must not build or parse them; {@code kind} stops a
 * cursor from one list being replayed against another. Values must not contain '|'.
 */
public final class Cursors {
    private Cursors() {
    }

    public static String encode(String kind, Object... values) {
        StringBuilder s = new StringBuilder(kind);
        for (Object v : values) s.append('|').append(v);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Decodes a cursor made by {@link #encode} with this {@code kind}; anything else is a 400 cursor.invalid. */
    public static <T> T decode(String cursor, String kind, int values, Function<String[], T> parse) {
        try {
            String[] parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\\|", -1);
            if (parts.length != values + 1 || !parts[0].equals(kind)) throw new IllegalArgumentException();
            String[] v = new String[values];
            System.arraycopy(parts, 1, v, 0, values);
            return parse.apply(v);
        } catch (RuntimeException e) { // bad base64, wrong shape, unparsable value
            throw ApiErrors.of(HttpStatus.BAD_REQUEST, "cursor.invalid", "Invalid cursor");
        }
    }
}
