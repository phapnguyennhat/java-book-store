package com.example.book_store.auth;

/**
 * Published inside the deleting transaction, so listeners in other packages (e.g. the shop) clean up atomically
 * with the account, without auth depending on them.
 */
public record AccountDeleted(Long userId) {
}
