package com.example.book_store.web;

import java.util.List;
import java.util.function.Function;

/**
 * One slice of a cursor-paginated (keyset) list, for infinite scroll: pass {@code nextCursor} back as {@code ?cursor=}
 * to get the items after this slice; it is null on the last slice. Unlike page numbers, rows added while scrolling do
 * not shift later slices (no duplicates or skipped items), and every slice costs the same however deep it is.
 */
public record CursorPage<T>(List<T> content, String nextCursor) {
    public static final int DEFAULT_SIZE = 12;
    public static final int MAX_SIZE = 100;

    /** The requested size within 1..MAX_SIZE; query {@code size + 1} rows so {@link #of} can tell if more exist. */
    public static int clamp(int size) {
        return Math.clamp(size, 1, MAX_SIZE);
    }

    /** {@code rows} holds up to {@code size + 1} items; the extra one only signals that another slice exists. */
    public static <E, T> CursorPage<T> of(List<E> rows, int size, Function<E, T> map, Function<E, String> cursorOf) {
        boolean more = rows.size() > size;
        List<E> slice = more ? rows.subList(0, size) : rows;
        return new CursorPage<>(slice.stream().map(map).toList(), more ? cursorOf.apply(slice.getLast()) : null);
    }
}
