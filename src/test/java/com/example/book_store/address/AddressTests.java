package com.example.book_store.address;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class AddressTests {
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void firstAddressIsDefaultAndOnlyOneStaysDefault() throws Exception {
        Cookie me = newUser();
        long a = id(create(me, "Home", false).andExpect(status().isCreated()).andExpect(jsonPath("$.isDefault").value(true)));
        long b = id(create(me, "Work", false).andExpect(jsonPath("$.isDefault").value(false)));
        long c = id(create(me, "Parents", true).andExpect(jsonPath("$.isDefault").value(true)));

        mvc.perform(get("/api/addresses").cookie(me)).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(c)).andExpect(jsonPath("$[0].isDefault").value(true))
                .andExpect(jsonPath("$[?(@.isDefault == true)]", org.hamcrest.Matchers.hasSize(1)));

        mvc.perform(put("/api/addresses/" + b + "/default").cookie(me)).andExpect(jsonPath("$.isDefault").value(true));
        mvc.perform(delete("/api/addresses/" + b).cookie(me)).andExpect(status().isNoContent());
        // deleting the default promotes the newest remaining one (c)
        mvc.perform(get("/api/addresses").cookie(me)).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(c)).andExpect(jsonPath("$[0].isDefault").value(true));
        assertThat(a).isNotEqualTo(c);
    }

    @Test
    void storesCoordinatesAsAPostgisPoint() throws Exception {
        Cookie me = newUser();
        long id = id(create(me, "Home", false));
        Double[] xy = jdbc.queryForObject("SELECT ARRAY[ST_X(location::geometry), ST_Y(location::geometry)] FROM addresses WHERE id = ?",
                (rs, i) -> (Double[]) rs.getArray(1).getArray(), id);
        assertThat(xy).containsExactly(106.675, 10.759); // x = lng, y = lat
        // ~1.1 km apart: PostGIS can answer "within a radius" straight from the column
        assertThat(jdbc.queryForObject("SELECT ST_DWithin(location, ST_MakePoint(106.675, 10.769)::geography, 1200) FROM addresses WHERE id = ?",
                Boolean.class, id)).isTrue();
    }

    @Test
    void updateValidateAndHideOtherUsersAddresses() throws Exception {
        Cookie me = newUser();
        Cookie other = newUser();
        long id = id(create(me, "Home", false));

        mvc.perform(put("/api/addresses/" + id).cookie(me).contentType(MediaType.APPLICATION_JSON)
                        .content(body("Home 2", false, 10.8, 106.7)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.recipientName").value("Home 2")).andExpect(jsonPath("$.lat").value(10.8));
        mvc.perform(put("/api/addresses/" + id).cookie(other).contentType(MediaType.APPLICATION_JSON).content(body("x", false, 1, 1)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("address.not-found"));
        mvc.perform(delete("/api/addresses/" + id).cookie(other)).andExpect(status().isNotFound());
        mvc.perform(put("/api/addresses/" + id + "/default").cookie(other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/addresses").cookie(other)).andExpect(jsonPath("$.length()").value(0));

        mvc.perform(post("/api/addresses").cookie(me).contentType(MediaType.APPLICATION_JSON)
                        .content(body("Bad", false, 91, 106)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.lat").exists());
        mvc.perform(get("/api/addresses")).andExpect(status().isUnauthorized());
    }

    @Test
    void capsTheAddressBook() throws Exception {
        Cookie me = newUser();
        for (int i = 0; i < AddressService.MAX_PER_USER; i++) create(me, "A" + i, false).andExpect(status().isCreated());
        create(me, "one too many", false).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("address.limit"));
    }

    private ResultActions create(Cookie me, String name, boolean makeDefault) throws Exception {
        return mvc.perform(post("/api/addresses").cookie(me).contentType(MediaType.APPLICATION_JSON)
                .content(body(name, makeDefault, 10.759, 106.675)));
    }

    private static String body(String name, boolean makeDefault, double lat, double lng) {
        return """
                {"recipientName":"%s","phone":"0901234567","address":"197 Trần Phú, Quận 5","detail":"Tầng 2","lat":%s,"lng":%s,"makeDefault":%s}"""
                .formatted(name, lat, lng, makeDefault);
    }

    private static long id(ResultActions r) throws Exception {
        return ((Number) com.jayway.jsonpath.JsonPath.read(r.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
    }

    private Cookie newUser() throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"Ann Lee","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"FEMALE"}""".formatted(email)))
                .andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email);
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-pass\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }
}
