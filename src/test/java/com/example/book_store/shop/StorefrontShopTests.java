package com.example.book_store.shop;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StorefrontShopTests {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void guestSeesApprovedUnlockedShopsMostRecentlyVerifiedFirst() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        shop(tag + "-older", "APPROVED", false, now.minus(2, ChronoUnit.DAYS), null);
        shop(tag + "-newer", "APPROVED", false, now.minus(1, ChronoUnit.DAYS), "shops/1/logo");
        shop(tag + "-seeded", "APPROVED", false, null, null);
        shop(tag + "-draft", "DRAFT", false, null, null);
        shop(tag + "-pending", "PENDING", false, null, null);
        shop(tag + "-locked", "APPROVED", true, now, null);
        String mine = "$.content[?(@.name =~ /" + tag + ".*/)]";

        mvc.perform(get("/api/shops?size=100")).andExpect(status().isOk())
                .andExpect(jsonPath(mine + ".name").value(contains(tag + "-newer", tag + "-older", tag + "-seeded")))
                .andExpect(jsonPath(mine + ".logoUrl").value(contains(org.hamcrest.Matchers.startsWith("http"),
                        nullValue(), nullValue())))
                .andExpect(jsonPath(mine + ".phone").doesNotExist())
                .andExpect(jsonPath("$.page.size").value(100));
        mvc.perform(get("/api/shops?size=1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));
    }

    @Test
    void feedWalksShopsByCursorWithoutRepeatsOrGaps() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Instant now = Instant.now();
        shop(tag + "-older", "APPROVED", false, now.minus(2, ChronoUnit.DAYS), null);
        shop(tag + "-newer", "APPROVED", false, now.minus(1, ChronoUnit.DAYS), null);
        shop(tag + "-seeded", "APPROVED", false, null, null);
        shop(tag + "-locked", "APPROVED", true, now, null);

        List<String> all = walk(100);
        assertThat(walk(1)).isEqualTo(all); // small slices give exactly the list one big slice gives
        assertThat(all.stream().filter(n -> n.startsWith(tag)).toList())
                .containsExactly(tag + "-newer", tag + "-older", tag + "-seeded");
        mvc.perform(get("/api/feed/shops?cursor=bm9wZQ")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("cursor.invalid"));
    }

    @Test
    void shopCategoriesListOnlyCategoriesWithVisibleBooksInOrder() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        String openSlug = shop(tag + "-open", "APPROVED", false, Instant.now(), "shops/1/logo");
        String emptySlug = shop(tag + "-empty", "APPROVED", false, Instant.now(), null);
        String otherSlug = shop(tag + "-other", "APPROVED", false, Instant.now(), null);
        String lockedSlug = shop(tag + "-locked", "APPROVED", true, Instant.now(), null);
        long openId = jdbc.queryForObject("select id from shops where slug = ?", Long.class, openSlug);
        long otherId = jdbc.queryForObject("select id from shops where slug = ?", Long.class, otherSlug);

        long catFirst = category(tag + "-first", 100);
        long catSecond = category(tag + "-second", 200);
        long catHiddenOnly = category(tag + "-hidden", 50);
        long catOtherShop = category(tag + "-other", 75);

        book(openId, tag + "-b2", catSecond);
        book(openId, tag + "-b1", catFirst);
        Long hiddenId = jdbc.queryForObject("insert into books (shop_id, title, slug, author, category_id, hidden)"
                + " values (?, ?, ?, 'A', ?, true) returning id", Long.class, openId, tag + "-h", tag + "-h", catHiddenOnly);
        jdbc.update("insert into book_images (book_id, position, image_key) values (?, 0, 'books/1/x')", hiddenId);
        book(otherId, tag + "-bo", catOtherShop);

        mvc.perform(get("/api/shops/{slug}", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(tag + "-open"))
                .andExpect(jsonPath("$.logoUrl").value(org.hamcrest.Matchers.startsWith("http")))
                .andExpect(jsonPath("$.verifiedAt").isNotEmpty());

        mvc.perform(get("/api/shops/{slug}/categories", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].nameEn").value(contains(tag + "-first", tag + "-second")));
        mvc.perform(get("/api/shops/{slug}/categories", emptySlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/api/shops/{slug}/categories", lockedSlug)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("shop.not-found"));
        mvc.perform(get("/api/shops/missing-" + tag + "/categories")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("shop.not-found"));
    }

    /** Names of every storefront shop, slice by slice. */
    private List<String> walk(int size) throws Exception {
        List<String> names = new ArrayList<>();
        String cursor = null;
        do {
            var request = get("/api/feed/shops").param("size", String.valueOf(size));
            if (cursor != null) request.param("cursor", cursor);
            String body = mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(lessThanOrEqualTo(size)))
                    .andReturn().getResponse().getContentAsString();
            names.addAll(JsonPath.read(body, "$.content[*].name"));
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);
        return names;
    }

    private String shop(String name, String status, boolean locked, Instant reviewedAt, String logoKey) throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"T","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        String slug = "s" + UUID.randomUUID().toString().substring(0, 8);
        Long id = jdbc.queryForObject("insert into shops (owner_id, name, slug, phone, email, pickup_address, locked, logo_key)"
                        + " select id, ?, ?, '0900000000', 's@s.t', 'a', ?, ? from users where email = ? returning id",
                Long.class, name, slug, locked, logoKey, email);
        if (status.equals("DRAFT")) jdbc.update("insert into shop_kycs (shop_id, status) values (?, 'DRAFT')", id);
        else jdbc.update("insert into shop_kycs (shop_id, status, seller_type, legal_name, id_number, id_front_key, id_back_key,"
                        + " selfie_key, account_number, account_holder, submitted_at, reviewed_at)"
                        + " values (?, ?, 'INDIVIDUAL', 'L', '123456789012', 'k', 'k', 'k', '1', 'L', now(), ?)", id, status,
                reviewedAt == null ? null : Timestamp.from(reviewedAt));
        return slug;
    }

    private long category(String name, int position) {
        return jdbc.queryForObject("insert into categories (name_en, name_vi, position) values (?, ?, ?) returning id",
                Long.class, name, name + " vi", position);
    }

    private void book(long shopId, String title, long categoryId) {
        Long id = jdbc.queryForObject("insert into books (shop_id, title, slug, author, category_id, price)"
                + " values (?, ?, ?, 'A', ?, 100) returning id", Long.class, shopId, title, title, categoryId);
        jdbc.update("insert into book_images (book_id, position, image_key) values (?, 0, ?)", id, "books/" + shopId + "/x");
    }
}
