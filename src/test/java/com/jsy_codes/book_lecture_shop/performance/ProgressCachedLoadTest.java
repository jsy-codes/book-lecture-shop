package com.jsy_codes.book_lecture_shop.performance;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.TestPropertySource;

/**
 * 단계 6: write-behind에 수강권/에피소드 확인 캐시(30초)까지 더한 처리량 (ADR-0006). 같은 부하, 같은 시청자 500명.
 * 캐시가 찬 뒤의 저장은 DB를 읽지 않으므로 평소 저장 요청이 DB 커넥션을 쓰지 않는다.
 * {@code ./gradlew performanceTest --tests "*ProgressCachedLoadTest"}
 */
@Tag("performance")
@TestPropertySource(properties = "app.progress.guard-cache.ttl=PT30S")
class ProgressCachedLoadTest extends ProgressWriteBehindLoadTest {

    @Override
    protected String title() {
        return "진도 저장(Redis write-behind + 접근 확인 캐시)";
    }

    @Override
    protected String reportFile() {
        return "performance-report-progress-cached.txt";
    }
}
