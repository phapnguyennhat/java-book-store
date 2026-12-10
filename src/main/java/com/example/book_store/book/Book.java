package com.example.book_store.book;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "books")
@Getter
@Setter
@NoArgsConstructor
public class Book {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private Long shopId;
    /** URL key, unique within the shop. Set once from the title at create; edits keep it so links never break. */
    @Column(updatable = false)
    private String slug;
    private String title;
    private String author;
    private Long categoryId; // DB default 1 = "Other"; set to the fallback when its category is deleted
    /** Sanitized HTML (see BookService.HTML). */
    private String description;
    @Enumerated(EnumType.STRING)
    private BookLanguage language;
    private long price;
    private Long discountedPrice; // null = no discount
    private int stock;
    private boolean hidden; // set by the seller: kept in the console, left out of the storefront
    @Column(updatable = false)
    private Instant createdAt;
    private Instant deletedAt;

    /** First is the cover. Eager: at most 5 short keys, and every response needs them; batched to avoid N+1 on lists. */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "book_images", joinColumns = @JoinColumn(name = "book_id"))
    @OrderColumn(name = "position")
    @Column(name = "image_key")
    @BatchSize(size = 100)
    private List<String> imageKeys = new ArrayList<>();
}
