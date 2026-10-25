package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;

import java.time.LocalDateTime;

/** 주문 목록 화면 한 줄. 엔티티 대신 화면에 쓰는 값만 담아 한 번의 쿼리로 읽는다. */
public record OrderListRow(
        Long id,
        String userName,
        String itemName,
        int orderPrice,
        int count,
        int finalPrice,
        OrderStatus status,
        LocalDateTime orderDate) {
}
