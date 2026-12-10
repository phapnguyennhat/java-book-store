package com.example.book_store.book;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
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
        jdbc.update("insert into books (shop_id, title, slug, author) values (?, 'no cover', 'no-cover', 'A')", open); // bare rows, as other tests insert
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

    @Test
    void feedWalksEveryShelfByCursorWithoutRepeatsOrGaps() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        long open = shop(tag + "-open", "APPROVED", false);
        long locked = shop(tag + "-locked", "APPROVED", true);
        book(open, "plain", null, false, false);
        book(open, "deal", 80L, false, false);
        book(open, "hidden", null, true, false);
        book(locked, "locked", null, false, false);

        // small slices give exactly the list one big slice gives
        List<Integer> all = walk("NEW", 100, null);
        assertThat(walk("NEW", 3, null)).isEqualTo(all);
        List<String> mine = new ArrayList<>();
        walk("NEW", 100, mine);
        assertThat(mine.stream().filter(t -> t.startsWith(tag)).toList()).containsExactly(tag + "deal", tag + "plain");
        List<String> deals = new ArrayList<>();
        walk("DEALS", 2, deals);
        assertThat(deals.stream().filter(t -> t.startsWith(tag)).toList()).containsExactly(tag + "deal");
        // the shuffle holds still across cursors: every visible book once
        List<Integer> shuffled = walk("SUGGESTED", 3, null);
        assertThat(shuffled).doesNotHaveDuplicates();
        assertThat(new HashSet<>(shuffled)).isEqualTo(new HashSet<>(all));

        String newCursor = JsonPath.read(mvc.perform(get("/api/feed/books?shelf=NEW&size=1")).andReturn()
                .getResponse().getContentAsString(), "$.nextCursor");
        mvc.perform(get("/api/feed/books?shelf=DEALS&cursor=" + newCursor)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("cursor.invalid"));
        mvc.perform(get("/api/feed/books?cursor=not-a-cursor")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("cursor.invalid"));
    }

    @Test
    void bookPageIsFoundByShopSlugAndBookSlugWhileOnTheStorefront() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        long open = shop(tag + "-open", "APPROVED", false);
        long other = shop(tag + "-other", "APPROVED", false);
        long locked = shop(tag + "-locked", "APPROVED", true);
        book(open, "plain", 80L, false, false);
        book(open, "hidden", null, true, false);
        book(locked, "plain", null, false, false);
        String openSlug = shopSlug(open);

        mvc.perform(get("/api/books/{shop}/plain", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.slug").value("plain"))
                .andExpect(jsonPath("$.title").value("plain"))
                .andExpect(jsonPath("$.discountedPrice").value(80))
                .andExpect(jsonPath("$.imageUrls[0]").value(startsWith("http")))
                .andExpect(jsonPath("$.shop.name").value(tag + "-open"))
                .andExpect(jsonPath("$.shop.slug").value(openSlug));
        // shelves carry both halves of the URL
        mvc.perform(get("/api/books?size=100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.shopName == '" + tag + "-open')].shopSlug").value(contains(openSlug)))
                .andExpect(jsonPath("$.content[?(@.shopName == '" + tag + "-open')].slug").value(contains("plain")));

        mvc.perform(get("/api/books/{shop}/hidden", openSlug)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("book.not-found"));
        mvc.perform(get("/api/books/{shop}/plain", shopSlug(other))).andExpect(status().isNotFound()); // another shop's slug
        mvc.perform(get("/api/books/{shop}/plain", shopSlug(locked))).andExpect(status().isNotFound());
        mvc.perform(get("/api/books/nope-" + tag + "/plain")).andExpect(status().isNotFound());
    }

    @Test
    void shopBooksSupportCategoryFilterOffsetPaginationAndSorting() throws Exception {
        String tag = UUID.randomUUID().toString().substring(0, 8);
        long open = shop(tag + "-open", "APPROVED", false);
        long other = shop(tag + "-other", "APPROVED", false);
        long locked = shop(tag + "-locked", "APPROVED", true);
        String openSlug = shopSlug(open);

        long catA = jdbc.queryForObject("insert into categories (name_en, name_vi, position) values (?, ?, 100) returning id",
                Long.class, tag + "-catA", tag + "-catA-vi");
        long catB = jdbc.queryForObject("insert into categories (name_en, name_vi, position) values (?, ?, 101) returning id",
                Long.class, tag + "-catB", tag + "-catB-vi");

        // effective prices: Beta=50 (discounted from 200), Alpha=100, Gamma=150
        pricedBook(open, "Gamma", catA, 150, null, false, false);
        pricedBook(open, "Alpha", catA, 100, null, false, false);
        pricedBook(open, "Beta", catB, 200, 50L, false, false);
        pricedBook(open, "Hidden", catA, 10, null, true, false);
        pricedBook(open, "Deleted", catA, 10, null, false, true);
        pricedBook(other, "OtherShop", catA, 10, null, false, false);

        // default: newest first (Beta, Alpha, Gamma), offset pagination
        mvc.perform(get("/api/shops/{slug}/books?page=0&size=2", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Beta", "Alpha")))
                .andExpect(jsonPath("$.page.totalElements").value(3))
                .andExpect(jsonPath("$.page.totalPages").value(2));
        mvc.perform(get("/api/shops/{slug}/books?page=1&size=2", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Gamma")));

        // category filter
        mvc.perform(get("/api/shops/{slug}/books?categoryId=" + catA, openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Alpha", "Gamma")))
                .andExpect(jsonPath("$.page.totalElements").value(2));

        // price sort uses effective price (discountedPrice when set)
        mvc.perform(get("/api/shops/{slug}/books?sort=price,asc", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Beta", "Alpha", "Gamma")));
        mvc.perform(get("/api/shops/{slug}/books?sort=price,desc", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Gamma", "Alpha", "Beta")));

        // title sort, unknown sort falls back safely
        mvc.perform(get("/api/shops/{slug}/books?sort=title,asc", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Alpha", "Beta", "Gamma")));
        mvc.perform(get("/api/shops/{slug}/books?sort=bogus,desc", openSlug)).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].title").value(contains("Beta", "Alpha", "Gamma")));

        // locked or missing shop -> 404 shop.not-found
        mvc.perform(get("/api/shops/{slug}/books", shopSlug(locked))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("shop.not-found"));
        mvc.perform(get("/api/shops/missing-" + tag + "/books")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("shop.not-found"));
    }

    @Test
    void slugifyKeepsAsciiWordsOfTheTitle() {
        assertThat(BookService.slugify("Đắc Nhân Tâm")).isEqualTo("dac-nhan-tam");
        assertThat(BookService.slugify("  Harry Potter & the Philosopher's Stone (2nd ed.) ")).isEqualTo("harry-potter-the-philosopher-s-stone-2nd-ed");
        assertThat(BookService.slugify("ノルウェイの森")).isEqualTo("book");
        String longSlug = BookService.slugify("word ".repeat(40));
        assertThat(longSlug).hasSizeLessThanOrEqualTo(80).doesNotEndWith("-").startsWith("word-word");
    }

    private String shopSlug(long shopId) {
        return jdbc.queryForObject("select slug from shops where id = ?", String.class, shopId);
    }

    /** Ids of the whole shelf, slice by slice; collects titles into {@code titles} when given. */
    private List<Integer> walk(String shelf, int size, List<String> titles) throws Exception {
        List<Integer> ids = new ArrayList<>();
        String cursor = null;
        do {
            var request = get("/api/feed/books").param("shelf", shelf).param("size", String.valueOf(size));
            if (cursor != null) request.param("cursor", cursor);
            String body = mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(lessThanOrEqualTo(size)))
                    .andReturn().getResponse().getContentAsString();
            ids.addAll(JsonPath.read(body, "$.content[*].id"));
            if (titles != null) {
                List<String> t = JsonPath.read(body, "$.content[*].title");
                List<String> shops = JsonPath.read(body, "$.content[*].shopName");
                for (int i = 0; i < t.size(); i++) titles.add(shops.get(i).replaceAll("-.*", "") + t.get(i));
            }
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);
        return ids;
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
        pricedBook(shopId, title, 1L, 100, discounted, hidden, deleted);
    }

    private void pricedBook(long shopId, String title, long categoryId, long price, Long discounted, boolean hidden, boolean deleted) {
        Long id = jdbc.queryForObject("insert into books (shop_id, title, slug, author, category_id, price, discounted_price, hidden, deleted_at)"
                + " values (?, ?, ?, 'A', ?, ?, ?, ?, ?) returning id", Long.class, shopId, title, title.toLowerCase(), categoryId, price, discounted, hidden,
                deleted ? java.sql.Timestamp.from(java.time.Instant.now()) : null);
        jdbc.update("insert into book_images (book_id, position, image_key) values (?, 0, ?)", id, "books/" + shopId + "/x");
    }
}
