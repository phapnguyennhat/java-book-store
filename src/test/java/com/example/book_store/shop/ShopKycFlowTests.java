package com.example.book_store.shop;

import com.example.book_store.storage.FileStorage;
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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.oneOf;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Needs LocalStack (docker compose) for the presigned S3 uploads. */
@SpringBootTest
@AutoConfigureMockMvc
class ShopKycFlowTests {
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};
    private static final String APPROVE = "{\"decision\":\"APPROVED\",\"reason\":\"ok\"}";
    private static final String STEP_2 = """
            {"sellerType":"INDIVIDUAL","legalName":"Nguyễn Văn An","idNumber":"001090012345","idIssueDate":"2021-05-01",
             "idIssuePlace":"Cục CSQLHC về TTXH","dateOfBirth":"1990-01-01","permanentAddress":"Hà Nội"}""";
    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    FileStorage storage;

    @Test
    void individualSellerIsReviewedByAdmin() throws Exception {
        Cookie seller = login(signup());
        String slug = "shop-" + UUID.randomUUID().toString().substring(0, 8);

        mvc.perform(get("/api/my-shop").cookie(seller)).andExpect(status().isNotFound());
        json(post("/api/my-shop/kyc/upload-urls"), seller, upload("ID_FRONT", "image/jpeg")).andExpect(status().isNotFound());

        String shopId = JsonPath.read(json(post("/api/my-shop"), seller, shop(slug)).andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/my-shop"))
                .andExpect(jsonPath("$.kycStatus").value("NOT_SUBMITTED"))
                .andExpect(jsonPath("$.pickupLat").value(10.7769)).andExpect(jsonPath("$.pickupLng").value(106.7009))
                .andReturn().getResponse().getContentAsString(), "$.id").toString();
        // the coordinates are a PostGIS point (x = lng, y = lat), and are required
        assertThat(jdbc.queryForObject("SELECT ST_X(pickup_location::geometry) || ',' || ST_Y(pickup_location::geometry) FROM shops WHERE id = ?",
                String.class, Long.valueOf(shopId))).isEqualTo("106.7009,10.7769");
        json(put("/api/my-shop"), seller, shop(slug).replace("\"pickupLat\":10.7769,", "")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.pickupLat").exists());
        json(post("/api/my-shop"), seller, shop("other-" + slug)).andExpect(status().isConflict());
        json(post("/api/my-shop"), login(signup()), shop(slug)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This slug is already taken"))
                .andExpect(jsonPath("$.code").value("shop.slug-taken"));
        mvc.perform(get("/api/shops/" + slug)).andExpect(status().isNotFound()); // not approved yet

        // uploads: type/content-type pairing is enforced, and the signed size must match what is sent
        json(post("/api/my-shop/kyc/upload-urls"), seller, upload("ID_FRONT", "application/pdf"))
                .andExpect(status().isBadRequest());
        String front = uploadFile(seller, "ID_FRONT");
        String back = uploadFile(seller, "ID_BACK");
        String selfie = uploadFile(seller, "SELFIE");
        Map<String, Object> url = JsonPath.read(json(post("/api/my-shop/kyc/upload-urls"), seller,
                upload("SELFIE", "image/jpeg")).andReturn().getResponse().getContentAsString(), "$");
        assertEquals(403, s3Put((String) url.get("uploadUrl"), "image/jpeg", new byte[JPEG.length + 1]));

        // wizard: each step saves the whole draft so far; missing fields are fine until submission
        String kycUrl = "/api/my-shop/kyc", submit = "/api/my-shop/kyc/submission";
        json(put(kycUrl), seller, STEP_2).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.documents").isEmpty());
        mvc.perform(get("/api/my-shop").cookie(seller)).andExpect(jsonPath("$.kycStatus").value("DRAFT"));
        mvc.perform(post(submit).cookie(seller)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.idFrontKey").value("must not be blank"))
                .andExpect(jsonPath("$.errors.bank").exists());
        json(put(kycUrl), seller, STEP_2.replace("001090012345", "123")) // present fields must still be well-formed
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.idNumber").exists());
        String foreign = front.replaceFirst("kyc/\\d+/", "kyc/999999999/");
        json(put(kycUrl), seller, kyc("INDIVIDUAL", foreign, back, selfie, "NGUYEN VAN AN", null))
                .andExpect(status().isBadRequest());

        // the payout holder is only checked on submission: steps can be edited in any order
        json(put(kycUrl), seller, kyc("INDIVIDUAL", front, back, selfie, "TRAN THI B", null))
                .andExpect(status().isOk()).andExpect(jsonPath("$.documents.SELFIE").exists());
        // keys come back so a resumed draft can be saved again without dropping its documents
        mvc.perform(get(kycUrl).cookie(seller)).andExpect(jsonPath("$.idFrontKey").value(front))
                .andExpect(jsonPath("$.selfieKey").value(selfie));
        mvc.perform(post(submit).cookie(seller)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Bank account holder must match the legal name or business name"));
        // back to step 2 (address) and step 4 (holder), then submit
        json(put(kycUrl), seller, kyc("INDIVIDUAL", front, back, selfie, "NGUYEN VAN AN", null).replace("Hà Nội", "Đà Nẵng"))
                .andExpect(jsonPath("$.permanentAddress").value("Đà Nẵng")).andExpect(jsonPath("$.status").value("DRAFT"));
        mvc.perform(post(submit).cookie(seller)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.submittedAt").exists());
        json(put(kycUrl), seller, STEP_2).andExpect(status().isConflict()); // no edits while waiting for review
        mvc.perform(post(submit).cookie(seller)).andExpect(status().isConflict());

        // admin area is ADMIN only
        mvc.perform(get("/api/admin/kyc").cookie(seller)).andExpect(status().isForbidden());
        Cookie admin = admin();
        mvc.perform(get("/api/admin/kyc?status=PENDING&size=2000&sort=nope").cookie(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(100)) // capped
                .andExpect(jsonPath("$.content[*].status", everyItem(is("PENDING"))));
        mvc.perform(get("/api/admin/kyc/" + shopId).cookie(admin)).andExpect(jsonPath("$.legalName").value("Nguyễn Văn An"));
        String docUrl = JsonPath.read(mvc.perform(get("/api/admin/kyc/" + shopId).cookie(admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.documents.ID_FRONT");
        assertArrayEquals(JPEG, http.send(HttpRequest.newBuilder(URI.create(docUrl)).build(),
                HttpResponse.BodyHandlers.ofByteArray()).body());

        // reject -> seller sees why -> resubmit -> approve -> public
        String review = "/api/admin/kyc/" + shopId + "/review";
        json(post(review), admin, "{\"decision\":\"REJECTED\",\"reason\":\" \"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.reason").exists());
        json(post(review), admin, "{\"decision\":\"PENDING\"}").andExpect(status().isBadRequest());
        json(post(review), admin, "{\"decision\":\"REJECTED\",\"reason\":\"Ảnh CCCD bị mờ\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        json(post(review), admin, APPROVE).andExpect(status().isConflict());
        mvc.perform(get("/api/my-shop").cookie(seller))
                .andExpect(jsonPath("$.kycStatus").value("REJECTED"))
                .andExpect(jsonPath("$.rejectionReason").value("Ảnh CCCD bị mờ"));
        // editing a rejected KYC reopens it as a draft; the reason stays visible until it is resubmitted
        json(put(kycUrl), seller, kyc("INDIVIDUAL", front, back, selfie, "NGUYEN VAN AN", null))
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.rejectionReason").value("Ảnh CCCD bị mờ"));
        mvc.perform(post(submit).cookie(seller))
                .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.rejectionReason").doesNotExist());
        json(post(review), admin, APPROVE) // its "ok" reason is dropped: only rejections keep one
                .andExpect(status().isOk()).andExpect(jsonPath("$.rejectionReason").doesNotExist()).andExpect(jsonPath("$.status").value("APPROVED"));
        json(put(kycUrl), seller, STEP_2).andExpect(status().isConflict()); // verified data is frozen
        mvc.perform(get("/api/shops/" + slug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Nhà sách An"))
                .andExpect(jsonPath("$.pickupAddress").doesNotExist());

        // no book API yet, so seed two straight into the table for the admin list's count
        jdbc.update("insert into books (title, slug, author, shop_id) values ('A', 'a', 'X', ?), ('B', 'b', 'Y', ?)", Long.parseLong(shopId), Long.parseLong(shopId));
        // admin list (no status = every submitted KYC) carries the shop's contact details; counts cover all three
        mvc.perform(get("/api/admin/kyc?size=100").cookie(admin))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")].email").value(contains("shop@test.com")))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")].locked").value(contains(false)))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")].bookCount").value(contains(2)))
                .andExpect(jsonPath("$.content[*].status", everyItem(is(oneOf("PENDING", "APPROVED", "REJECTED")))));
        // whitelisted sorts work (status in workflow order), unknown ones are ignored
        mvc.perform(get("/api/admin/kyc?size=100&sort=status,desc&sort=name").cookie(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].status").value(not("PENDING")));
        for (String key : new String[]{"name,desc", "email", "books", "createdAt,desc", "submittedAt", "nope"}) {
            mvc.perform(get("/api/admin/kyc?sort=" + key).cookie(admin)).andExpect(status().isOk());
        }
        mvc.perform(get("/api/admin/kyc?size=100&sort=books,desc").cookie(admin))
                .andExpect(jsonPath("$.content[0].bookCount").value(greaterThanOrEqualTo(2))); // ours has 2
        mvc.perform(get("/api/admin/kyc?size=100&sort=createdAt,desc").cookie(admin))
                .andExpect(jsonPath("$.content[0].shopId").value(Long.parseLong(shopId))); // the newest shop
        // search: name (any case), email or phone, "contains"; wildcards match literally; capped length
        mvc.perform(get("/api/admin/kyc?size=100&q=SÁCH AN").cookie(admin))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")]").isNotEmpty());
        mvc.perform(get("/api/admin/kyc?size=100&q=" + slug).cookie(admin)) // the slug is in no searched field
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")]").isEmpty());
        mvc.perform(get("/api/admin/kyc?size=100&q=901234").cookie(admin))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")]").isNotEmpty());
        mvc.perform(get("/api/admin/kyc?size=100&q=shop@test").cookie(admin))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")]").isNotEmpty());
        mvc.perform(get("/api/admin/kyc?q=%25").cookie(admin)).andExpect(jsonPath("$.page.totalElements").value(0));
        mvc.perform(get("/api/admin/kyc?q=" + "x".repeat(101)).cookie(admin)).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/kyc/counts").cookie(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.APPROVED").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.PENDING").isNumber()).andExpect(jsonPath("$.REJECTED").isNumber())
                .andExpect(jsonPath("$.DRAFT").doesNotExist());

        // lock hides the shop from the storefront (idempotent), unlock brings it back; admins only
        String lock = "/api/admin/shops/" + shopId + "/lock";
        mvc.perform(post(lock).cookie(seller)).andExpect(status().isForbidden());
        mvc.perform(post(lock).cookie(admin)).andExpect(status().isNoContent());
        mvc.perform(post(lock).cookie(admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/shops/" + slug)).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/kyc?locked=true&size=100").cookie(admin))
                .andExpect(jsonPath("$.content[*].locked", everyItem(is(true))))
                .andExpect(jsonPath("$.content[?(@.shopId == " + shopId + ")]").isNotEmpty());
        mvc.perform(get("/api/admin/kyc/counts").cookie(admin)).andExpect(jsonPath("$.LOCKED").value(greaterThanOrEqualTo(1)));
        mvc.perform(post("/api/admin/shops/" + shopId + "/unlock").cookie(admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/shops/" + slug)).andExpect(status().isOk());
        mvc.perform(post("/api/admin/shops/0/lock").cookie(admin)).andExpect(status().isNotFound());
    }

    @Test
    void companyNeedsBusinessInfoAndPaysOutToBusinessAccount() throws Exception {
        Cookie seller = login(signup());
        json(post("/api/my-shop"), seller, shop("co-" + UUID.randomUUID().toString().substring(0, 8)))
                .andExpect(status().isCreated());
        String front = uploadFile(seller, "ID_FRONT"), back = uploadFile(seller, "ID_BACK"), selfie = uploadFile(seller, "SELFIE");
        String license = uploadFile(seller, "BUSINESS_LICENSE");

        json(put("/api/my-shop/kyc"), seller, kyc("COMPANY", front, back, selfie, "CONG TY TNHH SACH AN", null))
                .andExpect(status().isOk());
        mvc.perform(post("/api/my-shop/kyc/submission").cookie(seller))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.business").exists());
        // switching to INDIVIDUAL in the wizard: stale business info is dropped, not an error
        json(put("/api/my-shop/kyc"), seller, kyc("INDIVIDUAL", front, back, selfie, "NGUYEN VAN AN", business(license)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.business").doesNotExist())
                .andExpect(jsonPath("$.documents.BUSINESS_LICENSE").doesNotExist());
        String kyc = kyc("COMPANY", front, back, selfie, "CONG TY TNHH SACH AN", business(license));
        json(put("/api/my-shop/kyc").header("Accept-Language", "vi"), seller, kyc.replace("0123456789", "12ab"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors['bank.accountNumber']").value("phải gồm 6 đến 20 chữ số"));
        json(put("/api/my-shop/kyc"), seller, kyc).andExpect(status().isOk());
        mvc.perform(post("/api/my-shop/kyc/submission").cookie(seller)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.business.taxCode").value("0101234567"))
                .andExpect(jsonPath("$.documents.BUSINESS_LICENSE").exists());
    }

    @Test
    void sellerUploadsAndReplacesTheShopLogo() throws Exception {
        Cookie seller = login(signup());
        String image = "{\"contentType\":\"image/jpeg\",\"size\":" + JPEG.length + "}";
        json(post("/api/my-shop/logo/upload-url"), seller, image).andExpect(status().isNotFound()); // no shop yet
        json(post("/api/my-shop"), seller, shop("logo-" + UUID.randomUUID().toString().substring(0, 8)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.logoUrl").doesNotExist());

        json(post("/api/my-shop/logo/upload-url"), seller, image.replace("image/jpeg", "application/pdf"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("shop.logo-content-type"));
        json(post("/api/my-shop/logo/upload-url"), seller, "{\"contentType\":\"image/png\",\"size\":5242881}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors.size").exists());

        Map<String, Object> first = JsonPath.read(json(post("/api/my-shop/logo/upload-url"), seller, image)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$");
        String firstKey = "{\"key\":\"" + first.get("key") + "\"}";
        json(put("/api/my-shop/logo"), seller, firstKey) // nothing uploaded yet
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("shop.logo-invalid"));
        assertEquals(200, s3Put((String) first.get("uploadUrl"), "image/jpeg", JPEG));

        // another seller cannot claim this shop's file
        Cookie other = login(signup());
        json(post("/api/my-shop"), other, shop("logo-" + UUID.randomUUID().toString().substring(0, 8)));
        json(put("/api/my-shop/logo"), other, firstKey).andExpect(status().isBadRequest());

        String url = JsonPath.read(json(put("/api/my-shop/logo"), seller, firstKey).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.logoUrl");
        assertArrayEquals(JPEG, http.send(HttpRequest.newBuilder(URI.create(url)).build(),
                HttpResponse.BodyHandlers.ofByteArray()).body());
        json(put("/api/my-shop/logo"), seller, firstKey).andExpect(status().isOk()); // a retry must not delete the file

        Map<String, Object> second = JsonPath.read(json(post("/api/my-shop/logo/upload-url"), seller, image)
                .andReturn().getResponse().getContentAsString(), "$");
        assertEquals(200, s3Put((String) second.get("uploadUrl"), "image/jpeg", JPEG));
        json(put("/api/my-shop/logo"), seller, "{\"key\":\"" + second.get("key") + "\"}").andExpect(status().isOk());
        assertFalse(storage.exists((String) first.get("key"))); // the replaced file is gone
        // editing the shop keeps the logo
        json(put("/api/my-shop"), seller, shop("logo-" + UUID.randomUUID().toString().substring(0, 8)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.logoUrl").isString());
    }

    // --- helpers ---

    private String uploadFile(Cookie seller, String type) throws Exception {
        Map<String, Object> r = JsonPath.read(json(post("/api/my-shop/kyc/upload-urls"), seller, upload(type, "image/jpeg"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$");
        assertEquals(200, s3Put((String) r.get("uploadUrl"), "image/jpeg", JPEG));
        return (String) r.get("key");
    }

    private int s3Put(String url, String contentType, byte[] body) throws Exception {
        // HttpClient sets Content-Length from the body; a different length than signed must be refused
        return http.send(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", contentType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private ResultActions json(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, Cookie c,
                               String body) throws Exception {
        return mvc.perform(req.cookie(c).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String upload(String type, String contentType) {
        return "{\"type\":\"%s\",\"contentType\":\"%s\",\"size\":%d}".formatted(type, contentType, JPEG.length);
    }

    private static String shop(String slug) {
        return """
                {"name":"Nhà sách An","slug":"%s","description":"Sách cũ","phone":"0901234567",
                 "email":"shop@test.com","pickupAddress":"1 Lê Lợi, Q1, TP.HCM","pickupLat":10.7769,"pickupLng":106.7009}""".formatted(slug);
    }

    private static String business(String licenseKey) {
        return """
                {"businessName":"Công ty TNHH Sách An","registrationNumber":"0101234567","registrationDate":"2020-01-01",
                 "taxCode":"0101234567","registeredAddress":"1 Lê Lợi, Q1, TP.HCM","licenseKey":"%s"}""".formatted(licenseKey);
    }

    private static String kyc(String type, String front, String back, String selfie, String holder, String business) {
        return """
                {"sellerType":"%s","legalName":"Nguyễn Văn An","idNumber":"001090012345","idIssueDate":"2021-05-01",
                 "idIssuePlace":"Cục CSQLHC về TTXH","dateOfBirth":"1990-01-01","permanentAddress":"Hà Nội",
                 "idFrontKey":"%s","idBackKey":"%s","selfieKey":"%s","business":%s,
                 "bank":{"bankCode":"VCB","accountNumber":"0123456789","accountHolder":"%s"}}"""
                .formatted(type, front, back, selfie, business, holder);
    }

    private String signup() throws Exception {
        String email = UUID.randomUUID() + "@test.com";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("""
                {"fullName":"Seller","email":"%s","password":"s3cret-pass","dateOfBirth":"1990-01-01","sex":"MALE"}"""
                .formatted(email))).andExpect(status().isCreated());
        jdbc.update("UPDATE users SET email_verified_at = now() WHERE email = ?", email); // login requires it
        return email;
    }

    private Cookie login(String email) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"s3cret-pass\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("access_token");
    }

    private Cookie admin() throws Exception {
        String email = signup();
        jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", email);
        return login(email); // role is read into the token at login
    }
}
