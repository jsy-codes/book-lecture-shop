package com.jsy_codes.book_lecture_shop.concurrency;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.TestPropertySource;

/**
 * baseline: 락 없는 원래 방식. 초과 판매/재고 불일치가 재현되는 것을 표로 보여 주는 용도라 불변식은 검사하지 않는다.
 */
@Tag("concurrency")
@TestPropertySource(properties = "app.stock.strategy=naive")
class StockOversellReproductionTest extends StockConcurrencyTestBase {

    @Override
    String strategy() {
        return "naive";
    }

    @Override
    boolean assertConsistency() {
        return false;
    }
}
