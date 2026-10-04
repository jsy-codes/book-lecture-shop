package com.jsy_codes.book_lecture_shop.service.stock;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;

/**
 * 주문 시 재고를 확보(차감)하고 주문상품을 만드는 방식.
 * 동시성 제어 방식을 {@code app.stock.strategy} 설정으로 바꿔 끼우며 비교하기 위한 지점이다.
 * 반드시 호출하는 쪽(OrderService.order)의 트랜잭션 안에서 실행되어야 한다.
 */
public interface StockStrategy {

    /** 상품의 재고를 count만큼 차감하고 그 주문상품을 반환한다. 재고가 모자라면 NotEnoughStockException. */
    OrderItem reserve(Long itemId, int count);
}
