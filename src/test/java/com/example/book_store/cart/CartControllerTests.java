package com.example.book_store.cart;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class CartControllerTests {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void guestsAreRejectedFromEveryCartEndpoint() throws Exception {
        mvc.perform(get("/api/cart")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/cart/items")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/cart/items").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bookId\":1,\"quantity\":1}")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/cart/items/1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":2}")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/cart/selection").contentType(MediaType.APPLICATION_JSON)
                .content("{\"selected\":false}")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/cart/items/1")).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/cart/selected")).andExpect(status().isUnauthorized());
    }

    @Test
    void cartCrudSelectionSummaryAndOwnershipIsolation() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Cookie buyer = login(tag + "-buyer@test.com");
        Cookie other = login(tag + "-other@test.com");

        long shopA = shop(tag + "-shopA", "APPROVED", false);
        long shopB = shop(tag + "-shopB", "APPROVED", false);
        long lockedShop = shop(tag + "-locked", "APPROVED", true);

        long bookA1 = book(shopA, tag + "-a1", 100_000, 80_000L, 5, false, false);
        long bookA2 = book(shopA, tag + "-a2", 50_000, null, 3, false, false);
        long bookB1 = book(shopB, tag + "-b1", 120_000, null, 2, false, false);
        long outOfStock = book(shopA, tag + "-oos", 40_000, null, 0, false, false);
        long hidden = book(shopA, tag + "-hid", 40_000, null, 5, true, false);
        long lockedBook = book(lockedShop, tag + "-lock", 40_000, null, 5, false, false);

        // Empty summary
        mvc.perform(get("/api/cart").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0))
                .andExpect(jsonPath("$.totalQuantity").value(0));

        // Cannot add unavailable or out-of-stock books
        json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(outOfStock))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("cart.out-of-stock"));
        json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(hidden))
                .andExpect(status().isNotFound());
        json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(lockedBook))
                .andExpect(status().isNotFound());

        // Add bookA1 (qty 2), then add again (qty +1 -> 3); exceeds stock 5 -> 409
        String addedA1 = json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":2}".formatted(bookA1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bookId").value(bookA1))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.selected").value(true))
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.coverUrl").value(startsWith("http")))
                .andExpect(jsonPath("$.shopName").value(tag + "-shopA"))
                .andReturn().getResponse().getContentAsString();
        long itemA1 = ((Number) JsonPath.read(addedA1, "$.id")).longValue();

        json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(bookA1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(itemA1))
                .andExpect(jsonPath("$.quantity").value(3));

        json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":3}".formatted(bookA1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("cart.insufficient-stock"));

        long itemA2 = ((Number) JsonPath.read(
                json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(bookA2))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id")).longValue();
        long itemB1 = ((Number) JsonPath.read(
                json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":2}".formatted(bookB1))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(),
                "$.id")).longValue();

        // Summary: a1 (3 * 80k = 240k, savings 60k) + a2 (1 * 50k) + b1 (2 * 120k = 240k) = 530k
        mvc.perform(get("/api/cart").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(3))
                .andExpect(jsonPath("$.totalQuantity").value(6))
                .andExpect(jsonPath("$.selectedItemCount").value(3))
                .andExpect(jsonPath("$.selectedQuantity").value(6))
                .andExpect(jsonPath("$.selectedSubtotal").value(530_000))
                .andExpect(jsonPath("$.selectedSavings").value(60_000));

        // Update item quantity and selection
        json(patch("/api/cart/items/" + itemA1), buyer, "{\"quantity\":2,\"selected\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.selected").value(false));

        mvc.perform(get("/api/cart").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuantity").value(5))
                .andExpect(jsonPath("$.selectedItemCount").value(2))
                .andExpect(jsonPath("$.selectedSubtotal").value(290_000));

        // Shop-level selection: select all in shopA -> itemA1 becomes selected again
        json(patch("/api/cart/selection"), buyer, "{\"selected\":true,\"shopId\":%d}".formatted(shopA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedItemCount").value(3))
                .andExpect(jsonPath("$.selectedSubtotal").value(450_000));

        // Deselect shopB only
        json(patch("/api/cart/selection"), buyer, "{\"selected\":false,\"shopId\":%d}".formatted(shopB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.selectedItemCount").value(2))
                .andExpect(jsonPath("$.selectedSubtotal").value(210_000));

        // Another user cannot read/update/delete buyer's cart items
        mvc.perform(get("/api/cart").cookie(other)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0));
        json(patch("/api/cart/items/" + itemA1), other, "{\"selected\":false}").andExpect(status().isNotFound());
        mvc.perform(delete("/api/cart/items/" + itemA1).cookie(other)).andExpect(status().isNotFound());

        // Delete selected items (itemA1 and itemA2), leaving itemB1 (unselected)
        mvc.perform(delete("/api/cart/selected").cookie(buyer)).andExpect(status().isNoContent());
        mvc.perform(get("/api/cart").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.selectedItemCount").value(0));

        // When bookB1 goes hidden, cart item remains visible as unavailable and cannot be selected
        jdbc.update("update books set hidden = true where id = ?", bookB1);
        mvc.perform(get("/api/cart/items").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(itemB1))
                .andExpect(jsonPath("$.content[0].available").value(false))
                .andExpect(jsonPath("$.content[0].selected").value(false));
        json(patch("/api/cart/items/" + itemB1), buyer, "{\"selected\":true}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("cart.book-unavailable"));

        // Delete single item
        mvc.perform(delete("/api/cart/items/" + itemB1).cookie(buyer)).andExpect(status().isNoContent());
        mvc.perform(get("/api/cart").cookie(buyer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0));
    }

    @Test
    void cartItemsWalkByCursorWithoutRepeatsOrGaps() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        Cookie buyer = login(tag + "-cursor@test.com");
        long shop = shop(tag + "-shop", "APPROVED", false);

        List<Long> expectedBookOrder = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            long b = book(shop, tag + "-book-" + i, 10_000L * i, null, 10, false, false);
            json(post("/api/cart/items"), buyer, "{\"bookId\":%d,\"quantity\":1}".formatted(b))
                    .andExpect(status().isOk());
            expectedBookOrder.addFirst(b); // newest added first
        }

        List<Long> walked = new ArrayList<>();
        String cursor = null;
        do {
            var req = get("/api/cart/items").cookie(buyer).param("size", "2");
            if (cursor != null) req.param("cursor", cursor);
            String body = mvc.perform(req).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(lessThanOrEqualTo(2)))
                    .andReturn().getResponse().getContentAsString();
            List<Number> pageBookIds = JsonPath.read(body, "$.content[*].bookId");
            pageBookIds.forEach(n -> walked.add(n.longValue()));
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);

        assertThat(walked).containsExactlyElementsOf(expectedBookOrder);

        // Reject bogus cursor or cursor from another endpoint
        String bookFeedCursor = JsonPath.read(mvc.perform(get("/api/feed/books?shelf=NEW&size=1"))
                .andReturn().getResponse().getContentAsString(), "$.nextCursor");
        if (bookFeedCursor != null) {
            mvc.perform(get("/api/cart/items").cookie(buyer).param("cursor", bookFeedCursor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("cursor.invalid"));
        }
        mvc.perform(get("/api/cart/items").cookie(buyer).param("cursor", "bad-cursor"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("cursor.invalid"));
    }

    private ResultActions json(MockHttpServletRequestBuilder req, Cookie c, String body) throws Exception {
        return mvc.perform(req.cookie(c).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Cookie login(String email) throws Exception {
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"Buyer","email":"%s","password":"s3cret-pass","dateOfBirth":"1995-01-01","sex":"OTHER"}"""
                .formatted(email))).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email);
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-pass\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }

    private long shop(String name, String status, boolean locked) throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"Seller","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        Long id = jdbc.queryForObject("insert into shops (owner_id, name, slug, phone, email, pickup_address, locked)"
                        + " select id, ?, ?, '0900000000', 's@s.t', 'a', ? from users where email = ? returning id",
                Long.class, name, "s" + UUID.randomUUID().toString().substring(0, 8), locked, email);
        jdbc.update("insert into shop_kycs (shop_id, status, seller_type, legal_name, id_number, id_front_key, id_back_key,"
                        + " selfie_key, account_number, account_holder, submitted_at)"
                        + " values (?, ?, 'INDIVIDUAL', 'L', '123456789012', 'k', 'k', 'k', '1', 'L', now())",
                id, status);
        return id;
    }

    private long book(long shopId, String title, long price, Long discounted, int stock, boolean hidden, boolean deleted) {
        Long id = jdbc.queryForObject("insert into books (shop_id, title, slug, author, category_id, price, discounted_price, stock, hidden, deleted_at)"
                        + " values (?, ?, ?, 'A', 1, ?, ?, ?, ?, ?) returning id",
                Long.class, shopId, title, title.toLowerCase(), price, discounted, stock, hidden,
                deleted ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
        jdbc.update("insert into book_images (book_id, position, image_key) values (?, 0, ?)", id, "books/" + shopId + "/x");
        return id;
    }
}
