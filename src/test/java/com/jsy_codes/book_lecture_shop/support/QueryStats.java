package com.jsy_codes.book_lecture_shop.support;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;

/**
 * 요청 하나가 DB로 보낸 SQL 문 수와 걸린 시간을 잰다 (Hibernate Statistics 사용).
 * 문 수는 JDBC PreparedStatement 준비 횟수라서 N+1처럼 같은 모양의 쿼리가 반복되면 그대로 늘어난다.
 */
public class QueryStats {

    /** statements: SQL 문 수, millis: 여러 번 잰 시간의 중앙값, bytes: 응답 크기(또는 반환 건수), entityLoads: 영속성 컨텍스트로 읽어 들인 엔티티 수 */
    public record Sample(long statements, double millis, int bytes, long entityLoads) {
    }

    private final Statistics statistics;

    public QueryStats(EntityManagerFactory emf) {
        this.statistics = emf.unwrap(SessionFactory.class).getStatistics();
        this.statistics.setStatisticsEnabled(true);
    }

    /** 두 번 예열한 뒤 runs번 재서 SQL 문 수(마지막 실행)와 시간의 중앙값을 돌려준다. request는 응답 크기를 돌려준다. */
    public Sample measure(Callable<Integer> request, int runs) throws Exception {
        request.call();
        request.call();
        List<Double> times = new ArrayList<>();
        long statements = 0;
        long entityLoads = 0;
        int bytes = 0;
        for (int i = 0; i < runs; i++) {
            statistics.clear();
            long begin = System.nanoTime();
            bytes = request.call();
            times.add((System.nanoTime() - begin) / 1_000_000.0);
            statements = statistics.getPrepareStatementCount();
            entityLoads = statistics.getEntityLoadCount();
        }
        Collections.sort(times);
        return new Sample(statements, times.get(times.size() / 2), bytes, entityLoads);
    }
}
