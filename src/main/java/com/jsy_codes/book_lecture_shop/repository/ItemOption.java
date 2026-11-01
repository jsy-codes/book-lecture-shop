package com.jsy_codes.book_lecture_shop.repository;

/** 주문 폼 드롭다운에 쓰는 상품 한 줄. 상품 엔티티 전체 대신 id와 이름만 읽는다. */
public record ItemOption(Long id, String name) {
}
