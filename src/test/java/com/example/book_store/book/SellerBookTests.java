package com.example.book_store.book;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import com.example.book_store.storage.FileStorage;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Needs LocalStack (docker compose) for the presigned image uploads. */
@SpringBootTest
@AutoConfigureMockMvc
class SellerBookTests {
    private static final String BASE = "/api/my-shop/books";
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    FileStorage storage;

    @Test
    void approvedSellerManagesBooks() throws Exception {
        String seller = UUID.randomUUID() + "@test.com", other = UUID.randomUUID() + "@test.com";
        Cookie me = login(seller), them = login(other);
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE).cookie(me)).andExpect(status().isNotFound()); // no shop yet
        shop(seller, "DRAFT");
        mvc.perform(get(BASE).cookie(me)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("shop.not-approved"));
        jdbc.update("update shop_kycs set status = 'APPROVED', seller_type = 'INDIVIDUAL', legal_name = 'L', id_number = '123456789012',"
                + " id_front_key = 'k', id_back_key = 'k', selfie_key = 'k', account_number = '1', account_holder = 'L',"
                + " submitted_at = now() where shop_id = (select s.id from shops s join users u on u.id = s.owner_id where u.email = ?)", seller);
        shop(other, "APPROVED");

        json(post(BASE + "/upload-urls"), me, "{\"contentType\":\"application/pdf\",\"size\":10}").andExpect(status().isBadRequest());
        String cover = upload(me), back = upload(me);
        json(post(BASE), me, body(1, 100, 100L, "\"" + cover + "\"")).andExpect(status().isBadRequest()) // discount not lower
                .andExpect(jsonPath("$.errors.discountedPrice").exists());
        json(post(BASE), me, body(1, 100, null, "")).andExpect(status().isBadRequest()); // no image
        json(post(BASE), me, body(1, 100, null, "\"books/1/" + UUID.randomUUID() + "\"")).andExpect(status().isBadRequest());
        json(post(BASE), them, body(1, 100, null, "\"" + cover + "\"")).andExpect(status().isBadRequest()) // not their upload
                .andExpect(jsonPath("$.code").value("book.image-invalid"));
        json(post(BASE), me, body(999_999, 100, null, "\"" + cover + "\"")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("book.category-invalid"));

        String id = JsonPath.read(json(post(BASE), me, body(1, 100_000, 80_000L, "\"" + cover + "\",\"" + back + "\""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.description").value(not(containsString("script"))))
                .andExpect(jsonPath("$.description").value(containsString("<strong>bold</strong>")))
                .andExpect(jsonPath("$.imageUrls.length()").value(2))
                .andExpect(jsonPath("$.orderCount").value(0))
                .andExpect(jsonPath("$.slug").value("de-men")) // from the title "Dế Mèn"
                .andReturn().getResponse().getContentAsString(), "$.id").toString();

        json(put(BASE + "/" + id), me, body(1, 120_000, null, "\"" + back + "\"").replace("Dế Mèn", "Dế Mèn phiêu lưu ký"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.price").value(120_000))
                .andExpect(jsonPath("$.title").value("Dế Mèn phiêu lưu ký"))
                .andExpect(jsonPath("$.slug").value("de-men")) // fixed at create: old links keep working
                .andExpect(jsonPath("$.imageKeys[0]").value(back));
        assertFalse(storage.exists(cover)); // dropped from the list: deleted from storage
        assertTrue(storage.exists(back));
        json(put(BASE + "/" + id), them, body(1, 1, null, "\"" + back + "\"")).andExpect(status().isNotFound());
        json(put(BASE + "/" + id + "/visibility"), me, "{\"hidden\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.hidden").value(true));
        mvc.perform(get(BASE).cookie(me)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(Long.parseLong(id)))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        mvc.perform(get(BASE).cookie(them)).andExpect(jsonPath("$.page.totalElements").value(0));

        mvc.perform(delete(BASE + "/" + id).cookie(them)).andExpect(status().isNotFound());
        mvc.perform(delete(BASE + "/" + id).cookie(me)).andExpect(status().isNoContent());
        mvc.perform(delete(BASE + "/" + id).cookie(me)).andExpect(status().isNotFound());
        mvc.perform(get(BASE).cookie(me)).andExpect(jsonPath("$.page.totalElements").value(0));
        assertEquals(1, jdbc.queryForObject("select count(*) from books where id = ? and deleted_at is not null",
                Integer.class, Long.parseLong(id))); // soft: the row stays
        // the deleted book keeps its slug, so a new book with the same title gets the next one: no URL reuse
        json(post(BASE), me, body(1, 100, null, "\"" + back + "\"")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.slug").value("de-men-2"));
    }

    private void shop(String email, String status) {
        String slug = "s" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("insert into shops (owner_id, name, slug, phone, email, pickup_address) select id, 'S', ?, '0900000000', 's@s.t', 'a' from users where email = ?",
                slug, email);
        String complete = status.equals("DRAFT") ? "" : ", 'INDIVIDUAL', 'L', '123456789012', 'k', 'k', 'k', '1', 'L', now()";
        jdbc.update("insert into shop_kycs (shop_id, status" + (complete.isEmpty() ? "" :
                ", seller_type, legal_name, id_number, id_front_key, id_back_key, selfie_key, account_number, account_holder, submitted_at")
                + ") select id, ?" + complete + " from shops where slug = ?", status, slug);
    }

    private static String body(long categoryId, long price, Long discounted, String keys) {
        return """
                {"title":"Dế Mèn","author":"Tô Hoài","categoryId":%d,"language":"VI","stock":3,"price":%d,"discountedPrice":%s,
                 "description":"<p><strong>bold</strong><script>alert(1)</script></p>","imageKeys":[%s]}"""
                .formatted(categoryId, price, discounted, keys);
    }

    private String upload(Cookie c) throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        Map<String, Object> r = JsonPath.read(json(post(BASE + "/upload-urls"), c,
                "{\"contentType\":\"image/png\",\"size\":" + png.length + "}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$");
        int code = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create((String) r.get("uploadUrl")))
                        .header("Content-Type", "image/png").PUT(HttpRequest.BodyPublishers.ofByteArray(png)).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
        assertEquals(200, code);
        return (String) r.get("key");
    }

    private ResultActions json(MockHttpServletRequestBuilder req, Cookie c, String body) throws Exception {
        return mvc.perform(req.cookie(c).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Cookie login(String email) throws Exception {
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"T","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email);
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-pass\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }
}
