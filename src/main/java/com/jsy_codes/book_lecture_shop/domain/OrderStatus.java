package com.jsy_codes.book_lecture_shop.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * 주문 상태와 허용되는 전이 규칙.
 * <pre>
 * PENDING_PAYMENT --결제--> PAID --취소--> CANCELED
 *        \------------취소------------------^
 * </pre>
 * CANCELED는 끝 상태다. 전이 규칙을 한 곳에 두어 "취소된 주문을 또 취소" 같은 상태 오류를 막는다.
 */
public enum OrderStatus {
    PENDING_PAYMENT, PAID, CANCELED;

    public Set<OrderStatus> allowedNext() {
        return switch (this) {
            case PENDING_PAYMENT -> EnumSet.of(PAID, CANCELED);
            case PAID -> EnumSet.of(CANCELED);
            case CANCELED -> EnumSet.noneOf(OrderStatus.class);
        };
    }

    public boolean canTransitionTo(OrderStatus next) {
        return allowedNext().contains(next);
    }
}
