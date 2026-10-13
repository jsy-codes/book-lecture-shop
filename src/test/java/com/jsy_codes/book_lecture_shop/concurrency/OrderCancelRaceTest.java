package com.jsy_codes.book_lecture_shop.concurrency;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 3 후속: 주문 취소의 동시성.
 * <p>
 * A. 같은 주문을 동시에 여러 번 취소한다 (더블클릭, 재전송). 정확히 1번만 성공하고 나머지는 "이미 취소됨(409)"이어야 하며
 *    재고는 한 번만 복구되어야 한다.
 * B. 같은 상품을 산 서로 다른 주문들을 동시에 취소한다. 모두 성공하고 재고는 복구량의 합만큼 늘어야 한다.
 * 기본 test에서 제외되며 {@code ./gradlew concurrencyTest --tests "*OrderCancelRaceTest"}로 실행한다.
 */
@Tag("concurrency")
class OrderCancelRaceTest extends IntegrationTestBase {

    static final int INITIAL_STOCK = 10;
    static final int THREADS = 8;
    static final int ROUNDS = 5;

    @Autowired OrderService orderService;
    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired DataSource dataSource;

    record Result(String scenario, int round, int success, int alreadyCanceled, Map<String, Integer> otherErrors,
                  int expectedStock, int finalStock, String orderStatuses, long millis) {
        boolean stockWrong() {
            return finalStock != expectedStock;
        }
    }

    @Test
    @DisplayName("취소 동시성: 같은 주문 중복 취소는 한 번만 성공하고 재고는 한 번만 복구된다 / 다른 주문들의 동시 취소는 모두 반영된다")
    void concurrentCancelsKeepStockConsistent() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        User buyer = userService.findByEmail("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        List<Result> results = new ArrayList<>();
        for (int r = 1; r <= ROUNDS; r++) {
            results.add(sameOrderTwice(r, jdbc, buyer.getId(), author));
        }
        for (int r = 1; r <= ROUNDS; r++) {
            results.add(differentOrders(r, jdbc, buyer.getId(), author));
        }

        String report = report(results);
        System.out.println(report);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build", "concurrency-report-cancel.txt"), report, StandardCharsets.UTF_8);

        List<String> violations = new ArrayList<>();
        for (Result x : results) {
            String where = x.scenario() + " 라운드 " + x.round() + ": ";
            if (x.stockWrong()) {
                violations.add(where + "재고 " + x.finalStock() + " != 기대 " + x.expectedStock());
            }
            if (!x.otherErrors().isEmpty()) {
                violations.add(where + "예상 밖 오류 " + x.otherErrors());
            }
            if (x.scenario().startsWith("A") && x.success() != 1) {
                violations.add(where + "같은 주문 취소 성공이 " + x.success() + "번 (기대 1번)");
            }
            if (x.scenario().startsWith("B") && x.success() != THREADS) {
                violations.add(where + "취소 성공 " + x.success() + "건 (기대 " + THREADS + "건)");
            }
        }
        assertThat(violations).as(report).isEmpty();
    }

    /** A: 3권 산 주문 하나를 THREADS개가 동시에 취소 */
    private Result sameOrderTwice(int round, JdbcTemplate jdbc, Long buyerId, User author) throws Exception {
        Long itemId = newBook(author, "취소 경쟁 A " + round);
        Long orderId = orderService.order(buyerId, itemId, 3);   // 재고 10 -> 7
        return race("A 같은 주문", round, jdbc, itemId, INITIAL_STOCK, List.of(orderId), THREADS, buyerId);
    }

    /** B: 1권씩 산 서로 다른 주문 THREADS개를 동시에 취소 */
    private Result differentOrders(int round, JdbcTemplate jdbc, Long buyerId, User author) throws Exception {
        Long itemId = newBook(author, "취소 경쟁 B " + round);
        List<Long> orderIds = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            orderIds.add(orderService.order(buyerId, itemId, 1));   // 재고 10 -> 2
        }
        return race("B 다른 주문", round, jdbc, itemId, INITIAL_STOCK, orderIds, orderIds.size(), buyerId);
    }

    private Long newBook(User author, String name) {
        Book book = new Book();
        book.setName(name + " " + System.nanoTime());
        book.setPrice(10000);
        book.setStockQuantity(INITIAL_STOCK);
        book.setAuthor(author);
        itemRepository.save(book);
        return book.getId();
    }

    /** orderIds를 threads개 스레드가 라운드로빈으로 나눠 동시에 취소한다. */
    private Result race(String scenario, int round, JdbcTemplate jdbc, Long itemId, int expectedStock,
                        List<Long> orderIds, int threads, Long buyerId) throws Exception {
        AtomicInteger success = new AtomicInteger();
        AtomicInteger alreadyCanceled = new AtomicInteger();
        Map<String, Integer> otherErrors = new ConcurrentHashMap<>();

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int i = 0; i < threads; i++) {
            Long orderId = orderIds.get(i % orderIds.size());
            pool.execute(() -> {
                ready.countDown();
                try {
                    start.await();
                    orderService.cancelOrder(orderId, buyerId);
                    success.incrementAndGet();
                } catch (InvalidOrderStateException e) {
                    alreadyCanceled.incrementAndGet();       // 이미 취소됨 = 정상적인 거절(409)
                } catch (Throwable t) {
                    otherErrors.merge(t.getClass().getSimpleName(), 1, Integer::sum);
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        long begin = System.nanoTime();
        start.countDown();
        boolean finished = done.await(60, TimeUnit.SECONDS);
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        pool.shutdownNow();
        assertThat(finished).as(scenario + " 라운드 " + round + "이 60초 안에 끝나야 한다").isTrue();

        int finalStock = jdbc.queryForObject("SELECT stock_quantity FROM item WHERE item_id = ?", Integer.class, itemId);
        Map<String, Integer> statusCount = new TreeMap<>();
        for (Long orderId : orderIds) {
            String status = jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
            statusCount.merge(status, 1, Integer::sum);
        }
        return new Result(scenario, round, success.get(), alreadyCanceled.get(), new TreeMap<>(otherErrors),
                expectedStock, finalStock, statusCount.toString(), millis);
    }

    private String report(List<Result> results) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[취소 동시성] 스레드 %d개 x %d라운드 (재고 %d에서 시작, 전부 취소하면 %d로 돌아와야 함)%n",
                THREADS, ROUNDS, INITIAL_STOCK, INITIAL_STOCK));
        sb.append(String.format("%-12s %-6s %-6s %-10s %-9s %-9s %-16s %-6s %s%n",
                "시나리오", "round", "성공", "이미취소", "최종재고", "기대재고", "주문상태", "ms", "기타 오류"));
        for (Result x : results) {
            sb.append(String.format("%-12s %-6d %-6d %-10d %-9d %-9d %-16s %-6d %s%n",
                    x.scenario(), x.round(), x.success(), x.alreadyCanceled(), x.finalStock(), x.expectedStock(),
                    x.orderStatuses(), x.millis(), x.otherErrors().isEmpty() ? "-" : x.otherErrors()));
        }
        long wrong = results.stream().filter(Result::stockWrong).count();
        sb.append(String.format("재고가 어긋난 라운드: %d/%d%n", wrong, results.size()));
        return sb.toString();
    }
}
