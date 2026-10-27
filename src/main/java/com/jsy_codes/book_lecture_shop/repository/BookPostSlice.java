package com.jsy_codes.book_lecture_shop.repository;

import java.util.List;

/** keyset 페이징 한 번의 결과. nextCursor가 null이면 마지막 페이지다. */
public record BookPostSlice(List<BookPostListRow> rows, String nextCursor) {
}
