package com.jsy_codes.book_lecture_shop.course;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 여러 건 저장(upsertAll)의 규칙: 삽입/갱신, 오래된 저장 무시, 완료 유지, 같은 문장 안의 중복 키. */
class LectureProgressBulkIntegrationTest extends IntegrationTestBase {

    @Autowired LectureProgressBulkRepository bulk;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired JdbcTemplate jdbc;

    private Long userId;
    private Long courseId;
    private Long episodeId;
    private Long otherEpisodeId;
    private final LocalDateTime t0 = LocalDateTime.of(2026, 11, 30, 12, 0, 0);

    @BeforeEach
    void setUp() {
        User author = userService.findByEmail("admin@bookify.com");
        userId = userService.findByEmail("user2@bookify.com").getId();
        Course course = courseService.createCourse(author, "벌크 저장 테스트 강의", "부제", "설명", CategoryType.SQLD);
        courseId = course.getId();
        CourseEpisode e1 = episodeService.addEpisode(courseId, "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        CourseEpisode e2 = episodeService.addEpisode(courseId, "2강", 2, "https://www.youtube.com/watch?v=bbbbbbbbbbb");
        episodeId = e1.getId();
        otherEpisodeId = e2.getId();
    }

    private Write write(Long episode, int position, LocalDateTime completedAt, LocalDateTime at) {
        return new Write(userId, courseId, episode, position, completedAt, at);
    }

    private Map<String, Object> row(Long episode) {
        return jdbc.queryForMap("select position_seconds, completed_at, updated_at from lecture_progress "
                + "where user_id = ? and episode_id = ?", userId, episode);
    }

    @Test
    @DisplayName("여러 건을 한 번에 저장하고, 다시 저장하면 같은 행을 갱신한다")
    void insertsThenUpdates() {
        bulk.upsertAll(List.of(write(episodeId, 10, null, t0), write(otherEpisodeId, 20, null, t0)));
        bulk.upsertAll(List.of(write(episodeId, 30, null, t0.plusSeconds(5))));

        assertThat(row(episodeId).get("position_seconds")).isEqualTo(30);
        assertThat(row(otherEpisodeId).get("position_seconds")).isEqualTo(20);
        assertThat(jdbc.queryForObject("select count(*) from lecture_progress where user_id = ? and course_id = ?",
                Integer.class, userId, courseId)).isEqualTo(2);
    }

    @Test
    @DisplayName("갱신 시각이 더 오래된 저장은 위치를 되돌리지 못한다")
    void staleWriteDoesNotOverwriteNewerPosition() {
        bulk.upsertAll(List.of(write(episodeId, 300, null, t0.plusSeconds(10))));
        bulk.upsertAll(List.of(write(episodeId, 50, null, t0)));   // 늦게 도착한 오래된 저장

        assertThat(row(episodeId).get("position_seconds")).isEqualTo(300);
        LocalDateTime updatedAt = jdbc.queryForObject(
                "select updated_at from lecture_progress where user_id = ? and episode_id = ?",
                LocalDateTime.class, userId, episodeId);
        assertThat(updatedAt).isEqualTo(t0.plusSeconds(10));
    }

    @Test
    @DisplayName("완료 시각은 한 번 정해지면 이후 저장으로 바뀌지 않는다")
    void completedAtIsKept() {
        bulk.upsertAll(List.of(write(episodeId, 590, t0, t0)));
        bulk.upsertAll(List.of(write(episodeId, 10, null, t0.plusSeconds(5)),
                write(otherEpisodeId, 5, null, t0)));

        Map<String, Object> row = row(episodeId);
        assertThat(row.get("position_seconds")).isEqualTo(10);          // 위치는 최신 저장을 따라간다
        assertThat(row.get("completed_at")).isNotNull();                // 완료는 유지된다
        assertThat(row(otherEpisodeId).get("completed_at")).isNull();
    }

    @Test
    @DisplayName("한 문장 안에 같은 키가 여러 번 있으면 뒤의 행이 이긴다")
    void laterRowWinsWithinOneStatement() {
        bulk.upsertAll(List.of(write(episodeId, 10, null, t0), write(episodeId, 20, null, t0.plusSeconds(5))));

        assertThat(row(episodeId).get("position_seconds")).isEqualTo(20);
    }

    @Test
    @DisplayName("한 문장의 최대 행 수를 넘겨도 나눠서 모두 저장한다")
    void splitsLargeBatches() {
        // 같은 회원의 에피소드 2개만 있으므로, 다른 회원 600명을 만들어 한 번에 저장한다
        List<Write> writes = new java.util.ArrayList<>();
        for (int i = 0; i < 600; i++) {
            jdbc.update("insert into users (order_count, created_at, email, name, password, role) "
                    + "values (0, now(6), ?, 'bulk', '{noop}pw', 'USER')", "perf-bulk-" + i + "@test.local");
            Long id = jdbc.queryForObject("select user_id from users where email = ?", Long.class, "perf-bulk-" + i + "@test.local");
            writes.add(new Write(id, courseId, episodeId, i, null, t0));
        }
        try {
            bulk.upsertAll(writes);

            assertThat(jdbc.queryForObject("select count(*) from lecture_progress where course_id = ? and episode_id = ?",
                    Integer.class, courseId, episodeId)).isEqualTo(600);
        } finally {
            jdbc.update("delete from lecture_progress where user_id in (select user_id from users where email like 'perf-bulk-%@test.local')");
            jdbc.update("delete from users where email like 'perf-bulk-%@test.local'");
        }
    }
}
