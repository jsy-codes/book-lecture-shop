package com.jsy_codes.book_lecture_shop.concurrency;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.OrderExpirationService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentOutcome;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 4: 결제 동시성 측정 (ADR-0003).
 * <p>
 * A. 같은 키로 동시에 N번 결제 요청: PG 승인은 1번, 결제 행은 1개, 주문은 PAID여야 한다.
 * B. 결제 승인 중에 주문이 만료된다: 경합이 어느 쪽으로 풀리든 "돈은 나갔는데 주문은 만료"인 상태가 남으면 안 된다.
 * 기본 test에서 제외되며 {@code ./gradlew concurrencyTest --tests "*PaymentRaceTest"}로 실행한다.
 */
@Tag("concurrency")
class PaymentRaceTest extends IntegrationTestBase {

    static final int INITIAL_STOCK = 10;
    static final int THREADS = 8;
    static final int ROUNDS_A = 5;
    static final int ROUNDS_B = 10;
    static final long PG_LATENCY_MILLIS = 150;

    @Autowired OrderService orderService;
    @Autowired PaymentService paymentService;
    @Autowired OrderExpirationService expirationService;
    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired FakePaymentGateway gateway;
    @Autowired DataSource dataSource;

    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    record SameKeyResult(int round, int approvals, int paymentRows, String orderStatus, String paymentStatus,
                         Map<String, Integer> responses, Map<String, Integer> errors, long millis) {
    }

    record ExpiryResult(int round, long expireAfterMillis, String kind, String orderStatus, String paymentStatus,
                        int approvals, int cancellations, int expectedStock, int finalStock) {
    }

    @Test
    @DisplayName("같은 키 동시 결제는 PG 승인 1번 / 승인 중 만료는 어느 쪽으로 풀려도 돈과 주문 상태가 어긋나지 않는다")
    void concurrentPaymentsStayConsistent() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        User buyer = userService.findByEmail("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");
        // 다른 테스트가 남긴 기한 지난 주문을 먼저 정리한다
        expirationService.expireOverdueOrders();

        List<SameKeyResult> sameKey = new ArrayList<>();
        for (int r = 1; r <= ROUNDS_A; r++) {
            sameKey.add(sameKeyRace(r, jdbc, buyer.getId(), author));
        }
        List<ExpiryResult> expiry = new ArrayList<>();
        for (int r = 1; r <= ROUNDS_B; r++) {
            expiry.add(expiryRace(r, jdbc, buyer.getId(), author));
        }

        String report = report(sameKey, expiry);
        System.out.println(report);
        Files.createDirectories(Path.of("build"));
        Files.writeString(Path.of("build", "concurrency-report-payment.txt"), report, StandardCharsets.UTF_8);

        List<String> violations = new ArrayList<>();
        for (SameKeyResult x : sameKey) {
            String where = "A 라운드 " + x.round() + ": ";
            if (x.approvals() != 1) violations.add(where + "PG 승인 " + x.approvals() + "번 (기대 1번)");
            if (x.paymentRows() != 1) violations.add(where + "결제 행 " + x.paymentRows() + "개 (기대 1개)");
            if (!"PAID".equals(x.orderStatus())) violations.add(where + "주문 상태 " + x.orderStatus());
            if (!x.errors().isEmpty()) violations.add(where + "예상 밖 오류 " + x.errors());
        }
        for (ExpiryResult x : expiry) {
            String where = "B 라운드 " + x.round() + ": ";
            if ("불일치".equals(x.kind())) {
                violations.add(where + "주문 " + x.orderStatus() + ", 결제 " + x.paymentStatus()
                        + ", 승인 " + x.approvals() + ", 취소 " + x.cancellations()
                        + ", 재고 " + x.finalStock() + " (기대 " + x.expectedStock() + ")");
            }
        }
        assertThat(violations).as(report).isEmpty();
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

    /** A: 한 주문을 같은 키로 THREADS개가 동시에 결제 */
    private SameKeyResult sameKeyRace(int round, JdbcTemplate jdbc, Long buyerId, User author) throws Exception {
        gateway.reset();
        gateway.setLatencyMillis(PG_LATENCY_MILLIS);
        Long itemId = newBook(author, "결제 경쟁 A " + round);
        Long orderId = orderService.order(buyerId, itemId, 1);
        String key = UUID.randomUUID().toString();

        Map<String, Integer> responses = new ConcurrentHashMap<>();
        Map<String, Integer> errors = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(THREADS);
        for (int i = 0; i < THREADS; i++) {
            pool.execute(() -> {
                ready.countDown();
                try {
                    start.await();
                    PaymentOutcome outcome = paymentService.pay(buyerId, orderId, key);
                    responses.merge(outcome.paymentStatus().name(), 1, Integer::sum);
                } catch (Throwable t) {
                    errors.merge(t.getClass().getSimpleName(), 1, Integer::sum);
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
        assertThat(finished).as("A 라운드 " + round + "이 60초 안에 끝나야 한다").isTrue();

        Integer rows = jdbc.queryForObject("SELECT COUNT(*) FROM payment WHERE idempotency_key = ?", Integer.class, key);
        String orderStatus = jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
        String paymentStatus = jdbc.queryForObject("SELECT status FROM payment WHERE idempotency_key = ?", String.class, key);
        return new SameKeyResult(round, gateway.approvalCount(), rows, orderStatus, paymentStatus,
                new TreeMap<>(responses), new TreeMap<>(errors), millis);
    }

    /** B: PG 승인 중(150ms)에 주문을 기한 초과로 만들고 만료 작업을 돌린다. 만료 시점을 라운드마다 달리해 경합 지점을 훑는다. */
    private ExpiryResult expiryRace(int round, JdbcTemplate jdbc, Long buyerId, User author) throws Exception {
        gateway.reset();
        gateway.setLatencyMillis(PG_LATENCY_MILLIS);
        Long itemId = newBook(author, "결제 경쟁 B " + round);
        Long orderId = orderService.order(buyerId, itemId, 1);
        String key = UUID.randomUUID().toString();
        long expireAfter = (round - 1) * 20L;   // 0, 20, ..., 180ms

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        var paying = pool.submit(() -> {
            start.await();
            try {
                paymentService.pay(buyerId, orderId, key);
            } catch (RuntimeException ignored) {
                // 만료가 먼저면 결제가 거부된다 (기한 초과). 정상적인 결과 중 하나다.
            }
            return null;
        });
        var expiring = pool.submit(() -> {
            start.await();
            Thread.sleep(expireAfter);
            jdbc.update("UPDATE orders SET expires_at = DATE_SUB(NOW(6), INTERVAL 1 MINUTE) WHERE id = ?", orderId);
            expirationService.expireOverdueOrders();
            return null;
        });
        start.countDown();
        paying.get(60, TimeUnit.SECONDS);
        expiring.get(60, TimeUnit.SECONDS);
        pool.shutdownNow();

        String orderStatus = jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId);
        List<String> payments = jdbc.queryForList("SELECT status FROM payment WHERE idempotency_key = ?", String.class, key);
        String paymentStatus = payments.isEmpty() ? "-" : payments.get(0);
        int stock = jdbc.queryForObject("SELECT stock_quantity FROM item WHERE item_id = ?", Integer.class, itemId);
        int approvals = gateway.approvalCount();
        int cancellations = gateway.cancellationCount();

        String kind = "불일치";
        int expectedStock = INITIAL_STOCK;
        if (orderStatus.equals("PAID") && paymentStatus.equals("APPROVED") && approvals == 1 && cancellations == 0) {
            kind = "결제 성공";
            expectedStock = INITIAL_STOCK - 1;
        } else if (orderStatus.equals("EXPIRED") && paymentStatus.equals("CANCELED") && approvals == 1 && cancellations == 1) {
            kind = "만료 + 보상 취소";
        } else if (orderStatus.equals("EXPIRED") && paymentStatus.equals("-") && approvals == 0) {
            kind = "만료 (결제 거부)";
        }
        if (stock != expectedStock) {
            kind = "불일치";
        }
        return new ExpiryResult(round, expireAfter, kind, orderStatus, paymentStatus, approvals, cancellations,
                expectedStock, stock);
    }

    private String report(List<SameKeyResult> sameKey, List<ExpiryResult> expiry) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[결제 동시성 A] 같은 키로 %d개 스레드 동시 결제 x %d라운드 (PG 지연 %dms)%n",
                THREADS, ROUNDS_A, PG_LATENCY_MILLIS));
        sb.append(String.format("%-6s %-9s %-9s %-10s %-10s %-6s %-34s %s%n",
                "round", "PG승인", "결제행", "주문", "결제", "ms", "응답 상태 분포", "기타 오류"));
        for (SameKeyResult x : sameKey) {
            sb.append(String.format("%-6d %-9d %-9d %-10s %-10s %-6d %-34s %s%n",
                    x.round(), x.approvals(), x.paymentRows(), x.orderStatus(), x.paymentStatus(), x.millis(),
                    x.responses(), x.errors().isEmpty() ? "-" : x.errors()));
        }
        long wrongA = sameKey.stream().filter(x -> x.approvals() != 1 || x.paymentRows() != 1).count();
        sb.append(String.format("PG 승인이 1번이 아니거나 결제 행이 1개가 아닌 라운드: %d/%d%n", wrongA, sameKey.size()));

        sb.append(String.format("%n[결제 동시성 B] 승인 중 주문 만료 x %d라운드 (PG 지연 %dms, 만료 시점을 0~%dms로 달리함)%n",
                ROUNDS_B, PG_LATENCY_MILLIS, (ROUNDS_B - 1) * 20));
        sb.append(String.format("%-6s %-9s %-18s %-9s %-10s %-6s %-6s %-9s %s%n",
                "round", "만료(ms)", "결과", "주문", "결제", "승인", "취소", "최종재고", "기대재고"));
        for (ExpiryResult x : expiry) {
            sb.append(String.format("%-6d %-9d %-18s %-9s %-10s %-6d %-6d %-9d %d%n",
                    x.round(), x.expireAfterMillis(), x.kind(), x.orderStatus(), x.paymentStatus(),
                    x.approvals(), x.cancellations(), x.finalStock(), x.expectedStock()));
        }
        long wrongB = expiry.stream().filter(x -> x.kind().equals("불일치")).count();
        sb.append(String.format("돈과 주문 상태가 어긋난 라운드: %d/%d%n", wrongB, expiry.size()));
        return sb.toString();
    }
}
