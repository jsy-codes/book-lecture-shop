package com.jsy_codes.book_lecture_shop.domain.payment;

import java.util.EnumSet;
import java.util.Set;

/**
 * 결제 상태와 허용되는 전이 규칙.
 * <pre>
 * REQUESTED --승인--> APPROVED --보상 취소--> CANCELED
 *     |  \--거절--> FAILED
 *     \--응답 없음--> UNKNOWN --조회로 확인--> APPROVED 또는 FAILED
 * </pre>
 * UNKNOWN은 PG에 요청은 보냈지만 결과를 모르는 상태다(타임아웃). 실패로 단정하면 이미 승인된 결제를 놓친다.
 * FAILED, CANCELED는 끝 상태다.
 */
public enum PaymentStatus {
    REQUESTED, APPROVED, FAILED, UNKNOWN, CANCELED;

    public Set<PaymentStatus> allowedNext() {
        return switch (this) {
            case REQUESTED -> EnumSet.of(APPROVED, FAILED, UNKNOWN);
            case UNKNOWN -> EnumSet.of(APPROVED, FAILED);
            case APPROVED -> EnumSet.of(CANCELED);
            case FAILED, CANCELED -> EnumSet.noneOf(PaymentStatus.class);
        };
    }

    public boolean canTransitionTo(PaymentStatus next) {
        return allowedNext().contains(next);
    }
}
