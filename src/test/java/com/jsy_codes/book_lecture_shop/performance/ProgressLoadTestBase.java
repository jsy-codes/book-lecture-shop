package com.jsy_codes.book_lecture_shop.performance;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.PerfData;
import com.jsy_codes.book_lecture_shop.support.QueryStats;
import com.jsy_codes.book_lecture_shop.support.QueryStats.Sample;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 진도 저장 부하 측정의 공통 부분 (ADR-0006). 시청자 500명(각자 수강권 보유)이 번갈아 저장하는 경로
 * (수강권 확인 + 에피소드 조회 + 저장)를 스레드 1~40개로 5,000번씩 처리하는 시간, 지연, 동시 시청자 환산(초당 저장 수 x 5초)을 잰다.
 * 서비스(save)를 직접 호출하므로 HTTP와 보안 필터는 빠진다. 커넥션 풀(기본 10개)보다 스레드가 많아지면 대기 시간이 지연에 포함된다.
 * 저장 방식은 하위 클래스가 정한다(DB 직접 쓰기 / Redis write-behind).
 */
abstract class ProgressLoadTestBase extends IntegrationTestBase {

    static final int VIEWERS = 500;
    static final int CALLS = 5_000;
    static final int[] THREAD_LEVELS = {1, 4, 10, 20, 40};
    static final int SAVE_INTERVAL_SECONDS = 5;

    @Autowired EntityManagerFactory emf;
    @Autowired DataSource dataSource;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired LectureProgressService progressService;

    /** 보고서 제목 */
    protected abstract String title();

    /** 보고서 파일 이름(build/ 아래) */
    protected abstract String reportFile();

    /** 부하를 모두 처리한 뒤, 검증 전에 할 일(예: 버퍼 비우기). 보고서에 덧붙일 줄을 돌려준다. */
    protected String afterLoad() {
        return "";
    }

    private record Level(int threads, double seconds, double savesPerSecond, double p50, double p95, double p99, int errors) {
        int supportedViewers() {
            return (int) (savesPerSecond * SAVE_INTERVAL_SECONDS);
        }
    }

    @Test
    @DisplayName("진도 저장: 저장 1번의 SQL 문 수, 스레드 수별 처리량과 지연")
    void loadBaseline() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        PerfData data = new PerfData(jdbc);
        data.cleanup();
        try {
            // 강의 1개와 에피소드 1개, 수강권을 가진 시청자 500명
            User author = userService.findByEmail("admin@bookify.com");
            Book book = new Book();
            book.setName("진도 부하 측정 책 " + System.nanoTime());
            book.setPrice(10000);
            book.setStockQuantity(100);
            book.setAuthor(author);
            itemRepository.save(book);
            Course course = courseService.createCourse(author, "진도 부하 측정 강의", "부제", "설명", CategoryType.SQLD);
            itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
            CourseEpisode episode = episodeService.addEpisode(course.getId(), "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
            jdbc.update("update course_episode set duration_seconds = 3600 where id = ?", episode.getId());

            List<Long> userIds = new ArrayList<>();
            List<Object[]> enrollments = new ArrayList<>();
            for (int i = 0; i < VIEWERS; i++) {
                Long userId = data.createUser("perf-progress-" + i + "@test.local");
                userIds.add(userId);
                enrollments.add(new Object[]{userId, course.getId()});
            }
            jdbc.batchUpdate("insert into enrollment (user_id, course_id, status, granted_at) values (?, ?, 'ACTIVE', now(6))", enrollments);
            data.analyze();

            // 저장 1번이 DB로 보내는 SQL 문 수와 단독 실행 시간
            QueryStats stats = new QueryStats(emf);
            AtomicInteger counter = new AtomicInteger();
            Sample single = stats.measure(() -> {
                int n = counter.getAndIncrement();
                progressService.save(userIds.get(n % VIEWERS), course.getId(), episode.getId(), 30 + n % 100, false);
                return 1;
            }, 30);

            // 예열
            run(1, 500, userIds, course.getId(), episode.getId());

            List<Level> levels = new ArrayList<>();
            for (int threads : THREAD_LEVELS) {
                levels.add(run(threads, CALLS, userIds, course.getId(), episode.getId()));
            }

            String extra = afterLoad();

            Integer rows = jdbc.queryForObject("select count(*) from lecture_progress where course_id = ?", Integer.class, course.getId());
            assertThat(rows).as("시청자마다 진도 행은 하나").isEqualTo(VIEWERS);
            assertThat(levels).allSatisfy(l -> assertThat(l.errors()).as("스레드 %d개일 때 오류", l.threads()).isZero());

            report(single, levels, extra);
        } finally {
            data.cleanup();
        }
    }

    /** 스레드 threads개가 calls번의 저장을 나눠서 처리한다. 저장마다 시청자를 번갈아 고르고 위치를 5초씩 늘린다. */
    private Level run(int threads, int calls, List<Long> userIds, Long courseId, Long episodeId) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger next = new AtomicInteger();
        AtomicInteger errors = new AtomicInteger();
        double[] millis = new double[calls];
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                } catch (InterruptedException e) {
                    return;
                }
                int i;
                while ((i = next.getAndIncrement()) < calls) {
                    Long userId = userIds.get(i % VIEWERS);
                    int position = (i / VIEWERS) * SAVE_INTERVAL_SECONDS % 3000;
                    long begin = System.nanoTime();
                    try {
                        progressService.save(userId, courseId, episodeId, position, false);
                    } catch (Exception e) {
                        errors.incrementAndGet();
                    }
                    millis[i] = (System.nanoTime() - begin) / 1_000_000.0;
                }
            });
        }
        ready.await();
        long begin = System.nanoTime();
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(300, TimeUnit.SECONDS)).isTrue();
        double seconds = (System.nanoTime() - begin) / 1_000_000_000.0;

        Arrays.sort(millis);
        return new Level(threads, seconds, calls / seconds,
                millis[calls / 2], millis[(int) (calls * 0.95)], millis[(int) (calls * 0.99)], errors.get());
    }

    private void report(Sample single, List<Level> levels, String extra) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append(title()).append("\n");
        sb.append(String.format("시청자 %d명, 저장 %,d번, 시청자 1명당 %d초마다 저장한다고 가정%n%n", VIEWERS, CALLS, SAVE_INTERVAL_SECONDS));
        sb.append(String.format("저장 1번 = SQL %d문, 단독 실행 중앙값 %.2fms%n%n", single.statements(), single.millis()));
        sb.append(String.format("%-8s %-10s %-14s %-9s %-9s %-9s %-14s%n",
                "스레드", "걸린 시간", "초당 저장 수", "p50(ms)", "p95(ms)", "p99(ms)", "동시 시청자 환산"));
        for (Level l : levels) {
            sb.append(String.format("%-8d %-10s %-14s %-9.2f %-9.2f %-9.2f %-14s%n",
                    l.threads(), String.format("%.1fs", l.seconds()), String.format("%,.0f", l.savesPerSecond()),
                    l.p50(), l.p95(), l.p99(), String.format("%,d명", l.supportedViewers())));
        }
        if (!extra.isEmpty()) {
            sb.append("\n").append(extra);
        }
        sb.append("\n동시 시청자 환산 = 초당 저장 수 x ").append(SAVE_INTERVAL_SECONDS)
                .append(" (저장 경로만의 값이다. 같은 DB가 다른 요청도 처리하면 더 줄어든다)\n");
        System.out.println(sb);
        Files.writeString(Path.of("build/" + reportFile()), sb.toString(), StandardCharsets.UTF_8);
    }
}
