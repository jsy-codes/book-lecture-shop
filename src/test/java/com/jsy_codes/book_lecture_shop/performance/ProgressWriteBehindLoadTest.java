package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer;
import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * 단계 6: 진도 저장을 Redis write-behind로 바꾼 뒤의 처리량 (ADR-0006). 같은 부하, 같은 시청자 500명.
 * 저장은 Redis에 덮어쓰기만 하고, 부하가 끝난 뒤 flush가 시청자 500명의 최신 위치를 묶어서 DB에 내린다(그 시간도 잰다).
 * 요청마다 하는 수강권 확인과 에피소드 조회(DB 읽기 2문)는 그대로다(접근 확인 캐시는 끈다).
 * {@code ./gradlew performanceTest --tests "*ProgressWriteBehindLoadTest"}
 */
@Tag("performance")
@TestPropertySource(properties = "app.progress.guard-cache.ttl=PT0S")   // 접근 확인 캐시는 끈다(이 단계의 측정 조건)
class ProgressWriteBehindLoadTest extends ProgressLoadTestBase {

    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressBuffer buffer;

    @Override
    protected String title() {
        return "진도 저장(Redis write-behind)";
    }

    @Override
    protected String reportFile() {
        return "performance-report-progress-write-behind.txt";
    }

    @Override
    protected String afterLoad() {
        long pending = buffer.pendingCount();
        long begin = System.nanoTime();
        int written = flusher.flush();
        double millis = (System.nanoTime() - begin) / 1_000_000.0;
        return String.format("부하 뒤 버퍼에 남은 키 %d개를 flush: DB에 %d건 쓰는 데 %.1fms (시청자마다 최신 위치 한 건으로 합쳐진다)%n",
                pending, written, millis);
    }
}
