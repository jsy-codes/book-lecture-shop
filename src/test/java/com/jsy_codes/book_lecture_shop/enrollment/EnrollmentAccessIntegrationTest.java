package com.jsy_codes.book_lecture_shop.enrollment;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.EnrollmentService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 접근 확인(EnrollmentService.hasAccess)이 수강권 상태와 만료를 정확히 반영하는지 확인한다. */
class EnrollmentAccessIntegrationTest extends IntegrationTestBase {

    @Autowired DataSource dataSource;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired TestOrders testOrders;
    @Autowired EnrollmentService enrollmentService;

    private User buyer;
    private User stranger;
    private Course course;
    private Long orderId;

    @BeforeEach
    void setUp() {
        buyer = userService.findByEmail("user1@bookify.com");
        stranger = userService.findByEmail("user2@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        Book book = new Book();
        book.setName("접근 확인 테스트 책");
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);

        course = courseService.createCourse(author, "접근 확인 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));

        orderId = testOrders.orderAndPay(buyer.getId(), book.getId(), 1);
    }

    private void setExpiresAt(LocalDateTime expiresAt) {
        new JdbcTemplate(dataSource).update(
                "UPDATE enrollment SET expires_at = ? WHERE user_id = ? AND course_id = ?",
                expiresAt, buyer.getId(), course.getId());
    }

    @Test
    @DisplayName("구매한 회원만 접근할 수 있다")
    void onlyBuyerHasAccess() {
        assertThat(enrollmentService.hasAccess(buyer.getId(), course.getId())).isTrue();
        assertThat(enrollmentService.hasAccess(stranger.getId(), course.getId())).isFalse();
    }

    @Test
    @DisplayName("주문을 취소하면 접근할 수 없다")
    void noAccessAfterCancel() {
        orderService.cancelOrder(orderId, buyer.getId());

        assertThat(enrollmentService.hasAccess(buyer.getId(), course.getId())).isFalse();
    }

    @Test
    @DisplayName("만료 시각이 지나면 상태가 ACTIVE여도 접근할 수 없고, 아직 남았으면 접근할 수 있다")
    void expiryIsRespected() {
        setExpiresAt(LocalDateTime.now().plusDays(1));
        assertThat(enrollmentService.hasAccess(buyer.getId(), course.getId())).isTrue();

        setExpiresAt(LocalDateTime.now().minusDays(1));
        assertThat(enrollmentService.hasAccess(buyer.getId(), course.getId())).isFalse();
    }
}
