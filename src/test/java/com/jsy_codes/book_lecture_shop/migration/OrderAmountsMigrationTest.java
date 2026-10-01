package com.jsy_codes.book_lecture_shop.migration;

import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.MigrationTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.MySQLContainer;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/** V5가 total_price가 비어 있던 기존 주문의 금액을 주문 상품에서 계산해 채우는지 확인한다. */
class OrderAmountsMigrationTest extends IntegrationTestBase {

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("V5는 total_price가 NULL이던 기존 주문의 합계를 채우고, 할인은 0으로 둔다")
    void v5BackfillsTotalPrice() throws Exception {
        try (MigrationTestDatabase db = new MigrationTestDatabase(mysql, "migration_test_v5")) {
            db.migrate("4");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO item (item_id, dtype, name, price, stock_quantity) VALUES (1, 'Book', 'b', 1000, 10)");
                st.execute("INSERT INTO orders (id, total_price, status) VALUES (201, NULL, 'ORDER')");   // 상품 2개
                st.execute("INSERT INTO orders (id, total_price, status) VALUES (202, NULL, 'ORDER')");   // 상품 없음
                st.execute("INSERT INTO order_item (order_item_id, item_id, order_id, order_price, count) VALUES (301, 1, 201, 1000, 2)");
                st.execute("INSERT INTO order_item (order_item_id, item_id, order_id, order_price, count) VALUES (302, 1, 201, 500, 1)");
            }

            db.migrate(null);

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                assertThat(amountsOf(st, 201)).containsExactly(2500, 0);
                assertThat(amountsOf(st, 202)).containsExactly(0, 0);
            }
        }
    }

    private int[] amountsOf(Statement st, int orderId) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT total_price, discount_amount FROM orders WHERE id = " + orderId)) {
            assertThat(rs.next()).isTrue();
            return new int[]{rs.getInt(1), rs.getInt(2)};
        }
    }
}
