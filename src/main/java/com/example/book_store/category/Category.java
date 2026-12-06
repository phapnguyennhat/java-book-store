package com.example.book_store.category;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "categories")
@Getter
@Setter
@NoArgsConstructor
class Category {
    /** "Other"/"Khác": seeded by V13, receives the books of deleted categories, cannot be deleted itself. */
    static final long FALLBACK_ID = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String nameEn;
    private String nameVi;
    private String imageKey;
    /** Display order, 0 first; set by the admin's drag-and-drop. Ties (concurrent creates) fall back to id. */
    private int position;
}
