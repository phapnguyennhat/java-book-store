package com.example.book_store.auth;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AccountTests {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void updateProfile() throws Exception {
        String email = signupVerified();
        Cookie access = accessCookie(login(email, "s3cret-pass"));

        mvc.perform(put("/api/auth/me").cookie(access).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"  Bea Tran \",\"dateOfBirth\":\"1995-05-20\",\"sex\":\"OTHER\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Bea Tran"))
                .andExpect(jsonPath("$.email").value(email));
        mvc.perform(get("/api/auth/me").cookie(access)).andExpect(jsonPath("$.dateOfBirth").value("1995-05-20"))
                .andExpect(jsonPath("$.sex").value("OTHER"));

        mvc.perform(put("/api/auth/me").cookie(access).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\"\",\"dateOfBirth\":\"2999-01-01\",\"sex\":\"OTHER\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation"))
                .andExpect(jsonPath("$.errors.fullName").exists()).andExpect(jsonPath("$.errors.dateOfBirth").exists());
    }

    @Test
    void changePasswordChecksTheCurrentOneAndSignsOutEverywhere() throws Exception {
        String email = signupVerified();
        Cookie access = accessCookie(login(email, "s3cret-pass"));

        changePassword(access, "wrong-pass").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("auth.wrong-password"));
        changePassword(access, "s3cret-pass").andExpect(status().isNoContent());

        mvc.perform(get("/api/auth/me").cookie(access)).andExpect(status().isUnauthorized());
        login(email, "s3cret-pass").andExpect(status().isUnauthorized());
        Thread.sleep(1100); // logout-all also revokes tokens minted in the same second (RevocationValidator)
        login(email, "n3w-secret-pass").andExpect(status().isOk());
    }

    @Test
    void deleteIsSoftLocksTheShopAndFreesTheEmail() throws Exception {
        String email = signupVerified();
        Cookie access = accessCookie(login(email, "s3cret-pass"));
        mvc.perform(post("/api/my-shop").cookie(access).contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Ann's books","slug":"ann-%s","phone":"0901234567","email":"%s","pickupAddress":"1 Le Loi","pickupLat":10.77,"pickupLng":106.7}"""
                .formatted(UUID.randomUUID().toString().substring(0, 8), email))).andExpect(status().isCreated());

        deleteAccount(access, "wrong-pass").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("auth.wrong-password"));
        deleteAccount(access, "s3cret-pass").andExpect(status().isNoContent());

        assertNotNull(jdbc.queryForObject("SELECT deleted_at FROM users WHERE email = ?", Object.class, email));
        assertTrue(jdbc.queryForObject(
                "SELECT s.locked FROM shops s JOIN users u ON u.id = s.owner_id WHERE u.email = ?", Boolean.class, email));
        mvc.perform(get("/api/auth/me").cookie(access)).andExpect(status().isUnauthorized());
        login(email, "s3cret-pass").andExpect(status().isUnauthorized());

        signup(email).andExpect(status().isCreated()); // the email belongs to nobody now
    }

    private String signupVerified() throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        signup(email).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email);
        return email;
    }

    private ResultActions signup(String email) throws Exception {
        return mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"Ann Lee","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"FEMALE"}"""
                .formatted(email)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }

    private static Cookie accessCookie(ResultActions login) throws Exception {
        return login.andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }

    private ResultActions changePassword(Cookie access, String current) throws Exception {
        return mvc.perform(put("/api/auth/me/password").cookie(access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"%s\",\"newPassword\":\"n3w-secret-pass\"}".formatted(current)));
    }

    private ResultActions deleteAccount(Cookie access, String password) throws Exception {
        return mvc.perform(delete("/api/auth/me")
                .cookie(access).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"%s\"}".formatted(password)));
    }
}
