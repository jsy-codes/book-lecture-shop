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

/** V4(categoryType 숫자 -> 문자열) 마이그레이션이 기존 데이터를 보존하는지 확인한다. */
class CategoryTypeMigrationTest extends IntegrationTestBase {

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("V4는 기존 숫자 값(0, 1, NULL)을 문자열로 변환하고 NULL은 NULL로 둔다")
    void v4ConvertsLegacyOrdinalValues() throws Exception {
        try (MigrationTestDatabase db = new MigrationTestDatabase(mysql, "migration_test_v4")) {
            db.migrate("3");

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                insertLegacy(st, 101, "0");
                insertLegacy(st, 102, "1");
                insertLegacy(st, 103, "NULL");
            }

            db.migrate(null);

            try (Connection c = db.connection(); Statement st = c.createStatement()) {
                assertThat(categoryOf(st, 101)).isEqualTo("INFO_PROCESS");
                assertThat(categoryOf(st, 102)).isEqualTo("SQLD");
                assertThat(categoryOf(st, 103)).isNull();
            }
        }
    }

    private void insertLegacy(Statement st, int id, String categoryValue) throws Exception {
        st.execute("INSERT INTO post (id, title) VALUES (" + id + ", 'p" + id + "')");
        st.execute("INSERT INTO book_post (id, category_type) VALUES (" + id + ", " + categoryValue + ")");
    }

    private String categoryOf(Statement st, int id) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT category_type FROM book_post WHERE id = " + id)) {
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }
}
