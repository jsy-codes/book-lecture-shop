package com.jsy_codes.book_lecture_shop.security;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseStatus;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 강의 관리(/author/courses/**)의 객체 단위 권한(IDOR 방어).
 * URL 규칙은 ADMIN, AUTHOR 모두 통과시키므로, 남의 강의와 남의 도서를 막는 것은 서비스의 소유자 검사다.
 * 시드 계정: admin@bookify.com(강의 주인 역할, ADMIN), user1@bookify.com(다른 작성자 역할, AUTHOR)
 */
class AuthorCourseOwnershipIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired CourseService courseService;
    @Autowired ItemRepository itemRepository;
    @Autowired JdbcTemplate jdbc;

    private CustomUserDetails owner;
    private CustomUserDetails otherAuthor;
    private Course course;

    @BeforeEach
    void setUp() {
        owner = login("admin@bookify.com");
        otherAuthor = login("user1@bookify.com");
        course = courseService.createCourse(owner.getUser(), "소유자 검사 강의 " + UUID.randomUUID(),
                "부제", "설명", CategoryType.SQLD);
    }

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private Book saveBook(User author) {
        Book book = new Book();
        book.setName("소유자 검사 도서 " + UUID.randomUUID());
        book.setPrice(10000);
        book.setStockQuantity(10);
        book.setAuthor(author);
        return itemRepository.save(book);
    }

    private int episodeCount(Long courseId) {
        return jdbc.queryForObject("select count(*) from course_episode where course_id = ?", Integer.class, courseId);
    }

    private int courseCountByTitle(String title) {
        return jdbc.queryForObject("select count(*) from course where title = ?", Integer.class, title);
    }

    @Test
    @DisplayName("다른 작성자는 남의 강의 관리 화면을 열 수 없다(403). 주인은 열 수 있다")
    void cannotOpenOthersCourse() throws Exception {
        mockMvc.perform(get("/author/courses/{id}", course.getId()).with(user(otherAuthor)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/author/courses/{id}", course.getId()).with(user(owner)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("다른 작성자가 남의 강의에 회차를 추가하면 403이고 회차가 생기지 않는다. 주인은 추가된다")
    void cannotAddEpisodeToOthersCourse() throws Exception {
        mockMvc.perform(post("/author/courses/{id}/episodes", course.getId())
                        .with(user(otherAuthor)).with(csrf())
                        .param("title", "끼워넣은 회차")
                        .param("order", "1")
                        .param("youtubeUrl", "https://www.youtube.com/watch?v=aaaaaaaaaaa"))
                .andExpect(status().isForbidden());
        assertThat(episodeCount(course.getId())).isZero();

        mockMvc.perform(post("/author/courses/{id}/episodes", course.getId())
                        .with(user(owner)).with(csrf())
                        .param("title", "1강")
                        .param("order", "1")
                        .param("youtubeUrl", "https://www.youtube.com/watch?v=aaaaaaaaaaa"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/author/courses/" + course.getId()));
        assertThat(episodeCount(course.getId())).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 작성자가 남의 강의를 공개하면 403이고 DRAFT 그대로다. 주인은 공개된다")
    void cannotPublishOthersCourse() throws Exception {
        mockMvc.perform(post("/author/courses/{id}/publish", course.getId())
                        .with(user(otherAuthor)).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(courseService.getCourse(course.getId()).getStatus()).isEqualTo(CourseStatus.DRAFT);

        mockMvc.perform(post("/author/courses/{id}/publish", course.getId())
                        .with(user(owner)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        assertThat(courseService.getCourse(course.getId()).getStatus()).isEqualTo(CourseStatus.PUBLISHED);
    }

    @Test
    @DisplayName("강의를 만들 때 남의 도서를 연결하면 403이고, 강의도 연결도 남지 않는다")
    void cannotLinkOthersBookOnCreate() throws Exception {
        Book ownBook = saveBook(otherAuthor.getUser());
        Book othersBook = saveBook(owner.getUser());
        String title = "남의 도서 연결 시도 " + UUID.randomUUID();

        mockMvc.perform(post("/author/courses/new")
                        .with(user(otherAuthor)).with(csrf())
                        .param("title", title)
                        .param("category", CategoryType.SQLD.name())
                        .param("bookIds", ownBook.getId().toString(), othersBook.getId().toString()))
                .andExpect(status().isForbidden());

        assertThat(courseCountByTitle(title)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from item_course where item_item_id = ?",
                Integer.class, othersBook.getId())).isZero();
    }

    @Test
    @DisplayName("본인 도서만 고르면 강의가 만들어지고 도서가 순서대로 연결된다")
    void canLinkOwnBooksOnCreate() throws Exception {
        Book first = saveBook(otherAuthor.getUser());
        Book second = saveBook(otherAuthor.getUser());
        String title = "본인 도서 연결 " + UUID.randomUUID();

        mockMvc.perform(post("/author/courses/new")
                        .with(user(otherAuthor)).with(csrf())
                        .param("title", title)
                        .param("category", CategoryType.SQLD.name())
                        .param("bookIds", first.getId().toString(), second.getId().toString()))
                .andExpect(status().is3xxRedirection());

        Long courseId = jdbc.queryForObject("select id from course where title = ?", Long.class, title);
        Long authorId = jdbc.queryForObject("select author_user_id from course where id = ?", Long.class, courseId);
        List<Long> linked = jdbc.queryForList(
                "select item_item_id from item_course where course_id = ? order by display_order", Long.class, courseId);
        assertThat(authorId).isEqualTo(otherAuthor.getUserId());
        assertThat(linked).containsExactly(first.getId(), second.getId());
    }

    @Test
    @DisplayName("도서를 고르지 않아도 강의는 만들어진다 (bookIds 없음)")
    void canCreateWithoutBooks() throws Exception {
        String title = "도서 없는 강의 " + UUID.randomUUID();

        mockMvc.perform(post("/author/courses/new")
                        .with(user(otherAuthor)).with(csrf())
                        .param("title", title)
                        .param("category", CategoryType.SQLD.name()))
                .andExpect(status().is3xxRedirection());

        assertThat(courseCountByTitle(title)).isEqualTo(1);
    }
}
