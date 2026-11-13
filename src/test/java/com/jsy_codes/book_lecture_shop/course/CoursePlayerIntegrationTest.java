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
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * 강의 재생 URL(/courses/{courseId}/play/{episodeId})이 올바른 에피소드를 찾는지 확인한다.
 * 강의 A(구매함)와 강의 B(구매하지 않음)를 각각 만들어 서로 섞이지 않는지 본다.
 */
class CoursePlayerIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired UserService userService;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired CourseService courseService;
    @Autowired CourseEpisodeService episodeService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired TestOrders testOrders;

    private CustomUserDetails buyer;
    private Course courseA;      // 구매한 강의
    private CourseEpisode episodeA;
    private Course courseB;      // 구매하지 않은 강의
    private CourseEpisode episodeB;
    private Long orderIdA;       // 강의 A를 열어준 주문

    @BeforeEach
    void setUp() {
        buyer = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        Book bookA = newBook(author, "플레이어 테스트 책 A");
        Book bookB = newBook(author, "플레이어 테스트 책 B");
        courseA = newCourse(author, bookA, "플레이어 테스트 강의 A");
        courseB = newCourse(author, bookB, "플레이어 테스트 강의 B");
        episodeA = episodeService.addEpisode(courseA.getId(), "A-1", 1, "https://www.youtube.com/watch?v=aaaaaaaaaaa");
        episodeB = episodeService.addEpisode(courseB.getId(), "B-1", 1, "https://www.youtube.com/watch?v=bbbbbbbbbbb");

        orderIdA = testOrders.orderAndPay(buyer.getUserId(), bookA.getId(), 1);   // 강의 A만 구매
    }

    private Book newBook(User author, String name) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        return itemRepository.save(book);
    }

    private Course newCourse(User author, Book book, String title) {
        Course course = courseService.createCourse(author, title, "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
        return course;
    }

    @Test
    @DisplayName("구매한 강의의 에피소드는 URL의 강의/에피소드 ID에 맞게 재생된다")
    void playsEpisodeOfPurchasedCourse() throws Exception {
        mockMvc.perform(get("/courses/{c}/play/{e}", courseA.getId(), episodeA.getId()).with(user(buyer)))
                .andExpect(status().isOk())
                .andExpect(view().name("course/course-player"))
                .andExpect(model().attribute("youtubeId", "aaaaaaaaaaa"));
    }

    @Test
    @DisplayName("재생 화면은 진도 API 주소와 CSRF 토큰을 담고 있어 플레이어가 위치를 저장할 수 있다")
    void playerPageCarriesProgressUrlAndCsrfToken() throws Exception {
        String progressUrl = "/courses/" + courseA.getId() + "/episodes/" + episodeA.getId() + "/progress";

        mockMvc.perform(get("/courses/{c}/play/{e}", courseA.getId(), episodeA.getId()).with(user(buyer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data-progress-url=\"" + progressUrl + "\"")))
                .andExpect(content().string(containsString("data-video-id=\"aaaaaaaaaaa\"")))
                .andExpect(content().string(containsString("name=\"_csrf_header\"")));
    }

    @Test
    @DisplayName("구매하지 않은 강의는 재생할 수 없다 (403 접근 거부)")
    void cannotPlayCourseNotPurchased() throws Exception {
        mockMvc.perform(get("/courses/{c}/play/{e}", courseB.getId(), episodeB.getId()).with(user(buyer)))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/alert.html"))
                .andExpect(model().attribute("errorMessage", "No access to this course"));
    }

    @Test
    @DisplayName("주문을 취소하면 그 강의는 더 이상 재생할 수 없다")
    void cannotPlayAfterOrderIsCancelled() throws Exception {
        orderService.cancelOrder(orderIdA, buyer.getUserId());

        mockMvc.perform(get("/courses/{c}/play/{e}", courseA.getId(), episodeA.getId()).with(user(buyer)))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/alert.html"))
                .andExpect(model().attribute("errorMessage", "No access to this course"));
    }

    @Test
    @DisplayName("구매한 강의 URL에 다른 강의의 에피소드 ID를 넣어도 그 에피소드는 재생되지 않고 404가 된다")
    void doesNotPlayEpisodeOfAnotherCourse() throws Exception {
        mockMvc.perform(get("/courses/{c}/play/{e}", courseA.getId(), episodeB.getId()).with(user(buyer)))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
    }
}
