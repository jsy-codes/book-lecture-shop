package com.jsy_codes.book_lecture_shop.course;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.CourseEpisodeService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 수강 진도 API(/courses/{c}/episodes/{e}/progress)의 저장, 이어보기, 완료 규칙, 권한을 확인한다.
 * 테스트마다 새 강의와 에피소드를 만들어 서로 섞이지 않게 한다. 에피소드 길이는 600초다.
 */
class LectureProgressIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired UserService userService;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired TestOrders testOrders;
    @Autowired JdbcTemplate jdbc;
    @Autowired LectureProgressFlusher flusher;

    private CustomUserDetails buyer;
    private Course course;            // 구매한 강의
    private CourseEpisode episode;    // 길이 600초
    private CourseEpisode noLength;   // 길이를 모르는 에피소드
    private Course otherCourse;       // 구매하지 않은 강의
    private CourseEpisode otherEpisode;

    @BeforeEach
    void setUp() {
        buyer = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        Book book = newBook(author, "진도 테스트 책 " + System.nanoTime());
        course = newCourse(author, book);
        episode = episodeService.addEpisode(course.getId(), "1강", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        noLength = episodeService.addEpisode(course.getId(), "2강", 2, "https://www.youtube.com/watch?v=bbbbbbbbbbb");
        jdbc.update("update course_episode set duration_seconds = 600 where id = ?", episode.getId());

        otherCourse = newCourse(author, newBook(author, "진도 테스트 다른 책 " + System.nanoTime()));
        otherEpisode = episodeService.addEpisode(otherCourse.getId(), "다른 1강", 1, "https://www.youtube.com/watch?v=ccccccccccc");

        testOrders.orderAndPay(buyer.getUserId(), book.getId(), 1);   // 구매한 강의만 수강권이 생긴다
    }

    private Book newBook(User author, String name) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        return itemRepository.save(book);
    }

    private Course newCourse(User author, Book book) {
        Course c = courseService.createCourse(author, "진도 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(c.getId(), List.of(book.getId()));
        return c;
    }

    private ResultActions save(Course c, CourseEpisode e, int position, boolean ended) throws Exception {
        return mockMvc.perform(put("/courses/{c}/episodes/{e}/progress", c.getId(), e.getId())
                .with(user(buyer)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"positionSeconds\":" + position + ",\"ended\":" + ended + "}"));
    }

    private ResultActions read(Course c, CourseEpisode e) throws Exception {
        return mockMvc.perform(get("/courses/{c}/episodes/{e}/progress", c.getId(), e.getId()).with(user(buyer)));
    }

    private int rows(CourseEpisode e) {
        return jdbc.queryForObject("select count(*) from lecture_progress where user_id = ? and episode_id = ?",
                Integer.class, buyer.getUserId(), e.getId());
    }

    @Test
    @DisplayName("기록이 없으면 처음부터(0초, 미완료)다")
    void startsFromZero() throws Exception {
        read(course, episode)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.positionSeconds").value(0))
                .andExpect(jsonPath("$.completed").value(false));
    }

    @Test
    @DisplayName("저장한 위치를 다시 읽을 수 있고, 위치는 마지막 값으로 덮어쓰며 행은 하나다")
    void savesLastPositionInOneRow() throws Exception {
        save(course, episode, 300, false).andExpect(status().isNoContent());
        save(course, episode, 50, false).andExpect(status().isNoContent());   // 되감기도 마지막 위치다

        read(course, episode)
                .andExpect(jsonPath("$.positionSeconds").value(50))
                .andExpect(jsonPath("$.completed").value(false));
        flusher.flush();   // 위치는 버퍼에 모였다가 flush 때 DB로 내려간다
        assertThat(rows(episode)).isEqualTo(1);
    }

    @Test
    @DisplayName("길이의 90% 이상 보면 완료이고, 완료된 뒤 앞부분으로 돌아가도 완료는 유지된다")
    void completesAtNinetyPercentAndStaysCompleted() throws Exception {
        save(course, episode, 539, false);
        read(course, episode).andExpect(jsonPath("$.completed").value(false));

        save(course, episode, 540, false);
        read(course, episode).andExpect(jsonPath("$.completed").value(true));

        save(course, episode, 10, false);
        read(course, episode)
                .andExpect(jsonPath("$.positionSeconds").value(10))
                .andExpect(jsonPath("$.completed").value(true));
    }

    @Test
    @DisplayName("플레이어가 끝을 알리면 길이를 몰라도 완료다")
    void endedCompletesEvenWithoutDuration() throws Exception {
        save(course, noLength, 30, false);
        read(course, noLength).andExpect(jsonPath("$.completed").value(false));

        save(course, noLength, 30, true);
        read(course, noLength).andExpect(jsonPath("$.completed").value(true));
    }

    @Test
    @DisplayName("에피소드 길이를 넘는 위치는 길이로 잘린다")
    void clampsPositionToDuration() throws Exception {
        save(course, episode, 99_999, false).andExpect(status().isNoContent());

        read(course, episode)
                .andExpect(jsonPath("$.positionSeconds").value(600))
                .andExpect(jsonPath("$.completed").value(true));
    }

    @Test
    @DisplayName("음수 위치는 400이고 저장되지 않는다")
    void rejectsNegativePosition() throws Exception {
        save(course, episode, -1, false).andExpect(status().isBadRequest());

        assertThat(rows(episode)).isZero();
    }

    @Test
    @DisplayName("수강권이 없는 강의는 저장도 조회도 403이고 아무것도 저장되지 않는다")
    void noEnrollmentIsForbidden() throws Exception {
        save(otherCourse, otherEpisode, 100, false).andExpect(status().isForbidden());
        read(otherCourse, otherEpisode).andExpect(status().isForbidden());

        assertThat(rows(otherEpisode)).isZero();
    }

    @Test
    @DisplayName("강의에 속하지 않은 에피소드 ID는 404다")
    void episodeOfAnotherCourseIsNotFound() throws Exception {
        save(course, otherEpisode, 100, false).andExpect(status().isNotFound());

        assertThat(rows(otherEpisode)).isZero();
    }
}
