package com.jsy_codes.book_lecture_shop.payment;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.PaymentRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway.Behavior;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentOutcome;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 결제 흐름(ADR-0003): 멱등성, 거절, 응답 유실(UNKNOWN), 권한, 상태 검증, 보상(PG 취소).
 */
class PaymentFlowIntegrationTest extends IntegrationTestBase {

    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;
    @Autowired FakePaymentGateway gateway;
    @Autowired OrderRepository orderRepository;
    @Autowired PaymentRepository paymentRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    private Long userId(String email) {
        return ((CustomUserDetails) userDetailsService.loadUserByUsername(email)).getUserId();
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
    @DisplayName("정상 결제: 주문은 PAID, 결제는 APPROVED, PG 승인은 1번")
    void payApproves() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        String key = newKey();

        PaymentOutcome outcome = paymentService.pay(user, orderId, key);

        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(outcome.orderStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.APPROVED);
        assertThat(gateway.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 키로 두 번 결제해도 결제 기록 1건, PG 승인 1번, 같은 결제 id")
    void sameKeyIsIdempotent() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();

        PaymentOutcome first = paymentService.pay(user, orderId, key);
        PaymentOutcome second = paymentService.pay(user, orderId, key);

        assertThat(second.paymentId()).isEqualTo(first.paymentId());
        assertThat(second.paymentStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(gateway.approvalCount()).isEqualTo(1);
        Integer rows = jdbc.queryForObject(
                "select count(*) from payment where idempotency_key = ?", Integer.class, key);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 주문에 쓴 키를 재사용하면 거부된다")
    void keyCannotBeReusedForAnotherOrder() {
        Long user = userId("user1@bookify.com");
        Long orderA = orderService.order(user, seedItemId(), 1);
        Long orderB = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        paymentService.pay(user, orderA, key);

        assertThatThrownBy(() -> paymentService.pay(user, orderB, key))
                .isInstanceOf(InvalidOrderRequestException.class);
        assertThat(orderStatus(orderB)).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    @DisplayName("카드 거절: 결제 FAILED, 주문은 결제 대기 유지, 새 키로 재시도하면 성공")
    void declineThenRetry() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        String failedKey = newKey();
        gateway.setBehavior(Behavior.DECLINE);

        PaymentOutcome declined = paymentService.pay(user, orderId, failedKey);

        assertThat(declined.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);

        gateway.setBehavior(Behavior.OK);
        String retryKey = newKey();
        PaymentOutcome retried = paymentService.pay(user, orderId, retryKey);

        assertThat(retried.paymentStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(paymentStatus(failedKey)).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    @DisplayName("PG가 요청과 다른 금액을 승인하면 주문은 결제 완료가 되지 않고 PG 승인은 취소된다")
    void approvedAmountMismatchIsRejectedAndCompensated() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setApprovedAmountOverride(1);   // 주문 금액과 다른 금액으로 승인한다

        PaymentOutcome outcome = paymentService.pay(user, orderId, key);

        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.FAILED);
        assertThat(gateway.approvalCount()).isEqualTo(1);       // PG에서는 승인됐지만
        assertThat(gateway.cancellationCount()).isEqualTo(1);   // 곧바로 취소했다
    }

    @Test
    @DisplayName("승인 후 응답 유실: UNKNOWN으로 남고 주문은 PAID가 되지 않으며, 새 키로 이중 결제를 시도할 수 없다")
    void timeoutAfterApproveLeavesUnknown() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_AFTER_APPROVE);

        PaymentOutcome outcome = paymentService.pay(user, orderId, key);

        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(gateway.approvalCount()).isEqualTo(1);

        gateway.setBehavior(Behavior.OK);
        assertThatThrownBy(() -> paymentService.pay(user, orderId, newKey()))
                .isInstanceOf(InvalidOrderStateException.class);
        assertThat(gateway.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("PG에 닿기 전 시간 초과도 UNKNOWN으로 기록한다 (PG 기록이 없는지는 조회로만 알 수 있다)")
    void timeoutBeforeApproveLeavesUnknown() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        String key = newKey();
        gateway.setBehavior(Behavior.TIMEOUT_BEFORE_APPROVE);

        PaymentOutcome outcome = paymentService.pay(user, orderId, key);

        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.UNKNOWN);
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(gateway.approvalCount()).isZero();
    }

    @Test
    @DisplayName("타인의 주문은 결제할 수 없다")
    void cannotPayOthersOrder() {
        Long owner = userId("user1@bookify.com");
        Long attacker = userId("user2@bookify.com");
        Long orderId = orderService.order(owner, seedItemId(), 1);

        assertThatThrownBy(() -> paymentService.pay(attacker, orderId, newKey()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(gateway.approvalCount()).isZero();
        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.PENDING_PAYMENT);
    }

    @Test
    @DisplayName("결제 기한이 지난 주문은 결제할 수 없고 PG를 호출하지 않는다")
    void cannotPayExpiredOrder() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);
        jdbc.update("update orders set expires_at = date_sub(now(6), interval 1 minute) where id = ?", orderId);

        assertThatThrownBy(() -> paymentService.pay(user, orderId, newKey()))
                .isInstanceOf(InvalidOrderStateException.class);
        assertThat(gateway.approvalCount()).isZero();
    }

    @Test
    @DisplayName("취소된 주문과 이미 결제된 주문은 결제할 수 없다")
    void cannotPayCanceledOrPaidOrder() {
        Long user = userId("user1@bookify.com");
        Long canceled = orderService.order(user, seedItemId(), 1);
        orderService.cancelOrder(canceled, user);
        Long paid = orderService.order(user, seedItemId(), 1);
        paymentService.pay(user, paid, newKey());
        int approvalsBefore = gateway.approvalCount();

        assertThatThrownBy(() -> paymentService.pay(user, canceled, newKey()))
                .isInstanceOf(InvalidOrderStateException.class);
        assertThatThrownBy(() -> paymentService.pay(user, paid, newKey()))
                .isInstanceOf(InvalidOrderStateException.class);
        assertThat(gateway.approvalCount()).isEqualTo(approvalsBefore);
    }

    @Test
    @DisplayName("빈 키나 너무 긴 키는 거부된다")
    void invalidKeyRejected() {
        Long user = userId("user1@bookify.com");
        Long orderId = orderService.order(user, seedItemId(), 1);

        assertThatThrownBy(() -> paymentService.pay(user, orderId, " "))
                .isInstanceOf(InvalidOrderRequestException.class);
        assertThatThrownBy(() -> paymentService.pay(user, orderId, "k".repeat(101)))
                .isInstanceOf(InvalidOrderRequestException.class);
    }

    @Test
    @DisplayName("PG 처리 중에 주문이 취소되면 승인된 결제는 보상 취소되고 재고는 한 번만 복구된다")
    void compensatesWhenOrderCanceledDuringApproval() throws Exception {
        Long user = userId("user1@bookify.com");
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = orderService.order(user, itemId, 1);
        String key = newKey();
        gateway.setLatencyMillis(800);

        CompletableFuture<PaymentOutcome> paying =
                CompletableFuture.supplyAsync(() -> paymentService.pay(user, orderId, key));
        Thread.sleep(300); // 1단계(결제 기록 생성)가 끝나고 PG 호출 중인 시점
        orderService.cancelOrder(orderId, user);
        PaymentOutcome outcome = paying.get();

        assertThat(orderStatus(orderId)).isEqualTo(OrderStatus.CANCELED);
        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(paymentStatus(key)).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.approvalCount()).isEqualTo(1);
        assertThat(gateway.cancellationCount()).isEqualTo(1);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }
}
