package com.jsy_codes.book_lecture_shop.concurrency;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.TestPropertySource;

/** 조건부 UPDATE(stock >= count): 같은 시나리오에서 정확히 재고만큼만 팔려야 한다. */
@Tag("concurrency")
@TestPropertySource(properties = "app.stock.strategy=conditional")
class ConditionalUpdateStockTest extends StockConcurrencyTestBase {

    @Override
    String strategy() {
        return "conditional";
    }
}
