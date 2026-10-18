package com.jsy_codes.book_lecture_shop.support;

import com.jsy_codes.book_lecture_shop.service.OrderLine;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentOutcome;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * 테스트용 도우미: 주문은 결제 대기로 시작하므로, "구매 완료" 상태가 필요한 테스트는 주문 후 결제까지 한 번에 한다.
 * 가짜 PG가 정상 승인하는 기본 동작을 쓴다.
 */
@Component
public class TestOrders {

    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;

    public Long orderAndPay(Long userId, Long itemId, int count) {
        Long orderId = orderService.order(userId, itemId, count);
        pay(userId, orderId);
        return orderId;
    }

    public Long orderAndPay(Long userId, List<OrderLine> lines) {
        Long orderId = orderService.order(userId, lines);
        pay(userId, orderId);
        return orderId;
    }

    public PaymentOutcome pay(Long userId, Long orderId) {
        return paymentService.pay(userId, orderId, UUID.randomUUID().toString());
    }
}
