package com.jsy_codes.book_lecture_shop.payment;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.payment.Payment;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import com.jsy_codes.book_lecture_shop.exception.InvalidPaymentStateException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaymentStateTest {

    private final LocalDateTime now = LocalDateTime.of(2026, 11, 29, 12, 0);

    private Payment requested() {
        return Payment.request(new Order(), "key-1", 10000, now);
    }

    @Test
    @DisplayName("전이 규칙: 요청 -> 승인/실패/알 수 없음, 알 수 없음 -> 승인/실패, 승인 -> 취소, 실패와 취소는 끝 상태")
    void transitionMatrix() {
        assertThat(PaymentStatus.REQUESTED.allowedNext())
                .containsExactlyInAnyOrder(PaymentStatus.APPROVED, PaymentStatus.FAILED, PaymentStatus.UNKNOWN);
        assertThat(PaymentStatus.UNKNOWN.allowedNext())
                .containsExactlyInAnyOrder(PaymentStatus.APPROVED, PaymentStatus.FAILED);
        assertThat(PaymentStatus.APPROVED.allowedNext()).containsExactly(PaymentStatus.CANCELED);
        assertThat(PaymentStatus.FAILED.allowedNext()).isEmpty();
        assertThat(PaymentStatus.CANCELED.allowedNext()).isEmpty();
    }

    @Test
    @DisplayName("승인하면 거래 ID와 완료 시각이 기록된다")
    void approve() {
        Payment payment = requested();

        payment.approve("tx-1", now.plusSeconds(1));

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
        assertThat(payment.getPgTransactionId()).isEqualTo("tx-1");
        assertThat(payment.getCompletedAt()).isEqualTo(now.plusSeconds(1));
    }

    @Test
    @DisplayName("응답을 모르는 결제(UNKNOWN)도 나중에 승인으로 확정할 수 있다")
    void unknownThenApproved() {
        Payment payment = requested();
        payment.markUnknown();

        payment.approve("tx-1", now);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
    }

    @Test
    @DisplayName("끝 상태이거나 규칙에 없는 전이는 거부된다")
    void invalidTransitions() {
        Payment failed = requested();
        failed.fail("거절", now);
        assertThatThrownBy(() -> failed.approve("tx", now)).isInstanceOf(InvalidPaymentStateException.class);

        Payment requested = requested();
        assertThatThrownBy(() -> requested.cancel(now)).isInstanceOf(InvalidPaymentStateException.class);

        Payment approved = requested();
        approved.approve("tx", now);
        approved.cancel(now);
        assertThatThrownBy(() -> approved.cancel(now)).isInstanceOf(InvalidPaymentStateException.class);
    }
}
