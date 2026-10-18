package com.jsy_codes.book_lecture_shop.enrollment;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.Enrollment;
import com.jsy_codes.book_lecture_shop.domain.course.EnrollmentStatus;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.EnrollmentRepository;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 주문하면 수강권이 부여되고, 취소하면 회수되는 규칙을 확인한다. (ADR-0001)
 * 테스트마다 전용 책과 강의를 새로 만들어 다른 테스트의 데이터와 섞이지 않게 한다.
 */
class EnrollmentGrantRevokeIntegrationTest extends IntegrationTestBase {

    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired TestOrders testOrders;
    @Autowired EnrollmentRepository enrollmentRepository;

    private User buyer;
    private User author;

    @BeforeEach
    void setUp() {
        buyer = userService.findByEmail("user1@bookify.com");
        author = userService.findByEmail("admin@bookify.com");
    }

    private Book newBook(String name) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        return itemRepository.save(book);
    }

    private Course newCourseLinkedTo(Book... books) {
        Course course = courseService.createCourse(author, "수강권 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(books).stream().map(Book::getId).toList());
        return course;
    }

    private Enrollment enrollmentOf(Course course) {
        return enrollmentRepository.findByUserIdAndCourseId(buyer.getId(), course.getId()).orElseThrow();
    }

    @Test
    @DisplayName("강의가 연결된 책을 주문하면 수강권이 부여된다")
    void orderGrantsEnrollment() {
        Book book = newBook("부여 테스트 책");
        Course course = newCourseLinkedTo(book);

        testOrders.orderAndPay(buyer.getId(), book.getId(), 1);

        assertThat(enrollmentOf(course).getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
    }

    @Test
    @DisplayName("강의가 연결되지 않은 책을 주문해도 수강권은 생기지 않는다")
    void orderWithoutLinkedCourseGrantsNothing() {
        Book book = newBook("강의 없는 책");
        Course unrelatedCourse = newCourseLinkedTo(newBook("다른 책"));

        testOrders.orderAndPay(buyer.getId(), book.getId(), 1);

        assertThat(enrollmentRepository.findByUserIdAndCourseId(buyer.getId(), unrelatedCourse.getId())).isEmpty();
    }

    @Test
    @DisplayName("주문을 취소하면 수강권이 회수된다")
    void cancelRevokesEnrollment() {
        Book book = newBook("회수 테스트 책");
        Course course = newCourseLinkedTo(book);
        Long orderId = testOrders.orderAndPay(buyer.getId(), book.getId(), 1);

        orderService.cancelOrder(orderId, buyer.getId());

        Enrollment enrollment = enrollmentOf(course);
        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.REVOKED);
        assertThat(enrollment.getRevokedAt()).isNotNull();
    }

    @Test
    @DisplayName("같은 강의를 여는 다른 유효한 주문이 남아 있으면 취소해도 수강권이 유지된다")
    void cancelKeepsEnrollmentWhileAnotherValidPurchaseRemains() {
        Book bookA = newBook("책 A");
        Book bookB = newBook("책 B");
        Course course = newCourseLinkedTo(bookA, bookB);   // 두 책 모두 같은 강의를 연다
        Long orderA = testOrders.orderAndPay(buyer.getId(), bookA.getId(), 1);
        Long orderB = testOrders.orderAndPay(buyer.getId(), bookB.getId(), 1);

        // 두 번째 주문에서 수강권을 또 만들었다면 유니크 제약(user_id, course_id) 위반으로 위 order()가 이미 실패했을 것이다
        orderService.cancelOrder(orderA, buyer.getId());
        assertThat(enrollmentOf(course).getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);

        orderService.cancelOrder(orderB, buyer.getId());
        assertThat(enrollmentOf(course).getStatus()).isEqualTo(EnrollmentStatus.REVOKED);
    }

    @Test
    @DisplayName("취소해서 회수된 뒤 다시 구매하면 수강권이 되살아나고 행은 하나로 유지된다")
    void repurchaseReactivatesEnrollment() {
        Book book = newBook("재구매 테스트 책");
        Course course = newCourseLinkedTo(book);
        Long firstOrder = testOrders.orderAndPay(buyer.getId(), book.getId(), 1);
        orderService.cancelOrder(firstOrder, buyer.getId());
        assertThat(enrollmentOf(course).getStatus()).isEqualTo(EnrollmentStatus.REVOKED);

        testOrders.orderAndPay(buyer.getId(), book.getId(), 1);

        Enrollment enrollment = enrollmentOf(course);
        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
        assertThat(enrollment.getRevokedAt()).isNull();
    }
}
