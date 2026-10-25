package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.QOrderItem;
import com.querydsl.core.types.Projections;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import java.util.List;

import static com.jsy_codes.book_lecture_shop.domain.QOrder.order;
import static com.jsy_codes.book_lecture_shop.domain.QOrderItem.orderItem;
import static com.jsy_codes.book_lecture_shop.domain.QUser.user;
import static com.jsy_codes.book_lecture_shop.domain.item.QItem.item;

/** 주문 목록 조회 전용 (화면용 DTO). 변경 작업은 OrderRepository가 맡는다. */
@Repository
@RequiredArgsConstructor
public class OrderQueryRepository {

    private final JPAQueryFactory queryFactory;

    /**
     * 내 주문 목록 한 페이지: 최신 주문(id 내림차순)부터, 주문마다 대표 상품(가장 먼저 담긴 주문상품) 한 줄.
     * 목록 SQL 1번 + 전체 개수 SQL 1번으로 끝나고, 주문 수나 상품 수와 상관없이 문 수가 같다.
     */
    public Page<OrderListRow> search(OrderSearch search, Pageable pageable) {
        QOrderItem first = new QOrderItem("firstOrderItem");

        List<OrderListRow> rows = queryFactory
                .select(Projections.constructor(OrderListRow.class,
                        order.id,
                        user.name,
                        item.name,
                        orderItem.orderPrice,
                        orderItem.count,
                        order.totalPrice.subtract(order.discountAmount),
                        order.status,
                        order.orderDate))
                .from(order)
                .join(order.user, user)
                // 대표 상품: 주문의 주문상품 중 id가 가장 작은 것
                .join(orderItem).on(orderItem.order.eq(order).and(orderItem.id.eq(
                        JPAExpressions.select(first.id.min()).from(first).where(first.order.eq(order)))))
                .join(orderItem.item, item)
                .where(emailEq(search.getEmail()), statusEq(search.getOrderStatus()))
                .orderBy(order.id.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize())
                .fetch();

        Long total = queryFactory
                .select(order.count())
                .from(order)
                .join(order.user, user)
                .where(emailEq(search.getEmail()), statusEq(search.getOrderStatus()))
                .fetchOne();

        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    // 값이 없으면 null을 돌려주고, where()는 null 조건을 무시한다
    private BooleanExpression emailEq(String email) {
        return StringUtils.hasText(email) ? user.email.eq(email) : null;
    }

    private BooleanExpression statusEq(OrderStatus status) {
        return status != null ? order.status.eq(status) : null;
    }
}
