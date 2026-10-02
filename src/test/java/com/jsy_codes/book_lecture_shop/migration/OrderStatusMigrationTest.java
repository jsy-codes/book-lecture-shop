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

/** V6가 기존 주문 상태(ORDER, CANCEL)를 새 상태(PAID, CANCELED)로 변환하는지 확인한다. */
class OrderStatusMigrationTest extends IntegrationTestBase {

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("V6는 ORDER는 PAID로, CANCEL은 CANCELED로 변환한다")
    void v6ConvertsLegacyStatuses() throws Exception {
        try (MigrationTestDatabase db = new MigrationTestDatabase(mysql, "migration_test_v6")) {
            db.migrate("5");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO orders (id, total_price, status) VALUES (401, 0, 'ORDER')");
                st.execute("INSERT INTO orders (id, total_price, status) VALUES (402, 0, 'CANCEL')");
            }

            db.migrate(null);

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                assertThat(statusOf(st, 401)).isEqualTo("PAID");
                assertThat(statusOf(st, 402)).isEqualTo("CANCELED");
            }
        }
    }

    private String statusOf(Statement st, int id) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT status FROM orders WHERE id = " + id)) {
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }
}
