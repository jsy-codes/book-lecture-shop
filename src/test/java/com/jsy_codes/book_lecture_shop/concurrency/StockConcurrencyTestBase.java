package com.jsy_codes.book_lecture_shop.concurrency;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.exception.NotEnoughStockException;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 단계 3: 재고 동시성 문제 재현.
 * <p>
 * 재고 {@value #INITIAL_STOCK}개인 상품에 {@value #ATTEMPTS}개의 주문(각 1권)을 동시에 보낸다.
 * 올바른 시스템이라면 정확히 {@value #INITIAL_STOCK}건만 성공하고 나머지는 재고 부족으로 거절되며, 최종 재고는 0이다.
 * <p>
 * naive 방식은 재고를 "읽고 -> 메모리에서 빼고 -> 쓰는" 방식이라 동시에 읽은 요청들이 같은 값에서 출발한다(갱신 손실).
 * 방식별 하위 클래스가 같은 시나리오를 실행하고, 락/조건부 UPDATE 방식은 불변식이 지켜져야 통과한다.
 * 기본 {@code test}에서 제외되어 있고, {@code ./gradlew concurrencyTest}로 실행하면 라운드별 측정값이 출력된다.
 * 해결 방식(비관적 락, 낙관적 락, 조건부 UPDATE)을 적용하면서 같은 테스트가 통과하는지, 처리량이 어떻게 달라지는지 비교한다.
 */
@Tag("concurrency")
abstract class StockConcurrencyTestBase extends IntegrationTestBase {

    static final int INITIAL_STOCK = 10;
    static final int ATTEMPTS = 50;
    static final int ROUNDS = 5;

    /** 리포트 파일/제목에 쓰는 재고 차감 방식 이름 (app.stock.strategy 값과 같게 둔다) */
    abstract String strategy();

    /** false면 표만 출력하고 불변식은 검사하지 않는다 (일부러 깨지는 baseline용) */
    boolean assertConsistency() {
        return true;
    }

    /** 주문 한 건을 넣는 방법. 충돌 시 재시도가 필요한 방식(낙관적 락)은 이 메서드를 재정의한다. */
    void placeOrder(Long buyerId, Long itemId, AtomicInteger retries) throws Exception {
        orderService.order(buyerId, itemId, 1);
    }

    @Autowired OrderService orderService;
    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired DataSource dataSource;

    record Round(int round, int success, int rejected, Map<String, Integer> otherErrors,
                 int soldInDb, int finalStock, long millis, int retries) {

        /** DB에 기록된 판매 수량이 초기 재고를 넘었는가 */
        boolean oversold() {
            return soldInDb > INITIAL_STOCK;
        }

        /** 최종 재고가 (초기 재고 - 판매 수량)과 다른가: 재고 숫자와 실제 판매 기록이 어긋남 */
        boolean stockMismatch() {
            return finalStock != INITIAL_STOCK - soldInDb;
        }
    }

    @Test
    @DisplayName("재고 10개에 동시 주문 50건: 판매 수량이 재고를 넘지 않고 재고 숫자가 판매 기록과 일치해야 한다")
    void concurrentOrdersMustNotSellMoreThanStock() throws Exception {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        User buyer = userService.findByEmail("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");

        // 워밍업: 첫 라운드는 커넥션 풀/클래스 로딩이 덜 데워진 상태라 다른 라운드와 비교할 수 없다. 집계에서 제외한다.
        Round warmUp = runRound(0, jdbc, buyer.getId(), author);

        List<Round> rounds = new ArrayList<>();
        for (int r = 1; r <= ROUNDS; r++) {
            rounds.add(runRound(r, jdbc, buyer.getId(), author));
        }

        String report = report(warmUp, rounds);
        System.out.println(report);
        // 콘솔 출력이 잘리거나 깨져도 결과를 잃지 않도록 UTF-8 파일로도 남긴다 (build/ 아래라 git에 올라가지 않는다)
        java.nio.file.Files.createDirectories(java.nio.file.Path.of("build"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("build", "concurrency-report-" + strategy() + ".txt"), report,
                java.nio.charset.StandardCharsets.UTF_8);

        List<String> violations = new ArrayList<>();
        for (Round round : rounds) {
            if (round.oversold()) {
                violations.add("라운드 " + round.round() + ": 초과 판매 (판매 " + round.soldInDb() + " > 재고 " + INITIAL_STOCK + ")");
            }
            if (round.stockMismatch()) {
                violations.add("라운드 " + round.round() + ": 재고 불일치 (최종 재고 " + round.finalStock()
                        + " != " + (INITIAL_STOCK - round.soldInDb()) + ")");
            }
            if (round.success() != round.soldInDb()) {
                violations.add("라운드 " + round.round() + ": 성공 응답 수 " + round.success() + " != DB 판매 수량 " + round.soldInDb());
            }
        }
        if (assertConsistency()) {
            assertThat(violations).as(report).isEmpty();
        }
    }

    private Round runRound(int round, JdbcTemplate jdbc, Long buyerId, User author) throws Exception {
        Book book = new Book();
        book.setName("동시성 재현용 책 " + round + " " + System.nanoTime());
        book.setPrice(10000);
        book.setStockQuantity(INITIAL_STOCK);
        book.setAuthor(author);
        itemRepository.save(book);
        Long itemId = book.getId();

        AtomicInteger success = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger retries = new AtomicInteger();
        Map<String, Integer> otherErrors = new java.util.concurrent.ConcurrentHashMap<>();

        ExecutorService pool = Executors.newFixedThreadPool(ATTEMPTS);
        CountDownLatch ready = new CountDownLatch(ATTEMPTS);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(ATTEMPTS);

        for (int i = 0; i < ATTEMPTS; i++) {
            pool.execute(() -> {
                ready.countDown();
                try {
                    start.await();                           // 모든 스레드가 준비된 뒤 한꺼번에 출발한다
                    placeOrder(buyerId, itemId, retries);
                    success.incrementAndGet();
                } catch (NotEnoughStockException e) {
                    rejected.incrementAndGet();              // 재고 부족으로 거절 = 정상 동작
                } catch (Throwable t) {
                    otherErrors.merge(t.getClass().getSimpleName(), 1, Integer::sum);   // 데드락, 락 대기 초과 등
                } finally {
                    done.countDown();
                }
            });
        }

        ready.await();
        long begin = System.nanoTime();
        start.countDown();
        boolean finished = done.await(8, TimeUnit.SECONDS);
        if (!finished) {
            // 보통 수백 ms면 끝나는 라운드가 8초를 넘으면 무언가 막힌 것이다. 원인을 찾기 위해 풀 상태와 스레드 스택을 남긴다.
            String diagnostics = diagnostics(round);
            System.out.println(diagnostics);
            try {
                java.nio.file.Files.createDirectories(java.nio.file.Path.of("build"));
                java.nio.file.Files.writeString(java.nio.file.Path.of("build", "concurrency-diagnostics-" + strategy() + ".txt"),
                        diagnostics, java.nio.charset.StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException ignored) {
                // 진단 저장 실패는 테스트 결과에 영향을 주지 않는다
            }
            finished = done.await(112, TimeUnit.SECONDS);
        }
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        pool.shutdownNow();
        assertThat(finished).as("라운드 " + round + "이 120초 안에 끝나야 한다").isTrue();

        int sold = jdbc.queryForObject(
                "SELECT COALESCE(SUM(oi.count), 0) FROM order_item oi WHERE oi.item_id = ?", Integer.class, itemId);
        int finalStock = jdbc.queryForObject(
                "SELECT stock_quantity FROM item WHERE item_id = ?", Integer.class, itemId);

        return new Round(round, success.get(), rejected.get(), new TreeMap<>(otherErrors), sold, finalStock, millis, retries.get());
    }

    /** 커넥션 풀 상태와, 주문 스레드들이 어디서 멈춰 있는지를 (같은 스택끼리 묶어) 문자열로 만든다. */
    private String diagnostics(int round) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[진단] 라운드 %d가 8초 넘게 진행 중%n", round));
        if (dataSource instanceof com.zaxxer.hikari.HikariDataSource hikari && hikari.getHikariPoolMXBean() != null) {
            var pool = hikari.getHikariPoolMXBean();
            sb.append(String.format("HikariPool: active=%d idle=%d total=%d threadsAwaitingConnection=%d%n",
                    pool.getActiveConnections(), pool.getIdleConnections(), pool.getTotalConnections(),
                    pool.getThreadsAwaitingConnection()));
        }
        Map<String, Integer> countBySignature = new java.util.LinkedHashMap<>();
        Thread.getAllStackTraces().forEach((thread, stack) -> {
            if (!thread.getName().startsWith("pool-")) {
                return;
            }
            StringBuilder sig = new StringBuilder(thread.getState() + "\n");
            int shown = 0;
            for (StackTraceElement frame : stack) {
                String cls = frame.getClassName();
                if (cls.startsWith("com.jsy_codes") || cls.startsWith("com.zaxxer") || cls.startsWith("com.mysql")
                        || cls.startsWith("org.hibernate.engine.jdbc") || cls.startsWith("org.springframework.transaction")) {
                    sig.append("    ").append(frame).append('\n');
                    if (++shown >= 10) {
                        break;
                    }
                }
            }
            countBySignature.merge(sig.toString(), 1, Integer::sum);
        });
        countBySignature.forEach((sig, n) -> sb.append(String.format("-- 스레드 %d개%n%s", n, sig)));
        return sb.toString();
    }

    private String report(Round warmUp, List<Round> rounds) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("%n[재고 동시성: %s] 재고 %d, 동시 주문 %d건 x %d라운드%n", strategy(), INITIAL_STOCK, ATTEMPTS, ROUNDS));
        sb.append(String.format("워밍업(집계 제외): 성공 %d, 재고부족 %d, 기타 오류 %s, %dms%n",
                warmUp.success(), warmUp.rejected(), warmUp.otherErrors().isEmpty() ? "-" : warmUp.otherErrors(), warmUp.millis()));
        sb.append(String.format("%-6s %-6s %-8s %-10s %-9s %-10s %-8s %-8s %s%n",
                "round", "성공", "재고부족", "DB판매수량", "최종재고", "초과판매", "ms", "재시도", "기타 오류"));
        for (Round r : rounds) {
            sb.append(String.format("%-6d %-6d %-8d %-10d %-9d %-10s %-8d %-8d %s%n",
                    r.round(), r.success(), r.rejected(), r.soldInDb(), r.finalStock(),
                    r.oversold() ? "예" : "아니오", r.millis(), r.retries(), r.otherErrors().isEmpty() ? "-" : r.otherErrors()));
        }
        long oversoldRounds = rounds.stream().filter(Round::oversold).count();
        long mismatchRounds = rounds.stream().filter(Round::stockMismatch).count();
        sb.append(String.format("초과 판매 라운드: %d/%d, 재고 불일치 라운드: %d/%d%n", oversoldRounds, ROUNDS, mismatchRounds, ROUNDS));
        return sb.toString();
    }
}
