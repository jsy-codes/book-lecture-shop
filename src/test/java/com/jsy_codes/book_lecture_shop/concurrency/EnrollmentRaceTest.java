package com.jsy_codes.book_lecture_shop.concurrency;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CourseService;
import com.jsy_codes.book_lecture_shop.service.ItemCourseService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 수강권 부여/회수의 동시성.
 * <p>
 * A. 같은 강의를 여는 서로 다른 주문들을 동시에 결제한다. 수강권은 (회원, 강의)당 한 행이라서
 *    "조회 후 삽입"이면 둘 다 "없다"고 보고 삽입해 유니크 제약 위반으로 결제 트랜잭션이 실패한다.
 * B. 같은 강의를 여는 서로 다른 주문들을 동시에 취소한다. 각 취소는 "다른 유효한 구매가 남았는가"를 확인하는데,
 *    서로의 취소가 아직 커밋되기 전이라 서로를 유효한 구매로 보면 아무도 회수하지 않아 수강권이 남는다.
 * C. 한 주문을 취소하는 동시에 같은 강의의 다른 주문을 결제한다. 어느 쪽이 먼저든 마지막에는 유효한 구매가 있으므로 수강권이 유효해야 한다.
 * 기본 test에서 제외되며 {@code ./gradlew concurrencyTest --tests "*EnrollmentRaceTest"}로 실행한다.
 */
@Tag("concurrency")
class EnrollmentRaceTest extends IntegrationTestBase {

    static final int ORDERS = 4;
    static final int ROUNDS = 5;

    @Autowired UserService userService;
    @Autowired CourseService courseService;
    @Autowired ItemCourseService itemCourseService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;
    @Autowired TestOrders testOrders;
    @Autowired JdbcTemplate jdbc;

    private User buyer;
    private User author;

    @BeforeEach
    void setUp() {
        buyer = userService.findByEmail("user1@bookify.com");
        author = userService.findByEmail("admin@bookify.com");
    }

    /** 라운드마다 새 강의와 책을 만든다. 수강권이 (회원, 강의)당 하나라서 라운드끼리 섞이지 않게 하기 위해서다. */
    private record Setup(Course course, List<Book> books) {
    }

    private Setup newCourseWithBooks(int bookCount) {
        List<Book> books = new ArrayList<>();
        for (int i = 0; i < bookCount; i++) {
            Book book = new Book();
            book.setName("경쟁 테스트 책 " + UUID.randomUUID());
            book.setPrice(10000);
            book.setStockQuantity(100);
            book.setAuthor(author);
            books.add(itemRepository.save(book));
        }
        Course course = courseService.createCourse(author, "경쟁 테스트 강의", "부제", "설명", CategoryType.SQLD);
        itemCourseService.assignBooksToCourse(course.getId(), books.stream().map(Book::getId).toList());
        return new Setup(course, books);
    }

    private Map<String, Integer> runTogether(List<Callable<Void>> tasks) throws Exception {
        Map<String, Integer> errors = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch go = new CountDownLatch(1);
        for (Callable<Void> task : tasks) {
            pool.submit(() -> {
                ready.countDown();
                try {
                    go.await();
                    task.call();
                } catch (Exception e) {
                    Throwable root = e;
                    while (root.getCause() != null) root = root.getCause();
                    errors.merge(e.getClass().getSimpleName() + " <- " + root.getClass().getSimpleName(), 1, Integer::sum);
                }
                return null;
            });
        }
        ready.await();
        go.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        return errors;
    }

    private int enrollmentRows(Course course) {
        return jdbc.queryForObject("select count(*) from enrollment where user_id = ? and course_id = ?",
                Integer.class, buyer.getId(), course.getId());
    }

    private String enrollmentStatus(Course course) {
        List<String> found = jdbc.queryForList("select status from enrollment where user_id = ? and course_id = ?",
                String.class, buyer.getId(), course.getId());
        return found.isEmpty() ? "NONE" : found.get(0);
    }

    private int countOrders(List<Long> orderIds, String status) {
        int n = 0;
        for (Long id : orderIds) {
            if (status.equals(jdbc.queryForObject("select status from orders where id = ?", String.class, id))) n++;
        }
        return n;
    }

    @Test
    @DisplayName("A. 같은 강의를 여는 주문들을 동시에 결제해도 오류 없이 수강권은 한 행만 생긴다")
    void concurrentPaymentsGrantOneEnrollment() throws Exception {
        Map<String, Integer> allErrors = new ConcurrentHashMap<>();
        List<String> report = new ArrayList<>();
        boolean allGood = true;

        for (int round = 1; round <= ROUNDS; round++) {
            Setup s = newCourseWithBooks(ORDERS);
            List<Long> orderIds = new ArrayList<>();
            for (Book book : s.books()) {
                orderIds.add(orderService.order(buyer.getId(), book.getId(), 1));   // 결제 대기 주문
            }

            List<Callable<Void>> tasks = new ArrayList<>();
            for (Long orderId : orderIds) {
                tasks.add(() -> {
                    paymentService.pay(buyer.getId(), orderId, UUID.randomUUID().toString());
                    return null;
                });
            }
            Map<String, Integer> errors = runTogether(tasks);
            errors.forEach((k, v) -> allErrors.merge(k, v, Integer::sum));

            int rows = enrollmentRows(s.course());
            String status = enrollmentStatus(s.course());
            int paid = countOrders(orderIds, "PAID");
            report.add("A 라운드 " + round + ": 수강권 행 " + rows + "개(" + status + "), 결제 완료 주문 " + paid + "/" + ORDERS
                    + ", 오류 " + errors);
            allGood &= rows == 1 && status.equals("ACTIVE") && paid == ORDERS && errors.isEmpty();
        }

        report.forEach(System.out::println);
        assertThat(allGood).as("A 시나리오 결과: %s", report).isTrue();
    }

    @Test
    @DisplayName("B. 같은 강의를 여는 주문들을 동시에 취소하면 마지막에는 수강권이 회수된다")
    void concurrentCancelsRevokeEnrollment() throws Exception {
        List<String> report = new ArrayList<>();
        boolean allGood = true;

        for (int round = 1; round <= ROUNDS; round++) {
            Setup s = newCourseWithBooks(ORDERS);
            List<Long> orderIds = new ArrayList<>();
            for (Book book : s.books()) {
                orderIds.add(testOrders.orderAndPay(buyer.getId(), book.getId(), 1));   // 순서대로 모두 결제 완료
            }
            assertThat(enrollmentStatus(s.course())).isEqualTo("ACTIVE");

            List<Callable<Void>> tasks = new ArrayList<>();
            for (Long orderId : orderIds) {
                tasks.add(() -> {
                    orderService.cancelOrder(orderId, buyer.getId());
                    return null;
                });
            }
            Map<String, Integer> errors = runTogether(tasks);

            String status = enrollmentStatus(s.course());
            int canceled = countOrders(orderIds, "CANCELED");
            report.add("B 라운드 " + round + ": 취소된 주문 " + canceled + "/" + ORDERS + ", 수강권 " + status
                    + " (기대 REVOKED), 오류 " + errors);
            allGood &= canceled == ORDERS && status.equals("REVOKED") && errors.isEmpty();
        }

        report.forEach(System.out::println);
        assertThat(allGood).as("B 시나리오 결과: %s", report).isTrue();
    }

    @Test
    @DisplayName("C. 한 주문을 취소하면서 같은 강의의 다른 주문을 결제하면 수강권은 유효하게 남는다")
    void cancelAndPaymentKeepEnrollmentActive() throws Exception {
        List<String> report = new ArrayList<>();
        boolean allGood = true;

        for (int round = 1; round <= ROUNDS; round++) {
            Setup s = newCourseWithBooks(2);
            Long paidOrder = testOrders.orderAndPay(buyer.getId(), s.books().get(0).getId(), 1);
            Long pendingOrder = orderService.order(buyer.getId(), s.books().get(1).getId(), 1);

            Map<String, Integer> errors = runTogether(List.of(
                    () -> {
                        orderService.cancelOrder(paidOrder, buyer.getId());
                        return null;
                    },
                    () -> {
                        paymentService.pay(buyer.getId(), pendingOrder, UUID.randomUUID().toString());
                        return null;
                    }));

            String status = enrollmentStatus(s.course());
            int paid = countOrders(List.of(pendingOrder), "PAID");
            report.add("C 라운드 " + round + ": 새 주문 결제 " + (paid == 1 ? "완료" : "안 됨") + ", 수강권 " + status
                    + " (기대 ACTIVE), 오류 " + errors);
            allGood &= paid == 1 && status.equals("ACTIVE") && errors.isEmpty();
        }

        report.forEach(System.out::println);
        assertThat(allGood).as("C 시나리오 결과: %s", report).isTrue();
    }
}
