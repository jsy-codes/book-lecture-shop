package com.jsy_codes.book_lecture_shop.order;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.PaymentRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.OrderExpirationService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentOutcome;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 주문 만료(ADR-0003): 기한 지난 결제 대기 주문만 닫고 재고를 한 번만 복구한다. 스케줄러는 꺼 두고 서비스를 직접 부른다. */
class OrderExpirationTest extends IntegrationTestBase {

    @Autowired OrderService orderService;
    @Autowired OrderExpirationService expirationService;
    @Autowired PaymentService paymentService;
    @Autowired TestOrders testOrders;
    @Autowired FakePaymentGateway gateway;
    @Autowired OrderRepository orderRepository;
    @Autowired PaymentRepository paymentRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    @BeforeEach
    void clearLeftovers() {
        gateway.reset();
        // 다른 테스트가 남긴 기한 지난 주문이 이 테스트 도중 처리되어 재고를 흔들지 않도록 먼저 정리한다
        expirationService.expireOverdueOrders();
    }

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

    private OrderStatus statusOf(Long orderId) {
        return orderRepository.findById(orderId).getStatus();
    }

    private void makeOverdue(Long orderId) {
        jdbc.update("update orders set expires_at = date_sub(now(6), interval 1 minute) where id = ?", orderId);
    }

    @Test
    @DisplayName("기한이 지난 결제 대기 주문은 EXPIRED가 되고 재고가 돌아오며, 기한 안의 주문은 그대로다")
    void expiresOnlyOverdueOrders() {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long overdue = orderService.order(user, itemId, 2);
        Long fresh = orderService.order(user, itemId, 1);
        makeOverdue(overdue);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore - 3);

        expirationService.expireOverdueOrders();

        assertThat(statusOf(overdue)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(statusOf(fresh)).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore - 1);
    }

    @Test
    @DisplayName("결제된 주문은 만료 시각이 지나 있어도 만료되지 않는다")
    void paidOrderIsNotExpired() {
        Long user = userId();
        Long orderId = testOrders.orderAndPay(user, seedItemId(), 1);
        makeOverdue(orderId);

        expirationService.expireOverdueOrders();

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);
    }

    @Test
    @DisplayName("만료 작업을 여러 번 돌려도 재고는 한 번만 복구된다")
    void expirationIsIdempotent() {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = orderService.order(user, itemId, 2);
        makeOverdue(orderId);

        expirationService.expireOverdueOrders();
        expirationService.expireOverdueOrders();
        expirationService.expireOverdueOrders();

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }

    @Test
    @DisplayName("만료 작업이 동시에 여러 개 실행되어도 재고는 한 번만 복구된다")
    void concurrentExpirationRestoresStockOnce() throws Exception {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        List<Long> orders = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Long orderId = orderService.order(user, itemId, 1);
            makeOverdue(orderId);
            orders.add(orderId);
        }

        List<CompletableFuture<Integer>> runs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            runs.add(CompletableFuture.supplyAsync(expirationService::expireOverdueOrders));
        }
        int totalExpired = 0;
        for (CompletableFuture<Integer> run : runs) {
            totalExpired += run.get();
        }

        assertThat(totalExpired).isEqualTo(5);
        orders.forEach(id -> assertThat(statusOf(id)).isEqualTo(OrderStatus.EXPIRED));
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }

    @Test
    @DisplayName("만료된 주문은 취소할 수 없고 재고도 다시 늘지 않는다")
    void expiredOrderCannotBeCanceled() {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = orderService.order(user, itemId, 1);
        makeOverdue(orderId);
        expirationService.expireOverdueOrders();

        assertThatThrownBy(() -> orderService.cancelOrder(orderId, user))
                .isInstanceOf(InvalidOrderStateException.class);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }

    @Test
    @DisplayName("PG 승인 중에 주문이 만료되면 결제는 보상 취소되고 주문은 EXPIRED, 재고는 한 번만 복구된다")
    void expirationDuringApprovalIsCompensated() throws Exception {
        Long user = userId();
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = orderService.order(user, itemId, 1);
        String key = UUID.randomUUID().toString();
        gateway.setLatencyMillis(800);

        CompletableFuture<PaymentOutcome> paying =
                CompletableFuture.supplyAsync(() -> paymentService.pay(user, orderId, key));
        Thread.sleep(300);   // 결제 기록이 만들어지고 PG를 호출 중인 시점
        makeOverdue(orderId);
        expirationService.expireOverdueOrders();
        PaymentOutcome outcome = paying.get();

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.EXPIRED);
        assertThat(outcome.paymentStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(paymentRepository.findByIdempotencyKey(key).orElseThrow().getStatus()).isEqualTo(PaymentStatus.CANCELED);
        assertThat(gateway.approvalCount()).isEqualTo(1);
        assertThat(gateway.cancellationCount()).isEqualTo(1);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }
}
