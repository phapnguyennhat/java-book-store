package com.example.book_store.book;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// shortcut: only what the admin shop list counts today; grows into the catalog when the books module is built.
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
    private String title;
    private String author;
    private Long categoryId; // DB default 1 = "Other"; set to the fallback when its category is deleted
}
