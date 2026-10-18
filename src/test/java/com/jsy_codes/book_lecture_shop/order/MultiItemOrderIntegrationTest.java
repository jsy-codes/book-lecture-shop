package com.jsy_codes.book_lecture_shop.order;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.NotEnoughStockException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.EnrollmentService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.OrderLine;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 여러 상품을 한 번에 주문하는 흐름 (합계, 재고, 수강권, 원자성, 입력 검증) */
class MultiItemOrderIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired OrderService orderService;
    @Autowired TestOrders testOrders;
    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired CourseService courseService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired EnrollmentService enrollmentService;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired DataSource dataSource;

    private JdbcTemplate jdbc;
    private User buyer;
    private User author;
    private Book bookA;   // 10000원, 재고 10
    private Book bookB;   // 5000원, 재고 10
    private Course courseA;
    private Course courseB;

    @BeforeEach
    void setUp() {
        jdbc = new JdbcTemplate(dataSource);
        buyer = userService.findByEmail("user1@bookify.com");
        author = userService.findByEmail("admin@bookify.com");
        bookA = newBook("다중주문 책 A", 10000, 10);
        bookB = newBook("다중주문 책 B", 5000, 10);
        courseA = newCourse(bookA, "다중주문 강의 A");
        courseB = newCourse(bookB, "다중주문 강의 B");
    }

    private Book newBook(String name, int price, int stock) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(price);
        book.setStockQuantity(stock);
        book.setAuthor(author);
        return itemRepository.save(book);
    }

    private Course newCourse(Book book, String title) {
        Course course = courseService.createCourse(author, title, "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), List.of(book.getId()));
        return course;
    }

    private int stockOf(Book book) {
        return itemRepository.findById(book.getId()).orElseThrow().getStockQuantity();
    }

    private int orderCountOf(User user) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE user_user_id = ?", Integer.class, user.getId());
    }

    @Test
    @DisplayName("두 상품을 한 번에 주문하면 주문 하나에 항목 두 개가 담기고 합계/재고/수강권이 모두 반영된다")
    void ordersTwoItemsInOneOrder() {
        int ordersBefore = orderCountOf(buyer);

        Long orderId = testOrders.orderAndPay(buyer.getId(),
                List.of(new OrderLine(bookA.getId(), 2), new OrderLine(bookB.getId(), 3)));

        assertThat(orderCountOf(buyer)).isEqualTo(ordersBefore + 1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item WHERE order_id = ?", Integer.class, orderId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT total_price FROM orders WHERE id = ?", Integer.class, orderId))
                .isEqualTo(2 * 10000 + 3 * 5000);
        assertThat(stockOf(bookA)).isEqualTo(8);
        assertThat(stockOf(bookB)).isEqualTo(7);
        assertThat(enrollmentService.hasAccess(buyer.getId(), courseA.getId())).isTrue();
        assertThat(enrollmentService.hasAccess(buyer.getId(), courseB.getId())).isTrue();
    }

    @Test
    @DisplayName("같은 상품을 여러 줄로 보내면 수량을 합쳐 한 항목으로 주문한다")
    void mergesDuplicateItems() {
        Long orderId = testOrders.orderAndPay(buyer.getId(),
                List.of(new OrderLine(bookA.getId(), 2), new OrderLine(bookA.getId(), 3)));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_item WHERE order_id = ?", Integer.class, orderId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count FROM order_item WHERE order_id = ?", Integer.class, orderId)).isEqualTo(5);
        assertThat(stockOf(bookA)).isEqualTo(5);
    }

    @Test
    @DisplayName("한 상품의 재고가 부족하면 주문 전체가 취소되고 앞서 차감한 재고도 원래대로다")
    void failsAtomicallyWhenOneItemIsOutOfStock() {
        int ordersBefore = orderCountOf(buyer);

        assertThatThrownBy(() -> orderService.order(buyer.getId(),
                List.of(new OrderLine(bookA.getId(), 2), new OrderLine(bookB.getId(), 11))))   // B는 재고 10
                .isInstanceOf(NotEnoughStockException.class);

        assertThat(orderCountOf(buyer)).isEqualTo(ordersBefore);
        assertThat(stockOf(bookA)).isEqualTo(10);
        assertThat(stockOf(bookB)).isEqualTo(10);
        assertThat(enrollmentService.hasAccess(buyer.getId(), courseA.getId())).isFalse();
    }

    @Test
    @DisplayName("없는 상품이 섞여 있으면 404 예외이고 다른 상품의 재고도 그대로다")
    void failsWhenAnItemDoesNotExist() {
        assertThatThrownBy(() -> orderService.order(buyer.getId(),
                List.of(new OrderLine(bookA.getId(), 2), new OrderLine(999_999_999L, 1))))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(stockOf(bookA)).isEqualTo(10);
    }

    @Test
    @DisplayName("빈 주문과 0 이하 수량은 거부한다")
    void rejectsInvalidRequests() {
        assertThatThrownBy(() -> orderService.order(buyer.getId(), List.of()))
                .isInstanceOf(InvalidOrderRequestException.class);
        assertThatThrownBy(() -> orderService.order(buyer.getId(), List.of(new OrderLine(bookA.getId(), 0))))
                .isInstanceOf(InvalidOrderRequestException.class);
        assertThatThrownBy(() -> orderService.order(buyer.getId(), List.of(new OrderLine(bookA.getId(), -1))))
                .isInstanceOf(InvalidOrderRequestException.class);

        assertThat(stockOf(bookA)).isEqualTo(10);
    }

    @Test
    @DisplayName("POST /order에 상품/수량을 여러 번 보내면 여러 상품 주문이 되고, 개수가 맞지 않으면 400이다")
    void controllerAcceptsMultipleLines() throws Exception {
        CustomUserDetails login = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");

        mockMvc.perform(post("/orders").with(user(login)).with(csrf())
                        .param("itemId", String.valueOf(bookA.getId()), String.valueOf(bookB.getId()))
                        .param("count", "1", "2"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders"));
        assertThat(stockOf(bookA)).isEqualTo(9);
        assertThat(stockOf(bookB)).isEqualTo(8);

        mockMvc.perform(post("/orders").with(user(login)).with(csrf())
                        .param("itemId", String.valueOf(bookA.getId()), String.valueOf(bookB.getId()))
                        .param("count", "1"))
                .andExpect(status().isBadRequest());
        assertThat(stockOf(bookA)).isEqualTo(9);
    }
}
