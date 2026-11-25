package com.jsy_codes.book_lecture_shop.course;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressBulkRepository;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService.ProgressView;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer;
import com.jsy_codes.book_lecture_shop.service.ProgressSaveGuard;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;

/**
 * 장애 경로(ADR-0006): Redis가 안 될 때와 DB 쓰기가 실패할 때. 실제 컨테이너를 내리면 다른 테스트가 깨지므로
 * 버퍼와 벌크 저장소를 스파이로 감싸 예외를 던지게 한다(스파이는 테스트마다 원래대로 돌아온다).
 */
class LectureProgressFailureIntegrationTest extends IntegrationTestBase {

    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired TestOrders testOrders;
    @Autowired JdbcTemplate jdbc;
    @Autowired LectureProgressService service;
    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressSaveGuard guard;
    @MockitoSpyBean ProgressBuffer buffer;
    @MockitoSpyBean LectureProgressBulkRepository bulk;

    private Long userId;
    private Long courseId;
    private Long episodeId;

    @BeforeEach
    void setUp() {
        User author = userService.findByEmail("admin@bookify.com");
        userId = userService.findByEmail("user1@bookify.com").getId();

        Book book = new Book();
        book.setName("장애 테스트 책 " + System.nanoTime());
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);
        Course course = courseService.createCourse(author, "장애 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
        courseId = course.getId();
        CourseEpisode episode = episodeService.addEpisode(courseId, "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        episodeId = episode.getId();
        jdbc.update("update course_episode set duration_seconds = 600 where id = ?", episodeId);

        testOrders.orderAndPay(userId, book.getId(), 1);
        guard.invalidateAll();
        flusher.flush();
    }

    private Integer storedPosition() {
        List<Integer> found = jdbc.queryForList("select position_seconds from lecture_progress where user_id = ? and episode_id = ?",
                Integer.class, userId, episodeId);
        return found.isEmpty() ? null : found.get(0);
    }

    private void redisDown() {
        RedisConnectionFailureException down = new RedisConnectionFailureException("redis down (test)");
        Mockito.doThrow(down).when(buffer).put(anyLong(), anyLong(), anyLong(), anyInt(), any());
        Mockito.doThrow(down).when(buffer).get(anyLong(), anyLong());
    }

    @Test
    @DisplayName("Redis에 쓰지 못하면 저장은 실패하지 않고 DB에 바로 쓴다")
    void saveFallsBackToDatabase() {
        redisDown();

        service.save(userId, courseId, episodeId, 77, false);

        assertThat(storedPosition()).isEqualTo(77);
    }

    @Test
    @DisplayName("Redis를 읽지 못하면 이어보기는 DB 값으로 답한다")
    void findFallsBackToDatabase() {
        service.save(userId, courseId, episodeId, 50, true);   // 완료: DB에 바로 쓴다
        redisDown();

        assertThat(service.find(userId, courseId, episodeId)).isEqualTo(new ProgressView(50, true));
    }

    @Test
    @DisplayName("Redis가 돌아오면 다시 버퍼로 저장한다")
    void recoversAfterRedisReturns() {
        redisDown();
        service.save(userId, courseId, episodeId, 30, false);
        Mockito.reset(buffer);   // 스파이의 스텁을 지워 실제 동작으로 돌아간다

        service.save(userId, courseId, episodeId, 60, false);

        assertThat(storedPosition()).isEqualTo(30);                       // 두 번째는 아직 버퍼에만 있다
        assertThat(service.find(userId, courseId, episodeId).positionSeconds()).isEqualTo(60);
        flusher.flush();
        assertThat(storedPosition()).isEqualTo(60);
    }

    @Test
    @DisplayName("flush 중 DB 쓰기가 실패하면 값을 잃지 않고 버퍼에 되돌려, 다음 flush에 쓴다")
    void failedFlushRequeues() {
        service.save(userId, courseId, episodeId, 90, false);
        Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("db down (test)"))
                .when(bulk).upsertAll(any());

        assertThatThrownBy(() -> flusher.flush()).isInstanceOf(RuntimeException.class);
        assertThat(storedPosition()).isNull();
        assertThat(buffer.pendingCount()).isEqualTo(1);       // 되돌려졌다
        assertThat(service.find(userId, courseId, episodeId).positionSeconds()).isEqualTo(90);   // 읽기는 버퍼 값을 본다

        Mockito.reset(bulk);                                  // DB가 돌아왔다
        assertThat(flusher.flush()).isEqualTo(1);
        assertThat(storedPosition()).isEqualTo(90);
        assertThat(buffer.pendingCount()).isZero();
    }
}
