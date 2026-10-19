package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

/**
 * 결제 기한이 지난 주문을 닫고 잡아 둔 재고를 돌려준다 (ADR-0003).
 * 주문마다 별도 트랜잭션으로 처리해서, 한 건이 실패해도 나머지는 계속 처리한다.
 * 취소와 같은 순서로 잠근다: 주문 행 → 상품 행(ID 순). 그래서 취소/결제/다른 만료 실행과 겹쳐도 한 번만 반영된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderExpirationService {

    private static final int BATCH_SIZE = 200;

    private final OrderRepository orderRepository;
    private final ItemRepository itemRepository;
    private final PlatformTransactionManager txManager;

    /** 기한이 지난 결제 대기 주문을 만료시킨다. 한 번에 최대 {@value #BATCH_SIZE}건. 만료시킨 주문 수를 돌려준다. */
    public int expireOverdueOrders() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        int expired = 0;
        for (Long orderId : orderRepository.findExpiredPendingOrderIds(LocalDateTime.now(), BATCH_SIZE)) {
            try {
                if (Boolean.TRUE.equals(tx.execute(status -> expireOne(orderId)))) {
                    expired++;
                }
            } catch (RuntimeException e) {
                log.error("주문 만료 처리 실패: orderId={}", orderId, e);
            }
        }
        return expired;
    }

    private boolean expireOne(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId);
        // 조회와 잠금 사이에 결제/취소/다른 만료가 끝냈을 수 있다. 잠근 뒤 상태로 다시 판단한다.
        if (order == null || !order.isExpiredAt(LocalDateTime.now())) {
            return false;
        }
        order.getOrderItems().stream()
                .map(orderItem -> orderItem.getItem().getId())
                .distinct()
                .sorted()
                .forEach(itemRepository::findByIdForUpdate);
        order.expire();
        return true;
    }
}
