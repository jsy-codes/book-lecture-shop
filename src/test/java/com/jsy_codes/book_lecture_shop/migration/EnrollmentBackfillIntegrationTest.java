package com.jsy_codes.book_lecture_shop.migration;

import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.MigrationTestDatabase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.containers.MySQLContainer;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V3 백필 SQL(기존 주문 -> 수강권)이 의도대로 동작하는지 확인한다.
 * V3는 "주문 상태가 ORDER였던 시절"의 스키마를 전제로 하므로, 이후 마이그레이션(V6 등)이 적용된 앱 DB에서
 * 다시 실행하면 안 된다. 그래서 별도 DB를 V2까지만 만들고 옛 형식 데이터를 넣은 뒤 V3를 적용해 확인한다.
 */
class EnrollmentBackfillIntegrationTest extends IntegrationTestBase {

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("유효한 주문은 수강권으로 이관되고, 취소된 주문은 이관되지 않으며, 다시 실행해도 중복되지 않는다")
    void backfillCreatesEnrollmentsOnlyForValidOrdersAndIsIdempotent() throws Exception {
        try (MigrationTestDatabase db = new MigrationTestDatabase(mysql, "migration_test_v3")) {
            db.migrate("2");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                st.execute("INSERT INTO users (user_id, order_count, email, password) VALUES (1, 0, 'buyer@test.com', 'pw')");
                st.execute("INSERT INTO users (user_id, order_count, email, password) VALUES (2, 0, 'canceller@test.com', 'pw')");
                st.execute("INSERT INTO item (item_id, dtype, name, price, stock_quantity) VALUES (1, 'Book', 'b', 1000, 10)");
                st.execute("INSERT INTO course (id, title) VALUES (1, 'c')");
                st.execute("INSERT INTO item_course (id, course_id, item_item_id, display_order) VALUES (1, 1, 1, 1)");
                // 주문자 1은 유효한 주문, 주문자 2는 취소된 주문
                st.execute("INSERT INTO orders (id, user_user_id, total_price, status) VALUES (501, 1, 1000, 'ORDER')");
                st.execute("INSERT INTO orders (id, user_user_id, total_price, status) VALUES (502, 2, 1000, 'CANCEL')");
                st.execute("INSERT INTO order_item (order_item_id, item_id, order_id, order_price, count) VALUES (601, 1, 501, 1000, 1)");
                st.execute("INSERT INTO order_item (order_item_id, item_id, order_id, order_price, count) VALUES (602, 1, 502, 1000, 1)");
            }

            db.migrate("3");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                assertThat(statusOf(st, 1)).isEqualTo("ACTIVE");
                assertThat(statusOf(st, 2)).isNull();
                assertThat(count(st)).isEqualTo(1);
            }

            // 다시 실행해도 결과가 같다 (멱등)
            try (Connection c = db.connection()) {
                ScriptUtils.executeSqlScript(c, new ClassPathResource("db/migration/V3__backfill_enrollment.sql"));
            }
            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                assertThat(count(st)).isEqualTo(1);
            }
        }
    }

    private String statusOf(Statement st, int userId) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT status FROM enrollment WHERE user_id = " + userId + " AND course_id = 1")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private int count(Statement st) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM enrollment")) {
            rs.next();
            return rs.getInt(1);
        }
    }
}
