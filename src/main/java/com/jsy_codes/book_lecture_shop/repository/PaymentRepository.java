package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.payment.Payment;
import org.springframework.data.jpa.repository.JpaRepository;

import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;

import java.util.Collection;
import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    /** 이 주문에 주어진 상태의 결제가 있는가 (진행 중이거나 완료된 결제의 중복 방지) */
    boolean existsByOrder_IdAndStatusIn(Long orderId, Collection<PaymentStatus> statuses);
}
