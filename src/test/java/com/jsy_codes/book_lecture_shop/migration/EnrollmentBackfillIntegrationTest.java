package com.jsy_codes.book_lecture_shop.migration;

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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * V3 백필 SQL이 의도대로 동작하는지 확인한다.
 * Flyway는 테스트 DB가 비어 있을 때 V3를 실행하므로 이관 로직이 검증되지 않는다.
 * 그래서 같은 SQL 파일을 데이터를 만든 뒤 직접 다시 실행해서 확인한다.
 */
class EnrollmentBackfillIntegrationTest extends IntegrationTestBase {

    @Autowired DataSource dataSource;
    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired EnrollmentRepository enrollmentRepository;

    private void runBackfillSql() throws Exception {
        try (Connection connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V3__backfill_enrollment.sql"));
        }
    }

    @Test
    @DisplayName("유효한 주문은 수강권으로 이관되고, 취소된 주문은 이관되지 않으며, 다시 실행해도 중복되지 않는다")
    void backfillCreatesEnrollmentsOnlyForValidOrdersAndIsIdempotent() throws Exception {
        // given: 이 테스트 전용 책과 강의를 만들어 다른 테스트의 데이터와 섞이지 않게 한다
        User buyer = userService.findByEmail("user1@bookify.com");
        User canceller = userService.findByEmail("user2@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        Book book = new Book();
        book.setName("백필 테스트용 책");
        book.setPrice(10000);
        book.setStockQuantity(10);
        book.setAuthor(author);
        itemRepository.save(book);

        Course course = courseService.createCourse(author, "백필 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));

        orderService.order(buyer.getId(), book.getId(), 1);
        Long cancelledOrderId = orderService.order(canceller.getId(), book.getId(), 1);
        orderService.cancelOrder(cancelledOrderId, canceller.getId());

        // 이 강의의 수강권이 없는 상태에서 시작한다 (이후 주문 시 수강권을 자동 부여하는 로직이 생겨도 테스트가 유효하도록)
        new JdbcTemplate(dataSource).update("DELETE FROM enrollment WHERE course_id = ?", course.getId());

        // when
        runBackfillSql();

        // then: 유효한 주문자만 ACTIVE 수강권을 가진다
        Enrollment enrollment = enrollmentRepository.findByUserIdAndCourseId(buyer.getId(), course.getId()).orElseThrow();
        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
        assertThat(enrollmentRepository.findByUserIdAndCourseId(canceller.getId(), course.getId())).isEmpty();

        // when: 다시 실행해도
        long countAfterFirstRun = enrollmentRepository.count();
        runBackfillSql();

        // then: 결과가 같다 (멱등)
        assertThat(enrollmentRepository.count()).isEqualTo(countAfterFirstRun);
    }
}
