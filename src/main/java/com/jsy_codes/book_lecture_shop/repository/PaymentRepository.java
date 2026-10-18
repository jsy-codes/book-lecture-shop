package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.Payment;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** 이 주문에 주어진 상태의 결제가 있는가 (진행 중이거나 완료된 결제의 중복 방지) */
    boolean existsByOrder_IdAndStatusIn(Long orderId, Collection<PaymentStatus> statuses);

    /** 결제 행을 잠그고 읽는다 (현재 읽기). 주문 행을 먼저 잠근 뒤에만 호출한다: 주문 → 결제 순서. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> findByIdForUpdate(@Param("id") Long id);

    /** 결제가 속한 주문 id. 엔티티를 읽지 않아서 영속성 컨텍스트에 오래된 결제 상태를 남기지 않는다. */
    @Query("select p.order.id from Payment p where p.id = :id")
    Long findOrderIdById(@Param("id") Long id);

    /** 요청한 지 오래됐는데 결과를 모르는 결제 (UNKNOWN 재확인 대상) */
    @Query("select p.id from Payment p where p.status = :status and p.requestedAt < :before order by p.id")
    List<Long> findIdsByStatusAndRequestedAtBefore(@Param("status") PaymentStatus status,
                                                   @Param("before") LocalDateTime before);

    /** 승인 상태로 남아 있는데 주문은 이미 닫힌(취소/만료) 결제: PG 취소가 필요하다 */
    @Query("select p.id from Payment p where p.status = com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus.APPROVED"
            + " and p.completedAt < :before and p.order.status in :orderStatuses order by p.id")
    List<Long> findApprovedIdsOnOrdersIn(@Param("orderStatuses") Collection<OrderStatus> orderStatuses,
                                         @Param("before") LocalDateTime before);
}
