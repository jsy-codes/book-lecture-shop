package com.jsy_codes.book_lecture_shop.repository;



import com.jsy_codes.book_lecture_shop.annotation.MainDiscountPolicy;
import com.jsy_codes.book_lecture_shop.discount.DiscountPolicy;
import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.User;
//import jakarta.persistence.criteria.*;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.TypedQuery;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
@Getter
public class OrderRepository {

    private final EntityManager em;
    private final DiscountPolicy discountPolicy;

//migration 예정
    public OrderRepository(EntityManager em,@MainDiscountPolicy DiscountPolicy discountPolicy) {
        this.discountPolicy = discountPolicy;
        this.em = em;
    }

    public boolean existsByUserIdAndCourseId(Long userId, List<Long> bookIds) {
        if(userId == null || bookIds.isEmpty()) return false;
        Long count = em.createQuery("select count(o)" +
                                        " from Order o" +
                                        " join o.orderItems oi" +
                                        " join oi.item i" +
                                        " where o.user.id = :userid" +
                                        "  and i.id in :bookIds" +
                                        "  and o.status = :status",Long.class)
                                        .setParameter("userid",userId)
                                        .setParameter("bookIds",bookIds)
                                        .setParameter("status", OrderStatus.PAID)
                                        .getSingleResult();
        return count > 0;

    }




    public void save(Order order) {
        em.persist(order);
    }

    public Order findById(Long id) {
        return em.find(Order.class, id);
    }

    /**
     * 취소처럼 주문 상태를 바꾸는 작업용: 주문 행을 SELECT ... FOR UPDATE로 잠그고 읽는다.
     * 같은 주문에 대한 동시 요청이 한 줄로 서서, 뒤 요청은 앞 요청이 커밋한 최신 상태를 본다.
     */
    public Order findByIdForUpdate(Long id) {
        return em.find(Order.class, id, LockModeType.PESSIMISTIC_WRITE);
    }

    /** 결제 기한이 지난 결제 대기 주문의 id (오래된 순). 만료 작업이 한 번에 처리할 양을 limit으로 제한한다. */
    public List<Long> findExpiredPendingOrderIds(LocalDateTime now, int limit) {
        return em.createQuery("select o.id from Order o" +
                        " where o.status = :status and o.expiresAt <= :now" +
                        " order by o.expiresAt", Long.class)
                .setParameter("status", OrderStatus.PENDING_PAYMENT)
                .setParameter("now", now)
                .setMaxResults(limit)
                .getResultList();
    }

    public int discount(User user, int price) { return discountPolicy.discount(user, price); }

    public List<Order> findAllByString(OrderSearch orderSearch) {

        String jpql = "select o from Order o join o.user u";
        boolean isFirstCondition = true;
        System.out.println("orderSearch = " + orderSearch.getOrderStatus()+" "+orderSearch.getEmail());
        //주문 상태 검색
        if (orderSearch.getOrderStatus() != null) {
            if (isFirstCondition) {
                jpql += " where";
                isFirstCondition = false;
            } else {
                jpql += " and";
            }
            jpql += " o.status = :status";
        }

        //회원 이름 검색
        if (StringUtils.hasText(orderSearch.getEmail())) {
            if (isFirstCondition) {
                jpql += " where";
                isFirstCondition = false;
            } else {
                jpql += " and";
            }
            jpql += " u.email = :email";
        }

        TypedQuery<Order> query = em.createQuery(jpql, Order.class)
                .setMaxResults(1000);

        if (orderSearch.getOrderStatus() != null) {
            query = query.setParameter("status", orderSearch.getOrderStatus());
        }
        if (StringUtils.hasText(orderSearch.getEmail())) {
            query = query.setParameter("email", orderSearch.getEmail());
        }

        return query.getResultList();
    }

//    /**
//     * JPA Criteria
//     */
//    public List<Order> findAllByCriteria(OrderSearch orderSearch) {
//        CriteriaBuilder cb = em.getCriteriaBuilder();
//        CriteriaQuery<Order> cq = cb.createQuery(Order.class);
//        Root<Order> o = cq.from(Order.class);
//        Join<Object, Object> m = o.join("user", JoinType.INNER);
//
//        List<Predicate> criteria = new ArrayList<>();
//
//        //주문 상태 검색
//        if (orderSearch.getOrderStatus() != null) {
//            Predicate status = cb.equal(o.get("status"), orderSearch.getOrderStatus());
//            criteria.add(status);
//        }
//        //회원 이름 검색
//        if (StringUtils.hasText(orderSearch.getUserName())) {
//            Predicate name =
//                    cb.like(m.<String>get("name"), "%" + orderSearch.getUserName() + "%");
//            criteria.add(name);
//        }
//
//        cq.where(cb.and(criteria.toArray(new Predicate[criteria.size()])));
//        TypedQuery<Order> query = em.createQuery(cq).setMaxResults(1000);
//        return query.getResultList();
//    }

}

