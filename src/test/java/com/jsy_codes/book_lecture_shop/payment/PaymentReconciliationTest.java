package com.jsy_codes.book_lecture_shop.payment;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.PaymentRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway.Behavior;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UNKNOWN 결제 재확인과 닫힌 주문의 승인 취소(보상/환불 재시도). 스케줄러는 꺼 두고 서비스 메서드를 직접 부른다.
 * 공유 DB에 다른 테스트가 남긴 결제도 함께 처리되므로 반환 건수 대신 이 테스트가 만든 결제의 상태를 확인한다.
 */
class PaymentReconciliationTest extends IntegrationTestBase {

    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;
    @Autowired FakePaymentGateway gateway;
    @Autowired OrderRepository orderRepository;
    @Autowired PaymentRepository paymentRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;

    @BeforeEach
    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    private Long userId() {
        return ((CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com")).getUserId();
    }

    private Long seedItemId() {
        return itemRepository.findAll().get(0).getId();
    }

    private int stockOf(Long itemId) {
        return itemRepository.findById(itemId).orElseThrow().getStockQuantity();
    }

    private OrderStatus orderStatus(Long orderId) {
        return orderRepository.findById(orderId).getStatus();
    }

    private PaymentStatus paymentStatus(String key) {
        return paymentRepository.findByIdempotencyKey(key).orElseThrow().getStatus();
    }

    private String newKey() {
        return UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("승인 후 응답이 유실된 UNKNOWN 결제는 PG 조회로 APPROVED가 되고 주문이 PAID가 된다 (이중 승인 없음)")
    void unknownBecomesApproved() {
        Long user = userId();
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_AFTER_APPROVE);
        paymentService.pay(user, orderId, key);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.UNKNOWN);
        gateway.setBehavior(Behavior.OK);

        paymentService.reconcileUnknownPayments(Duration.ZERO);

        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.APPROVED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(gateway.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("PG에 닿지 않은 UNKNOWN 결제는 FAILED가 되고, 주문은 결제 대기라 새 키로 다시 결제할 수 있다")
    void unknownBecomesFailedWhenPgHasNoRecord() {
        Long user = userId();
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_BEFORE_APPROVE);
        paymentService.pay(user, orderId, key);
        gateway.setBehavior(Behavior.OK);

        paymentService.reconcileUnknownPayments(Duration.ZERO);

        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.FAILED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);

        String retryKey = newKey();
        paymentService.pay(user, orderId, retryKey);
        assertThat(paymentStatus(retryKey)).isEqualTo(PaymentStatus.APPROVED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PAID);
    }

    @Test
    @DisplayName("minAge보다 최근 결제는 건드리지 않고, 재확인을 두 번 해도 결과는 같다")
    void respectsMinAgeAndIsIdempotent() {
        Long user = userId();
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_AFTER_APPROVE);
        paymentService.pay(user, orderId, key);
        gateway.setBehavior(Behavior.OK);

        paymentService.reconcileUnknownPayments(Duration.ofMinutes(10));
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.UNKNOWN);

        paymentService.reconcileUnknownPayments(Duration.ZERO);
        paymentService.reconcileUnknownPayments(Duration.ZERO);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.APPROVED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(gateway.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("UNKNOWN인 사이 주문이 취소됐고 PG는 승인했다면, 재확인 때 승인을 취소하고 재고는 한 번만 복구된다")
    void unknownOnCanceledOrderIsCompensated() {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = orderService.order(user, itemId, 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_AFTER_APPROVE);
        paymentService.pay(user, orderId, key);
        orderService.cancelOrder(orderId, user);
        gateway.setBehavior(Behavior.OK);

        paymentService.reconcileUnknownPayments(Duration.ZERO);

        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.CANCELED);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.approvalCount()).isEqualTo(1);
        assertThat(gateway.cancellationCount()).isEqualTo(1);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }

    @Test
    @DisplayName("결제된 주문을 취소하면 승인이 남는다: 주기 작업이 PG 취소(환불)를 마무리하고 두 번째 실행은 아무것도 바꾸지 않는다")
    void refundsApprovedPaymentOfCanceledOrder() {
        Long user = userId();
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        paymentService.pay(user, orderId, key);
        orderService.cancelOrder(orderId, user);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.APPROVED);

        paymentService.cancelApprovedPaymentsOnClosedOrders(Duration.ZERO);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.cancellationCount()).isEqualTo(1);

        paymentService.cancelApprovedPaymentsOnClosedOrders(Duration.ZERO);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.cancellationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("PG 취소가 실패하면 APPROVED로 남고, PG가 돌아온 뒤 재시도로 정리된다")
    void failedCompensationIsRetried() {
        Long user = userId();
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        paymentService.pay(user, orderId, key);
        orderService.cancelOrder(orderId, user);

        gateway.setCancelFails(true);
        paymentService.cancelApprovedPaymentsOnClosedOrders(Duration.ZERO);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.APPROVED);
        assertThat(gateway.cancellationCount()).isZero();

        gateway.setCancelFails(false);
        paymentService.cancelApprovedPaymentsOnClosedOrders(Duration.ZERO);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.cancellationCount()).isEqualTo(1);
    }
}
