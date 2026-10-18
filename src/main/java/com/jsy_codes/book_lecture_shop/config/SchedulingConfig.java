package com.jsy_codes.book_lecture_shop.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** {@code @Scheduled} 작업(결제 재확인, 주문 만료)을 켠다. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
