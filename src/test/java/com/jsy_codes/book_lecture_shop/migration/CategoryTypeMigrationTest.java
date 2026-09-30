package com.jsy_codes.book_lecture_shop.migration;

import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.containers.MySQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V4(categoryType 숫자 -> 문자열) 마이그레이션이 기존 데이터를 보존하는지 확인한다.
 * 앱이 쓰는 DB는 비어 있는 상태에서 V4가 실행되므로 데이터 변환이 검증되지 않는다.
 * 그래서 같은 컨테이너 안에 별도 DB를 만들어 V3까지만 적용 -> 옛 형식 데이터 삽입 -> V4 적용 순서로 확인한다.
 */
class CategoryTypeMigrationTest extends IntegrationTestBase {

    private static final String DB = "migration_test";

    @Autowired MySQLContainer<?> mysql;

    @Test
    @DisplayName("V4는 기존 숫자 값(0, 1, NULL)을 문자열로 변환하고 NULL은 NULL로 둔다")
    void v4ConvertsLegacyOrdinalValues() throws Exception {
        String rootUrl = "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getFirstMappedPort() + "/";
        String root = "root";
        String password = mysql.getPassword(); // 테스트 컨테이너는 root 비밀번호가 계정 비밀번호와 같다

        try (Connection c = DriverManager.getConnection(rootUrl, root, password); Statement st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + DB);
            st.execute("CREATE DATABASE " + DB);
        }

        try {
            Flyway.configure()
                    .dataSource(rootUrl + DB, root, password)
                    .target("3")
                    .load()
                    .migrate();

            try (Connection c = DriverManager.getConnection(rootUrl + DB, root, password); Statement st = c.createStatement()) {
                for (int[] row : new int[][]{{101, 0}, {102, 1}}) {
                    st.execute("INSERT INTO post (id, title) VALUES (" + row[0] + ", 'p" + row[0] + "')");
                    st.execute("INSERT INTO book_post (id, category_type) VALUES (" + row[0] + ", " + row[1] + ")");
                }
                st.execute("INSERT INTO post (id, title) VALUES (103, 'p103')");
                st.execute("INSERT INTO book_post (id, category_type) VALUES (103, NULL)");
            }

            Flyway.configure()
                    .dataSource(rootUrl + DB, root, password)
                    .load()
                    .migrate();

            try (Connection c = DriverManager.getConnection(rootUrl + DB, root, password); Statement st = c.createStatement()) {
                assertThat(categoryOf(st, 101)).isEqualTo("INFO_PROCESS");
                assertThat(categoryOf(st, 102)).isEqualTo("SQLD");
                assertThat(categoryOf(st, 103)).isNull();
            }
        } finally {
            try (Connection c = DriverManager.getConnection(rootUrl, root, password); Statement st = c.createStatement()) {
                st.execute("DROP DATABASE IF EXISTS " + DB);
            }
        }
    }

    private String categoryOf(Statement st, int id) throws Exception {
        try (ResultSet rs = st.executeQuery("SELECT category_type FROM book_post WHERE id = " + id)) {
            assertThat(rs.next()).isTrue();
            return rs.getString(1);
        }
    }
}
