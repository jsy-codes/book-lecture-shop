package com.jsy_codes.book_lecture_shop.support;

import org.hibernate.resource.jdbc.spi.StatementInspector;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hibernate가 DB로 보내는 SQL 문장을 그대로 모은다 (측정 테스트 전용).
 * 쿼리 빌더가 만든 SQL이 우리가 생각한 모양인지 EXPLAIN으로 확인하려고 쓴다.
 * 사용하려면 테스트에 spring.jpa.properties.hibernate.session_factory.statement_inspector=이 클래스 이름을 준다.
 */
public class SqlCapture implements StatementInspector {

    private static final List<String> CAPTURED = new CopyOnWriteArrayList<>();
    private static volatile boolean on;

    public static void start() {
        CAPTURED.clear();
        on = true;
    }

    public static List<String> stop() {
        on = false;
        return new ArrayList<>(CAPTURED);
    }

    @Override
    public String inspect(String sql) {
        if (on) {
            CAPTURED.add(sql);
        }
        return sql;
    }
}
