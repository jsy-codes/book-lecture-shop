package com.jsy_codes.book_lecture_shop.concurrency;

import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.service.CartService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 같은 사용자가 같은 상품을 동시에 담을 때를 확인한다.
 * "있으면 수량 증가, 없으면 삽입"을 두 단계로 하면 둘 다 "없다"고 보고 삽입을 시도해
 * 유니크 제약(uk_cart_item_user_item) 위반이 나고, 한 요청은 실패한다(담은 수량이 사라진다).
 * 기본 test에서 제외되며 {@code ./gradlew concurrencyTest --tests "*CartRaceTest"}로 실행한다.
 */
@Tag("concurrency")
class CartRaceTest extends IntegrationTestBase {

    static final int THREADS = 8;
    static final int ROUNDS = 5;

    @Autowired CartService cartService;
    @Autowired ItemRepository itemRepository;
    @Autowired JdbcTemplate jdbc;

    private Long userId;
    private Long itemId;

    @BeforeEach
    void setUp() {
        userId = jdbc.queryForObject("select user_id from users where email = 'user1@bookify.com'", Long.class);
        itemId = itemRepository.findAll().get(0).getId();
        jdbc.update("delete from cart_item where user_id = ?", userId);
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from cart_item where user_id = ?", userId);
    }

    @Test
    @DisplayName("같은 상품을 동시에 담아도 실패 없이 담은 수량이 모두 합쳐진다")
    void concurrentAddKeepsEveryQuantity() throws Exception {
        Map<String, Integer> errors = new ConcurrentHashMap<>();
        List<String> report = new ArrayList<>();

        for (int round = 1; round <= ROUNDS; round++) {
            jdbc.update("delete from cart_item where user_id = ?", userId);

            ExecutorService pool = Executors.newFixedThreadPool(THREADS);
            CountDownLatch ready = new CountDownLatch(THREADS);
            CountDownLatch go = new CountDownLatch(1);
            for (int i = 0; i < THREADS; i++) {
                pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        cartService.add(userId, itemId, 1);
                    } catch (Exception e) {
                        errors.merge(e.getClass().getSimpleName(), 1, Integer::sum);
                    }
                });
            }
            ready.await();
            go.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();

            Integer quantity = jdbc.queryForObject(
                    "select coalesce(sum(quantity), 0) from cart_item where user_id = ? and item_id = ?",
                    Integer.class, userId, itemId);
            Integer rows = jdbc.queryForObject(
                    "select count(*) from cart_item where user_id = ? and item_id = ?",
                    Integer.class, userId, itemId);
            report.add("라운드 " + round + ": 행 " + rows + "개, 수량 " + quantity + " (기대 " + THREADS + ")");
        }

        report.forEach(System.out::println);
        System.out.println("오류: " + errors);

        assertThat(errors).as("동시 담기 중 발생한 오류").isEmpty();
        report.forEach(line -> assertThat(line).contains("행 1개, 수량 " + THREADS));
    }
}
