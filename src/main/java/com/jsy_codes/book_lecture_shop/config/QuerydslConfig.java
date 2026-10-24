package com.jsy_codes.book_lecture_shop.config;

import com.querydsl.jpa.impl.JPAQueryFactory;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** QueryDSL 쿼리 팩토리. 주입되는 EntityManager는 트랜잭션마다 알맞은 것을 찾아 주는 공유 프록시라 여러 스레드가 함께 써도 된다. */
@Configuration
public class QuerydslConfig {

    @PersistenceContext
    private EntityManager em;

    @Bean
    public JPAQueryFactory jpaQueryFactory() {
        return new JPAQueryFactory(em);
    }
}
