package com.example.book_store.auth;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = {"app.admin.email= Seed-Admin@Test.com ", "app.admin.password=admin-pass-123"})
class AdminSeederTests {
    @Autowired
    UserRepository users;
    @Autowired
    PasswordEncoder encoder;
    @Autowired
    AdminSeeder seeder;

    @Test
    void seedsVerifiedAdminOnceAndNeverOverwrites() {
        User admin = users.findByEmail("seed-admin@test.com").orElseThrow();
        assertEquals(Role.ADMIN, admin.getRole());
        assertNotNull(admin.getEmailVerifiedAt());
        assertTrue(encoder.matches("admin-pass-123", admin.getPasswordHash()));

        seeder.run(null); // second run (a restart) leaves the existing row alone
        assertEquals(admin.getPasswordHash(), users.findByEmail("seed-admin@test.com").orElseThrow().getPasswordHash());
    }
}
