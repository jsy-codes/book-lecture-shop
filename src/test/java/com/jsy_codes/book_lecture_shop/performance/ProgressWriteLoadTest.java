package com.jsy_codes.book_lecture_shop.performance;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.TestPropertySource;

/**
 * 단계 6: 진도 저장을 DB에 직접 쓸 때의 처리량 기준선 (ADR-0006). 저장마다 upsert 한 문장과 커밋 한 번이다.
 * {@code ./gradlew performanceTest --tests "*ProgressWriteLoadTest"}
 */
@Tag("performance")
@TestPropertySource(properties = {"app.progress.write-behind.enabled=false", "app.progress.guard-cache.ttl=PT0S"})
class ProgressWriteLoadTest extends ProgressLoadTestBase {

    @Override
    protected String title() {
        return "진도 저장(DB 직접 쓰기) 기준선";
    }

    @Override
    protected String reportFile() {
        return "performance-report-progress.txt";
    }
}
