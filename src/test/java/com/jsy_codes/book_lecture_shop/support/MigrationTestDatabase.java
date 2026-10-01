package com.jsy_codes.book_lecture_shop.support;

import org.flywaydb.core.Flyway;
import org.testcontainers.containers.MySQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * 마이그레이션 테스트용 별도 DB. 테스트 컨테이너 안에 만들고 끝나면 지운다.
 * 앱이 쓰는 DB는 비어 있는 상태에서 모든 마이그레이션이 한 번에 실행되므로 "기존 데이터 변환"을 검증할 수 없다.
 * 그래서 목표 버전까지만 적용 -> 옛 형식 데이터 삽입 -> 다음 버전 적용 순서로 확인한다.
 */
public class MigrationTestDatabase implements AutoCloseable {

    private final String rootUrl;
    private final String dbName;
    private final String password;

    public MigrationTestDatabase(MySQLContainer<?> mysql, String dbName) throws SQLException {
        this.rootUrl = "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getFirstMappedPort() + "/";
        this.dbName = dbName;
        this.password = mysql.getPassword(); // 테스트 컨테이너는 root 비밀번호가 계정 비밀번호와 같다
        try (Connection c = DriverManager.getConnection(rootUrl, "root", password); Statement st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + dbName);
            st.execute("CREATE DATABASE " + dbName);
        }
    }

    /** target이 null이면 최신 버전까지 */
    public void migrate(String target) {
        var config = Flyway.configure().dataSource(rootUrl + dbName, "root", password);
        if (target != null) {
            config.target(target);
        }
        config.load().migrate();
    }

    public Connection connection() throws SQLException {
        return DriverManager.getConnection(rootUrl + dbName, "root", password);
    }

    @Override
    public void close() throws SQLException {
        try (Connection c = DriverManager.getConnection(rootUrl, "root", password); Statement st = c.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + dbName);
        }
    }
}
