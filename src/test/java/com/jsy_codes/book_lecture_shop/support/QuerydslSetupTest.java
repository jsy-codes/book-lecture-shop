package com.jsy_codes.book_lecture_shop.support;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.querydsl.core.BooleanBuilder;
import com.querydsl.jpa.impl.JPAQueryFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static com.jsy_codes.book_lecture_shop.domain.QUser.user;
import static org.assertj.core.api.Assertions.assertThat;

/** QueryDSL 설정 확인: Q클래스가 생성되고, 쿼리가 실제 DB(Testcontainers MySQL)에서 실행된다. */
class QuerydslSetupTest extends IntegrationTestBase {

    @Autowired JPAQueryFactory queryFactory;

    @Test
    @DisplayName("Q클래스로 조건 조회와 개수 조회가 실행된다")
    void queriesRun() {
        Long total = queryFactory.select(user.count()).from(user).fetchOne();
        User found = queryFactory.selectFrom(user).where(user.email.eq("user1@bookify.com")).fetchOne();

        assertThat(total).isGreaterThan(0);
        assertThat(found).isNotNull();
        assertThat(found.getEmail()).isEqualTo("user1@bookify.com");
    }

    @Test
    @DisplayName("BooleanBuilder로 만든 선택 조건은 값이 없으면 빠지고 있으면 적용된다")
    void dynamicConditions() {
        String email = null;
        BooleanBuilder noCondition = new BooleanBuilder();
        if (email != null) {
            noCondition.and(user.email.eq(email));
        }
        List<User> all = queryFactory.selectFrom(user).where(noCondition).fetch();

        BooleanBuilder withEmail = new BooleanBuilder();
        withEmail.and(user.email.eq("user1@bookify.com"));
        List<User> one = queryFactory.selectFrom(user).where(withEmail).fetch();

        assertThat(all.size()).isGreaterThan(one.size());
        assertThat(one).hasSize(1);
    }
}
