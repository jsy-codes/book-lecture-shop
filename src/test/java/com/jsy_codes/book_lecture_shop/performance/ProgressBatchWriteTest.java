package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressBulkRepository;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressBulkRepository.Write;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 6: 진도를 여러 건씩 묶어 저장하면 DB가 초당 몇 건을 받는가 (ADR-0006).
 * ProgressWriteLoadTest(건당 수강권 확인 + 에피소드 조회 + upsert, 건당 커밋)와 같은 5,000건, 같은 시청자 500명을 쓴다.
 * 묶음 크기 1은 "쓰기만" 건당 커밋하는 경우라서, 읽기 2문을 뺀 쓰기 경로의 기준이다.
 * Redis 없이 DB가 묶음 쓰기로 받을 수 있는 한계를 먼저 재서, write-behind가 이길 수 있는 폭을 가늠한다.
 * {@code ./gradlew performanceTest --tests "*ProgressBatchWriteTest"}
 */
@Tag("performance")
class ProgressBatchWriteTest extends IntegrationTestBase {

    static final int VIEWERS = 500;
    static final int ROWS = 5_000;
    static final int[] BATCH_SIZES = {1, 10, 100, 500};

    @Autowired DataSource dataSource;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired LectureProgressBulkRepository bulk;

    private record Result(String label, int batchSize, int threads, double seconds, double rowsPerSecond, double batchMillisP50) {
    }

    @Test
    @DisplayName("진도 묶음 저장: 묶음 크기와 스레드 수별 초당 저장 건수")
    void batchBaseline() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        data.cleanup();
        try {
            User author = userService.findByEmail("admin@bookify.com");
            Course course = courseService.createCourse(author, "진도 묶음 측정 강의", "부제", "설명", CategoryType.SQLD);
            CourseEpisode episode = episodeService.addEpisode(course.getId(), "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");

            List<Long> userIds = new ArrayList<>();
            for (int i = 0; i < VIEWERS; i++) {
                userIds.add(data.createUser("perf-progress-batch-" + i + "@test.local"));
            }
            data.analyze();

            run("예열", 100, 1, ROWS / 5, userIds, course.getId(), episode.getId());

            List<Result> results = new ArrayList<>();
            for (int size : BATCH_SIZES) {
                results.add(run("묶음 " + size, size, 1, ROWS, userIds, course.getId(), episode.getId()));
            }
            results.add(run("묶음 100, 스레드 4", 100, 4, ROWS, userIds, course.getId(), episode.getId()));
            results.add(run("묶음 500, 스레드 4", 500, 4, ROWS, userIds, course.getId(), episode.getId()));

            Integer rows = jdbc.queryForObject("select count(*) from lecture_progress where course_id = ?", Integer.class, course.getId());
            assertThat(rows).as("시청자마다 진도 행은 하나").isEqualTo(VIEWERS);

            report(results);
        } finally {
            data.cleanup();
        }
    }

    /** rows건을 batchSize씩 묶어 threads개 스레드가 나눠 저장한다. 묶음 하나가 문장 하나, 커밋 하나다. */
    private Result run(String label, int batchSize, int threads, int rows, List<Long> userIds, Long courseId, Long episodeId)
            throws Exception {
        int batches = rows / batchSize;
        AtomicInteger next = new AtomicInteger();
        double[] millis = new double[batches];
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        long begin = System.nanoTime();
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                int b;
                while ((b = next.getAndIncrement()) < batches) {
                    List<Write> writes = new ArrayList<>(batchSize);
                    LocalDateTime now = LocalDateTime.now();
                    for (int k = 0; k < batchSize; k++) {
                        int row = b * batchSize + k;
                        writes.add(new Write(userIds.get(row % VIEWERS), courseId, episodeId, row % 3000, null, now));
                    }
                    long start = System.nanoTime();
                    bulk.upsertAll(writes);
                    millis[b] = (System.nanoTime() - start) / 1_000_000.0;
                }
            });
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(300, TimeUnit.SECONDS)).isTrue();
        double seconds = (System.nanoTime() - begin) / 1_000_000_000.0;
        java.util.Arrays.sort(millis);
        return new Result(label, batchSize, threads, seconds, batches * batchSize / seconds, millis[batches / 2]);
    }

    private void report(List<Result> results) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("진도 묶음 저장 기준선 (읽기 없이 쓰기만)\n");
        sb.append(String.format("시청자 %d명, 저장 %,d건, 묶음 하나 = SQL 한 문장 = 커밋 한 번%n%n", VIEWERS, ROWS));
        sb.append(String.format("%-20s %-10s %-14s %-18s %-14s%n", "구분", "걸린 시간", "초당 저장 건수", "묶음 하나 p50(ms)", "동시 시청자 환산"));
        for (Result r : results) {
            sb.append(String.format("%-20s %-10s %-14s %-18.2f %-14s%n", r.label(),
                    String.format("%.2fs", r.seconds()), String.format("%,.0f", r.rowsPerSecond()), r.batchMillisP50(),
                    String.format("%,d명", (int) (r.rowsPerSecond() * 5))));
        }
        sb.append("\n동시 시청자 환산 = 초당 저장 건수 x 5 (시청자 1명이 5초마다 저장). 요청마다 하는 수강권 확인은 포함하지 않는다.\n");
        System.out.println(sb);
        Files.writeString(Path.of("build/performance-report-progress-batch.txt"), sb.toString(), StandardCharsets.UTF_8);
    }
}
