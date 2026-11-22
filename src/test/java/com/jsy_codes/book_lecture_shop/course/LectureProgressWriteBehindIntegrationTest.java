package com.jsy_codes.book_lecture_shop.course;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService.ProgressView;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 진도 write-behind(ADR-0006): 위치는 Redis 버퍼에 모였다가 flush 때 DB로 내려가고, 완료는 DB에 바로 쓴다.
 * 스케줄러는 꺼 두고(IntegrationTestBase) flush()를 직접 불러 시점을 통제한다.
 * 테스트마다 새 강의와 에피소드(길이 600초)를 만들어 다른 테스트의 버퍼 값과 섞이지 않게 한다.
 */
class LectureProgressWriteBehindIntegrationTest extends IntegrationTestBase {

    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired TestOrders testOrders;
    @Autowired JdbcTemplate jdbc;
    @Autowired LectureProgressService service;
    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressBuffer buffer;

    private Long userId;
    private Long courseId;
    private Long episodeId;

    @BeforeEach
    void setUp() {
        User author = userService.findByEmail("admin@bookify.com");
        userId = userService.findByEmail("user1@bookify.com").getId();

        Book book = new Book();
        book.setName("버퍼 테스트 책 " + System.nanoTime());
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);
        Course course = courseService.createCourse(author, "버퍼 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
        courseId = course.getId();
        CourseEpisode episode = episodeService.addEpisode(courseId, "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        episodeId = episode.getId();
        jdbc.update("update course_episode set duration_seconds = 600 where id = ?", episodeId);

        testOrders.orderAndPay(userId, book.getId(), 1);   // 수강권
        flusher.flush();                                   // 다른 테스트가 남긴 버퍼 값을 먼저 비운다
    }

    private int rows() {
        return jdbc.queryForObject("select count(*) from lecture_progress where user_id = ? and episode_id = ?",
                Integer.class, userId, episodeId);
    }

    private Integer storedPosition() {
        List<Integer> found = jdbc.queryForList("select position_seconds from lecture_progress where user_id = ? and episode_id = ?",
                Integer.class, userId, episodeId);
        return found.isEmpty() ? null : found.get(0);
    }

    @Test
    @DisplayName("재생 위치는 flush 전까지 DB에 없고, 읽으면 버퍼의 최신 위치가 나온다")
    void positionStaysInBufferUntilFlush() {
        service.save(userId, courseId, episodeId, 120, false);

        assertThat(rows()).isZero();
        assertThat(service.find(userId, courseId, episodeId)).isEqualTo(new ProgressView(120, false));
        assertThat(buffer.pendingCount()).isPositive();
    }

    @Test
    @DisplayName("같은 시청자의 여러 번 저장은 최신 위치 한 건으로 합쳐져 한 번에 DB에 내려간다")
    void manySavesBecomeOneRow() {
        for (int position = 5; position <= 100; position += 5) {
            service.save(userId, courseId, episodeId, position, false);
        }

        int written = flusher.flush();

        assertThat(written).isEqualTo(1);
        assertThat(rows()).isEqualTo(1);
        assertThat(storedPosition()).isEqualTo(100);
        assertThat(buffer.pendingCount()).isZero();
    }

    @Test
    @DisplayName("flush 뒤에는 버퍼에 남은 키가 없고, 다시 flush해도 쓸 것이 없다")
    void flushDrainsTheBuffer() {
        service.save(userId, courseId, episodeId, 40, false);
        flusher.flush();

        assertThat(flusher.flush()).isZero();
        assertThat(service.find(userId, courseId, episodeId).positionSeconds()).isEqualTo(40);
    }

    @Test
    @DisplayName("완료는 flush를 기다리지 않고 DB에 바로 쓴다")
    void completionIsWrittenThroughImmediately() {
        service.save(userId, courseId, episodeId, 30, true);   // 플레이어가 끝을 알림

        assertThat(rows()).isEqualTo(1);
        assertThat(service.find(userId, courseId, episodeId).completed()).isTrue();
    }

    @Test
    @DisplayName("완료 전에 버퍼에 있던 오래된 위치가 나중에 flush되어도 완료 때의 위치와 완료는 유지된다")
    void staleBufferedPositionDoesNotUndoCompletion() {
        service.save(userId, courseId, episodeId, 100, false);   // 버퍼(더 오래됨)
        service.save(userId, courseId, episodeId, 590, false);   // 90% 이상: 완료, DB에 바로 씀(더 새로움)

        flusher.flush();                                         // 오래된 100이 내려가려 하지만 갱신 시각 비교로 무시된다

        assertThat(storedPosition()).isEqualTo(590);
        assertThat(service.find(userId, courseId, episodeId)).isEqualTo(new ProgressView(590, true));
    }

    @Test
    @DisplayName("완료 뒤 앞부분을 다시 보면 새 위치가 버퍼에 쌓이고, 읽으면 새 위치와 완료가 함께 보인다")
    void rewatchAfterCompletionShowsNewPositionAndCompleted() {
        service.save(userId, courseId, episodeId, 590, false);   // 완료
        service.save(userId, courseId, episodeId, 15, false);    // 처음부터 다시 봄(버퍼, 더 새로움)

        assertThat(service.find(userId, courseId, episodeId)).isEqualTo(new ProgressView(15, true));

        flusher.flush();
        assertThat(storedPosition()).isEqualTo(15);
        assertThat(service.find(userId, courseId, episodeId)).isEqualTo(new ProgressView(15, true));
    }

    @Test
    @DisplayName("지워진 회원의 진도가 버퍼에 섞여 있어도 나머지는 정상으로 내려가고 큐는 막히지 않는다")
    void orphanedEntryDoesNotBlockTheQueue() {
        service.save(userId, courseId, episodeId, 70, false);
        // 존재하지 않는 회원(외래 키 위반)의 진도를 버퍼에 직접 넣는다
        buffer.put(999_999_999L, courseId, episodeId, 10, java.time.LocalDateTime.now());

        int written = flusher.flush();

        assertThat(written).isEqualTo(1);
        assertThat(storedPosition()).isEqualTo(70);
        assertThat(buffer.pendingCount()).isZero();
    }
}
