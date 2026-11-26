package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 6: flush 묶음 크기와 한 실행당 처리 한도에 따라 버퍼가 얼마나 빨리 비워지는가 (ADR-0006).
 * 시청자 15,000명이 각자 한 번씩 저장해 dirty 키가 15,000개 쌓였다고 가정하고, flush가 이를 DB로 내리는 시간을 잰다.
 * A. 묶음 크기별 처리 속도(한 실행에 한도 없이 모두 비운다)
 * B. 한 실행의 한도(묶음 크기 x 최대 묶음 수)별로 몇 번의 실행(5초 주기)이 걸려야 다 비워지는가
 * {@code ./gradlew performanceTest --tests "*ProgressFlushTuningTest"}
 */
@Tag("performance")
class ProgressFlushTuningTest extends IntegrationTestBase {

    static final int VIEWERS = 15_000;

    @Autowired DataSource dataSource;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressBuffer buffer;

    private record Drain(String label, int batchSize, double seconds, double rowsPerSecond) {
    }

    private record Backlog(int batchSize, int maxBatches, int perRun, int runs, int leftoverAfterFirst, double firstRunSeconds, double totalSeconds) {
    }

    @Test
    @DisplayName("flush 튜닝: 묶음 크기별 비우는 속도와 실행 한도별 밀림")
    void flushTuning() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        data.cleanup();
        try {
            User author = userService.findByEmail("admin@bookify.com");
            Course course = courseService.createCourse(author, "flush 튜닝 측정 강의", "부제", "설명", CategoryType.SQLD);
            CourseEpisode episode = episodeService.addEpisode(course.getId(), "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
            List<Long> userIds = data.createUsers("perf-flush-", VIEWERS);
            data.analyze();

            flusher.flush();   // 다른 측정이 남긴 키를 비운다
            ReflectionTestUtils.setField(flusher, "maxBatches", 10_000);

            // 예열: 첫 쓰기는 행을 새로 넣으므로 이후 측정과 조건(갱신)을 맞추기 위해 한 번 비워 둔다.
            fill(userIds, course.getId(), episode.getId(), 0);
            ReflectionTestUtils.setField(flusher, "batchSize", 500);
            flusher.flush();

            List<Drain> drains = new ArrayList<>();
            int round = 1;
            for (int size : new int[]{100, 250, 500}) {
                fill(userIds, course.getId(), episode.getId(), round++);
                ReflectionTestUtils.setField(flusher, "batchSize", size);
                long begin = System.nanoTime();
                int written = flusher.flush();
                double seconds = (System.nanoTime() - begin) / 1_000_000_000.0;
                assertThat(written).isEqualTo(VIEWERS);
                assertThat(buffer.pendingCount()).isZero();
                drains.add(new Drain("묶음 " + size, size, seconds, written / seconds));
            }

            List<Backlog> backlogs = new ArrayList<>();
            int[][] settings = {{500, 20}, {500, 40}, {250, 20}, {100, 20}};
            for (int[] s : settings) {
                fill(userIds, course.getId(), episode.getId(), round++);
                ReflectionTestUtils.setField(flusher, "batchSize", s[0]);
                ReflectionTestUtils.setField(flusher, "maxBatches", s[1]);
                int runs = 0;
                int leftoverAfterFirst = 0;
                double firstRun = 0;
                long begin = System.nanoTime();
                while (buffer.pendingCount() > 0 && runs < 100) {
                    long start = System.nanoTime();
                    flusher.flush();
                    runs++;
                    if (runs == 1) {
                        firstRun = (System.nanoTime() - start) / 1_000_000_000.0;
                        leftoverAfterFirst = (int) buffer.pendingCount();
                    }
                }
                double total = (System.nanoTime() - begin) / 1_000_000_000.0;
                backlogs.add(new Backlog(s[0], s[1], s[0] * s[1], runs, leftoverAfterFirst, firstRun, total));
            }

            Integer rows = jdbc.queryForObject("select count(*) from lecture_progress where course_id = ?", Integer.class, course.getId());
            assertThat(rows).as("시청자마다 진도 행은 하나").isEqualTo(VIEWERS);

            report(drains, backlogs);
        } finally {
            ReflectionTestUtils.setField(flusher, "batchSize", 500);
            ReflectionTestUtils.setField(flusher, "maxBatches", 20);
            data.cleanup();
        }
    }

    private void fill(List<Long> userIds, Long courseId, Long episodeId, int round) {
        LocalDateTime now = LocalDateTime.now();
        for (Long userId : userIds) {
            buffer.put(userId, courseId, episodeId, 10 + round, now);
        }
    }

    private void report(List<Drain> drains, List<Backlog> backlogs) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("진도 flush 튜닝\n");
        sb.append(String.format("시청자 %,d명이 각자 한 번씩 저장해 dirty 키 %,d개가 쌓였다고 가정%n%n", VIEWERS, VIEWERS));
        sb.append("A. 묶음 크기별 비우는 속도 (한 실행에 한도 없이 모두 비움)\n");
        sb.append(String.format("%-12s %-10s %-14s%n", "구분", "걸린 시간", "초당 쓰기 건수"));
        for (Drain d : drains) {
            sb.append(String.format("%-12s %-10s %-14s%n", d.label(), String.format("%.2fs", d.seconds()), String.format("%,.0f", d.rowsPerSecond())));
        }
        sb.append("\nB. 한 실행의 한도별 밀림 (5초마다 한 번 실행한다고 가정, 실행 사이에 새 저장은 없다고 가정)\n");
        sb.append(String.format("%-8s %-10s %-12s %-10s %-16s %-14s %-12s%n", "묶음", "최대 묶음 수", "실행당 한도", "필요 실행", "1회 뒤 남은 키", "1회 걸린 시간", "전체 시간"));
        for (Backlog b : backlogs) {
            sb.append(String.format("%-8d %-10d %-12s %-10d %-16s %-14s %-12s%n", b.batchSize(), b.maxBatches(),
                    String.format("%,d", b.perRun()), b.runs(), String.format("%,d", b.leftoverAfterFirst()),
                    String.format("%.2fs", b.firstRunSeconds()), String.format("%.2fs", b.totalSeconds())));
        }
        sb.append("\n실행당 한도보다 동시 시청자가 많으면 주기마다 밀린 키가 쌓인다. 한 실행이 주기(5초)보다 오래 걸려도 마찬가지다.\n");
        System.out.println(sb);
        Files.writeString(Path.of("build/performance-report-progress-flush.txt"), sb.toString(), StandardCharsets.UTF_8);
    }
}
