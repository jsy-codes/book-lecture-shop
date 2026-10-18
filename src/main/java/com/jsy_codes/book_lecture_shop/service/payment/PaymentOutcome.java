package com.jsy_codes.book_lecture_shop.service.payment;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;

/**
 * 결제 요청의 현재 결과. 같은 멱등성 키로 다시 요청하면 그 시점의 결제 상태를 돌려준다.
 * (처리 중인 결제에 같은 키가 또 오면 REQUESTED가 보일 수 있다.)
 */
public record PaymentOutcome(Long paymentId, PaymentStatus paymentStatus, Long orderId, OrderStatus orderStatus) {
}
