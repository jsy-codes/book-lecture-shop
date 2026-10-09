package com.jsy_codes.book_lecture_shop.concurrency;

import org.junit.jupiter.api.Tag;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 낙관적 락(@Version): 충돌하면 트랜잭션 밖에서 재시도한다.
 * 재시도 횟수가 같은 시나리오에서 얼마나 늘어나는지가 이 방식의 비용이다.
 */
@Tag("concurrency")
@TestPropertySource(properties = "app.stock.strategy=optimistic")
class OptimisticLockStockTest extends StockConcurrencyTestBase {

    static final int MAX_ATTEMPTS = 200;

    @Override
    String strategy() {
        return "optimistic";
    }

    @Override
    void placeOrder(Long buyerId, Long itemId, AtomicInteger retries) throws Exception {
        for (int attempt = 1; ; attempt++) {
            try {
                orderService.order(buyerId, itemId, 1);
                return;
            } catch (ObjectOptimisticLockingFailureException | PessimisticLockingFailureException e) {
                if (attempt >= MAX_ATTEMPTS) {
                    throw e;
                }
                retries.incrementAndGet();
                Thread.sleep(ThreadLocalRandom.current().nextInt(1, 6));   // 충돌한 요청이 한꺼번에 다시 몰리지 않게 흩뜨린다
            }
        }
    }
}
