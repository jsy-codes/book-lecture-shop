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
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.ProgressSaveGuard;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 진도 저장 경로의 접근 확인 캐시(ADR-0006, ProgressSaveGuard). 유효 시간은 3초로 줄여서 만료까지 기다릴 수 있게 한다.
 * 이 클래스는 별도 Spring 컨텍스트(=새 컨테이너)로 뜬다.
 */
@TestPropertySource(properties = "app.progress.guard-cache.ttl=PT3S")
class LectureProgressGuardCacheIntegrationTest extends IntegrationTestBase {

    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired TestOrders testOrders;
    @Autowired OrderService orderService;
    @Autowired JdbcTemplate jdbc;
    @Autowired LectureProgressService service;
    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressSaveGuard guard;
    @Autowired EntityManagerFactory emf;

    private Long userId;
    private Long courseId;
    private Long episodeId;
    private Long bookId;

    @BeforeEach
    void setUp() {
        User author = userService.findByEmail("admin@bookify.com");
        userId = userService.findByEmail("user1@bookify.com").getId();

        Book book = new Book();
        book.setName("가드 캐시 책 " + System.nanoTime());
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);
        bookId = book.getId();
        Course course = courseService.createCourse(author, "가드 캐시 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(bookId));
        courseId = course.getId();
        CourseEpisode episode = episodeService.addEpisode(courseId, "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        episodeId = episode.getId();
        jdbc.update("update course_episode set duration_seconds = 600 where id = ?", episodeId);

        guard.invalidateAll();
        flusher.flush();
    }

    @Test
    @DisplayName("거부는 캐시하지 않는다: 수강권이 없다가 방금 산 회원은 바로 저장할 수 있다")
    void deniedIsNotCached() {
        assertThatThrownBy(() -> service.save(userId, courseId, episodeId, 10, false))
                .isInstanceOf(AccessDeniedException.class);

        testOrders.orderAndPay(userId, bookId, 1);

        service.save(userId, courseId, episodeId, 10, false);   // 예외 없이 통과해야 한다
        assertThat(service.find(userId, courseId, episodeId).positionSeconds()).isEqualTo(10);
    }

    @Test
    @DisplayName("수강권이 회수돼도 유효 시간 안에는 저장이 통과하고, 만료되면 막힌다")
    void revokedSaveIsEventuallyDenied() throws Exception {
        Long orderId = testOrders.orderAndPay(userId, bookId, 1);
        service.save(userId, courseId, episodeId, 10, false);   // 캐시를 채운다

        orderService.cancelOrder(orderId);

        service.save(userId, courseId, episodeId, 20, false);   // 아직 캐시 안: 통과 (알려진 트레이드오프)

        long deadline = System.currentTimeMillis() + 10_000;
        boolean denied = false;
        while (System.currentTimeMillis() < deadline && !denied) {
            try {
                service.save(userId, courseId, episodeId, 30, false);
                Thread.sleep(300);
            } catch (AccessDeniedException e) {
                denied = true;
            }
        }
        assertThat(denied).as("TTL(3초) 이후에는 저장이 거부돼야 한다").isTrue();
    }

    @Test
    @DisplayName("읽기는 캐시를 쓰지 않는다: 수강권이 회수되면 저장이 캐시돼 있어도 바로 거부된다")
    void findIsStrict() {
        Long orderId = testOrders.orderAndPay(userId, bookId, 1);
        service.save(userId, courseId, episodeId, 10, false);   // 캐시를 채운다

        orderService.cancelOrder(orderId);

        assertThatThrownBy(() -> service.find(userId, courseId, episodeId))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("캐시가 찬 뒤의 저장은 DB 문을 하나도 보내지 않는다")
    void cachedSaveSendsNoStatements() {
        testOrders.orderAndPay(userId, bookId, 1);
        service.save(userId, courseId, episodeId, 10, false);   // 캐시를 채운다

        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        service.save(userId, courseId, episodeId, 15, false);
        service.save(userId, courseId, episodeId, 20, false);

        assertThat(stats.getPrepareStatementCount()).isZero();
    }
}
