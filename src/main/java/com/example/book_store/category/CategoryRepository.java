package com.example.book_store.category;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

interface CategoryRepository extends JpaRepository<Category, Long> {
    List<Category> findAllByOrderByPositionAscIdAsc();

    /** Categories that have at least one storefront-visible book in the given shop, in storefront display order. */
    @Query("""
            select c from Category c
            where exists (
                select 1 from Book b
                where b.shopId = :shopId and b.categoryId = c.id
                  and b.deletedAt is null and b.hidden = false and b.imageKeys is not empty
            )
            order by c.position asc, c.id asc""")
    List<Category> findForShop(Long shopId);

    @Query("select coalesce(max(c.position), -1) + 1 from Category c")
    int nextPosition();
}
