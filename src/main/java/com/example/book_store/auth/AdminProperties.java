package com.example.book_store.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code app.admin.*}: the account {@link AdminSeeder} creates at startup; empty email = no seeding. */
@ConfigurationProperties(prefix = "app.admin")
record AdminProperties(@DefaultValue("") String email, @DefaultValue("") String password) {
}
