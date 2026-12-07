package com.example.book_store.shop;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.JpaSort;
import org.springframework.data.web.PagedModel;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** ADMIN only (SecurityConfig: /api/admin/**). */
@RestController
@RequestMapping("/api/admin/kyc")
@RequiredArgsConstructor
class AdminKycController {
    private final KycService kyc;

    /**
     * Client sort keys, mapped to query expressions. Only these are accepted: the expressions go into the query
     * unescaped ({@link JpaSort#unsafe}), so client input must never reach it directly.
     */
    private static final Map<String, String> SORTS = Map.of(
            "name", "lower(s.name)",
            "email", "s.email",
            "createdAt", "s.createdAt",
            "books", "coalesce((select count(b) from Book b where b.shopId = s.id and b.deletedAt is null), 0)",
            "submittedAt", "k.submittedAt",
            // workflow order (as on the admin cards), not alphabetical. Wrapped in a function because Spring Data
            // prefixes a bare CASE with the root alias ("k.case ..."); function calls are passed through as written.
            "status", "coalesce(case k.status when 'PENDING' then 0 when 'APPROVED' then 1 else 2 end, 2)");

    /**
     * Submitted KYCs in one status, or all of them (PENDING, APPROVED, REJECTED) without {@code status}; {@code locked}
     * narrows to locked (true) or unlocked (false) shops; {@code q} searches name, email and phone (contains, case
     * insensitive, at most 100 characters). Sortable by
     * {@code sort=name|email|status|books|createdAt|submittedAt[,asc|desc]}, unknown keys ignored; default oldest
     * submission first. Page size capped at 100.
     */
    @GetMapping
    PagedModel<KycSummary> list(@RequestParam(required = false) KycStatus status,
                                @RequestParam(required = false) Boolean locked,
                                @RequestParam(required = false) @Size(max = 100) String q, Pageable pageable) {
        Sort sort = Sort.unsorted();
        for (Sort.Order o : pageable.getSort()) {
            String expression = SORTS.get(o.getProperty());
            if (expression != null) sort = sort.and(JpaSort.unsafe(o.getDirection(), expression));
        }
        if (sort.isUnsorted()) sort = JpaSort.unsafe("k.submittedAt");
        // shopId last: rows with equal keys keep a stable order across pages
        sort = sort.and(JpaSort.unsafe("k.shopId"));
        return kyc.list(status, locked, q, PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort));
    }

    /** Totals for the admin summary cards: {"PENDING":n,"APPROVED":n,"REJECTED":n,"LOCKED":n}. */
    @GetMapping("/counts")
    Map<String, Long> counts() {
        return kyc.counts();
    }

    @GetMapping("/{shopId}")
    KycResponse detail(@PathVariable Long shopId) {
        return kyc.detail(shopId);
    }

    /** Approve or reject a PENDING KYC: {"decision":"APPROVED"} or {"decision":"REJECTED","reason":"..."}. */
    @PostMapping("/{shopId}/review")
    KycResponse review(@PathVariable Long shopId, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ReviewRequest r) {
        return kyc.review(shopId, ShopController.userId(jwt), r);
    }
}
