package com.jsy_codes.book_lecture_shop.support;

import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * 통합 테스트의 공통 부모.
 * 실제 MySQL(Testcontainers) + 전체 스프링 컨텍스트(보안 필터 포함) + MockMvc를 사용한다.
 * 기본 프로파일(dev)이 적용되므로 시작 시 시드 데이터(InitDB)가 들어간다.
 */
@SpringBootTest(properties = {"app.payment.reconcile.enabled=false", "app.order.expiration.enabled=false",
        "app.progress.flush.enabled=false"})
@AutoConfigureMockMvc
@Import({TestcontainersConfig.class, TestOrders.class})
public abstract class IntegrationTestBase {
}
