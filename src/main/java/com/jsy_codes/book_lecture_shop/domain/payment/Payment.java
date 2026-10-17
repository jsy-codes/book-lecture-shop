package com.jsy_codes.book_lecture_shop.domain.payment;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.exception.InvalidPaymentStateException;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

/**
 * 결제 시도 한 건. 멱등성 키(idempotencyKey)당 하나만 존재한다. (ADR-0003)
 */
@Entity
@Table(name = "payment",
        uniqueConstraints = @UniqueConstraint(name = "uk_payment_idempotency_key", columnNames = "idempotency_key"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    @Column(name = "idempotency_key", nullable = false, length = 100)
    private String idempotencyKey;

    private int amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(length = 100)
    private String pgTransactionId;

    private String failureReason;

    @Column(nullable = false)
    private LocalDateTime requestedAt;

    private LocalDateTime completedAt;

    //==생성 메서드==//
    public static Payment request(Order order, String idempotencyKey, int amount, LocalDateTime now) {
        Payment payment = new Payment();
        payment.order = order;
        payment.idempotencyKey = idempotencyKey;
        payment.amount = amount;
        payment.status = PaymentStatus.REQUESTED;
        payment.requestedAt = now;
        return payment;
    }

    //==상태 전이==//
    public void approve(String pgTransactionId, LocalDateTime now) {
        transitionTo(PaymentStatus.APPROVED);
        this.pgTransactionId = pgTransactionId;
        this.completedAt = now;
    }

    public void fail(String reason, LocalDateTime now) {
        transitionTo(PaymentStatus.FAILED);
        this.failureReason = reason;
        this.completedAt = now;
    }

    /** PG에 요청은 보냈지만 결과를 모른다 (타임아웃). 나중에 PG에 조회해서 확정한다. */
    public void markUnknown() {
        transitionTo(PaymentStatus.UNKNOWN);
    }

    /** 승인된 결제를 되돌린다 (보상). */
    public void cancel(LocalDateTime now) {
        transitionTo(PaymentStatus.CANCELED);
        this.completedAt = now;
    }

    private void transitionTo(PaymentStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new InvalidPaymentStateException("결제 상태를 " + status + "에서 " + next + "(으)로 바꿀 수 없습니다.");
        }
        this.status = next;
    }
}
