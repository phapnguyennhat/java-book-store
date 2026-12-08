package com.example.book_store.book;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StorefrontBookTests {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void guestSeesOnlyVisibleBooksOfApprovedUnlockedShops() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        long open = shop(tag + "-open", "APPROVED", false);
        long draft = shop(tag + "-draft", "DRAFT", false);
        long locked = shop(tag + "-locked", "APPROVED", true);
        book(open, "plain", null, false, false);
        book(open, "deal", 80L, false, false);
        book(open, "hidden", null, true, false);
        book(open, "deleted", null, false, true);
        book(draft, "draft", null, false, false);
        book(locked, "locked", null, false, false);
        jdbc.update("insert into books (shop_id, title, author) values (?, 'no cover', 'A')", open); // bare rows, as other tests insert
        String mine = "$.content[?(@.shopName =~ /" + tag + ".*/)]";

        // newest first: "deal" was inserted after "plain"
        mvc.perform(get("/api/books?size=100")).andExpect(status().isOk())
                .andExpect(jsonPath(mine + ".title").value(contains("deal", "plain")))
                .andExpect(jsonPath(mine + ".coverUrl").value(contains(startsWith("http"), startsWith("http"))));
        mvc.perform(get("/api/books?shelf=DEALS&size=100")).andExpect(status().isOk())
                .andExpect(jsonPath(mine + ".title").value(contains("deal")))
                .andExpect(jsonPath(mine + ".discountedPrice").value(contains(80)))
                .andExpect(jsonPath(mine + ".shopName").value(contains(tag + "-open")));
        mvc.perform(get("/api/books?shelf=SUGGESTED&size=2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(2));
        mvc.perform(get("/api/books?shelf=NOPE")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/books?shelf=SUGGESTED&size=100")).andExpect(status().isOk())
                .andExpect(jsonPath(mine + ".title").value(containsInAnyOrder("deal", "plain")));
    }

    private long shop(String name, String status, boolean locked) throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"T","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        Long id = jdbc.queryForObject("insert into shops (owner_id, name, slug, phone, email, pickup_address, locked)"
                + " select id, ?, ?, '0900000000', 's@s.t', 'a', ? from users where email = ? returning id",
                Long.class, name, "s" + UUID.randomUUID().toString().substring(0, 8), locked, email);
        if (status.equals("DRAFT")) jdbc.update("insert into shop_kycs (shop_id, status) values (?, 'DRAFT')", id);
        else jdbc.update("insert into shop_kycs (shop_id, status, seller_type, legal_name, id_number, id_front_key, id_back_key,"
                + " selfie_key, account_number, account_holder, submitted_at)"
                + " values (?, ?, 'INDIVIDUAL', 'L', '123456789012', 'k', 'k', 'k', '1', 'L', now())", id, status);
        return id;
    }

    private void book(long shopId, String title, Long discounted, boolean hidden, boolean deleted) {
        Long id = jdbc.queryForObject("insert into books (shop_id, title, author, price, discounted_price, hidden, deleted_at)"
                + " values (?, ?, 'A', 100, ?, ?, ?) returning id", Long.class, shopId, title, discounted, hidden,
                deleted ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
        jdbc.update("insert into book_images (book_id, position, image_key) values (?, 0, ?)", id, "books/" + shopId + "/x");
    }
}
