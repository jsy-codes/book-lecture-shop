package com.jsy_codes.book_lecture_shop.service;

/** 주문할 상품 한 줄 (상품 ID, 수량) */
public record OrderLine(Long itemId, int count) {
}
