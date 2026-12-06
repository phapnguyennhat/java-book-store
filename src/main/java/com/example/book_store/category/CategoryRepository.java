package com.example.book_store.category;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

interface CategoryRepository extends JpaRepository<Category, Long> {
    List<Category> findAllByOrderByPositionAscIdAsc();

    @Query("select coalesce(max(c.position), -1) + 1 from Category c")
    int nextPosition();
}
