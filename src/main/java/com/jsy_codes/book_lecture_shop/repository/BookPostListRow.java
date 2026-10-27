package com.jsy_codes.book_lecture_shop.repository;

import java.time.LocalDateTime;

/** 도서 글 목록 화면 한 줄. 글과 책을 한 번의 쿼리로 읽어 화면에 쓰는 값만 담는다. */
public record BookPostListRow(
        Long id,
        String title,
        String content,
        String bookImageUrl,
        int price,
        int stockQuantity,
        LocalDateTime createdAt) {
}
