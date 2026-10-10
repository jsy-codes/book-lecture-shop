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

/** V9가 delivery/order_item ID를 AUTO_INCREMENT로 바꾸되, 기존 ID와 겹치지 않고 이어서 발급하는지 확인한다. */
class OrderPathIdentityMigrationTest extends IntegrationTestBase {

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("V9 이후 delivery ID는 기존 최대 ID 다음부터 자동 발급되고, 시퀀스 테이블은 사라진다")
    void v9ContinuesFromExistingIds() throws Exception {
        try (MigrationTestDatabase db = new MigrationTestDatabase(mysql, "migration_test_v9")) {
            db.migrate("8");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO delivery (delivery_id, city, status) VALUES (500, 'Busan', 'READY')");
            }

            db.migrate(null);

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO delivery (city, status) VALUES ('Seoul', 'READY')");
                try (ResultSet rs = st.executeQuery("SELECT MAX(delivery_id) FROM delivery")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getLong(1)).isGreaterThan(500L);
                }
                assertThat(autoIncrement(st, "delivery")).isTrue();
                assertThat(autoIncrement(st, "order_item")).isTrue();
                try (ResultSet rs = st.executeQuery(
                        "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() "
                                + "AND table_name IN ('delivery_seq', 'order_item_seq')")) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isZero();
                }
            }
        }
    }

    private boolean autoIncrement(Statement st, String table) throws Exception {
        try (ResultSet rs = st.executeQuery(
                "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() "
                        + "AND table_name = '" + table + "' AND extra LIKE '%auto_increment%'")) {
            assertThat(rs.next()).isTrue();
            return rs.getInt(1) == 1;
        }
    }
}
