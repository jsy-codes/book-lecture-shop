package com.jsy_codes.book_lecture_shop.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 주기적으로 결제 기한이 지난 주문을 만료시킨다. 테스트에서는 {@code app.order.expiration.enabled=false}로 끈다. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.order.expiration.enabled", havingValue = "true", matchIfMissing = true)
public class OrderExpirationScheduler {

    private final OrderExpirationService orderExpirationService;

    @Scheduled(fixedDelayString = "${app.order.expiration.interval:PT30S}")
    public void run() {
        int expired = orderExpirationService.expireOverdueOrders();
        if (expired > 0) {
            log.info("결제 기한이 지난 주문 {}건을 만료 처리했습니다.", expired);
        }
    }
}
