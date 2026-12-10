package com.example.book_store.category;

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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Needs LocalStack (docker compose) for the presigned image uploads. */
@SpringBootTest
@AutoConfigureMockMvc
class AdminCategoryTests {
    private static final String BASE = "/api/admin/categories";
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void adminManagesCategoriesAndDeletedOnesFallBackToOther() throws Exception {
        Cookie admin = login("ADMIN"), user = login("USER");
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        mvc.perform(get(BASE).cookie(user)).andExpect(status().isForbidden());
        mvc.perform(get(BASE).cookie(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.fallback == true)].nameEn").value("Other"))
                .andExpect(jsonPath("$[?(@.fallback == true)].nameVi").value("Khác"));

        json(post(BASE + "/upload-urls"), admin, "{\"contentType\":\"application/pdf\",\"size\":10}").andExpect(status().isBadRequest());
        json(post(BASE), admin, body("A", "B", "categories/" + UUID.randomUUID())).andExpect(status().isBadRequest()); // never uploaded
        json(post(BASE), admin, "{\"nameEn\":\" \",\"nameVi\":\"x\",\"imageKey\":\"k\"}").andExpect(status().isBadRequest());

        String en = "Novel " + UUID.randomUUID(), vi = "Tiểu thuyết " + UUID.randomUUID();
        String id = JsonPath.read(json(post(BASE), admin, body(en, vi, upload(admin))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.nameVi").value(vi)).andExpect(jsonPath("$.imageUrl").isNotEmpty())
                .andReturn().getResponse().getContentAsString(), "$.id").toString();
        json(post(BASE), admin, body(en.toUpperCase(), "khac " + vi, upload(admin))).andExpect(status().isConflict());

        String en2 = en + " 2";
        json(put(BASE + "/" + id), admin, body(en2, vi, upload(admin))).andExpect(status().isOk())
                .andExpect(jsonPath("$.nameEn").value(en2));
        json(put(BASE + "/0"), admin, body(en, vi, upload(admin))).andExpect(status().isNotFound());

        jdbc.update("insert into users (full_name, email, password_hash, date_of_birth, sex) values ('S', ?, 'x', '1990-01-01', 'MALE')",
                id + "@shop.test");
        jdbc.update("insert into shops (owner_id, name, slug, description, phone, email, pickup_address) select id, 'S', ?, 'd', '0', 's@s.t', 'a' from users where email = ?",
                "s" + id, id + "@shop.test");
        jdbc.update("insert into books (title, slug, author, shop_id, category_id) select 'T', 't', 'A', id, ? from shops where slug = ?",
                Long.parseLong(id), "s" + id);

        mvc.perform(delete(BASE + "/1").cookie(admin)).andExpect(status().isConflict());
        mvc.perform(delete(BASE + "/" + id).cookie(admin)).andExpect(status().isNoContent());
        mvc.perform(delete(BASE + "/" + id).cookie(admin)).andExpect(status().isNotFound());
        assertEquals(1L, jdbc.queryForObject("select category_id from books where shop_id = (select id from shops where slug = ?)",
                Long.class, "s" + id));
    }

    @Test
    void adminReordersCategoriesAndTheStorefrontFollows() throws Exception {
        Cookie admin = login("ADMIN");
        List<Integer> ids = JsonPath.read(mvc.perform(get(BASE).cookie(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$[*].id");
        List<Integer> reversed = new ArrayList<>(ids);
        Collections.reverse(reversed);

        json(put(BASE + "/order"), admin, "{\"ids\":" + ids.subList(1, ids.size()) + "}").andExpect(status().isConflict());
        json(put(BASE + "/order"), admin, "{\"ids\":" + reversed + "}").andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(reversed));
        mvc.perform(get("/api/categories")).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(reversed))
                .andExpect(jsonPath("$[0].imageKey").doesNotExist());
        json(put(BASE + "/order"), admin, "{\"ids\":" + ids + "}").andExpect(status().isOk()); // restore for other tests
    }

    private String upload(Cookie admin) throws Exception {
        byte[] png = {(byte) 0x89, 'P', 'N', 'G'};
        Map<String, Object> r = JsonPath.read(json(post(BASE + "/upload-urls"), admin,
                "{\"contentType\":\"image/png\",\"size\":" + png.length + "}").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$");
        int code = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create((String) r.get("uploadUrl")))
                .header("Content-Type", "image/png").PUT(HttpRequest.BodyPublishers.ofByteArray(png)).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode();
        assertEquals(200, code);
        return (String) r.get("key");
    }

    private static String body(String en, String vi, String key) {
        return "{\"nameEn\":\"%s\",\"nameVi\":\"%s\",\"imageKey\":\"%s\"}".formatted(en, vi, key);
    }

    private ResultActions json(MockHttpServletRequestBuilder req, Cookie c, String body) throws Exception {
        return mvc.perform(req.cookie(c).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private Cookie login(String role) throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"T","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now(), role = ? WHERE email = ?", role, email);
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-pass\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }
}
