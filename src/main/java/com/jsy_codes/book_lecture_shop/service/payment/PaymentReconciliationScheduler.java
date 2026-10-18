package com.jsy_codes.book_lecture_shop.service.payment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 주기적으로 (1) 결과를 모르는 결제를 PG에 조회해 확정하고 (2) 닫힌 주문에 남은 승인을 PG에서 취소한다. (ADR-0003)
 * 테스트에서는 {@code app.payment.reconcile.enabled=false}로 끄고 서비스 메서드를 직접 호출한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payment.reconcile.enabled", havingValue = "true", matchIfMissing = true)
public class PaymentReconciliationScheduler {

    private final PaymentService paymentService;

    @Value("${app.payment.reconcile.min-age:PT1M}")
    private Duration minAge = Duration.ofMinutes(1);

    @Scheduled(fixedDelayString = "${app.payment.reconcile.interval:PT30S}")
    public void run() {
        int resolved = paymentService.reconcileUnknownPayments(minAge);
        int canceled = paymentService.cancelApprovedPaymentsOnClosedOrders(minAge);
        if (resolved > 0 || canceled > 0) {
            log.info("결제 재확인: UNKNOWN 확정 {}건, 승인 취소 {}건", resolved, canceled);
        }
    }
}
