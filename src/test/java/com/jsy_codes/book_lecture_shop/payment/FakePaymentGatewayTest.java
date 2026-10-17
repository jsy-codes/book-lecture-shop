package com.jsy_codes.book_lecture_shop.payment;

import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway.Behavior;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGateway.Outcome;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGateway.PaymentRequest;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGateway.PaymentResult;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGatewayTimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FakePaymentGatewayTest {

    private final FakePaymentGateway pg = new FakePaymentGateway();

    private PaymentRequest request(String key) {
        return new PaymentRequest(key, 1L, 10000);
    }

    @Test
    @DisplayName("정상 승인: 거래 ID가 발급되고 조회하면 같은 결과가 나온다")
    void approve() {
        PaymentResult result = pg.approve(request("k1"));

        assertThat(result.outcome()).isEqualTo(Outcome.APPROVED);
        assertThat(result.transactionId()).isNotBlank();
        assertThat(pg.find("k1")).isEqualTo(result);
        assertThat(pg.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 멱등성 키로 다시 요청하면 처음 결과를 돌려주고 승인은 한 번만 센다")
    void sameKeyIsApprovedOnce() {
        PaymentResult first = pg.approve(request("k1"));
        PaymentResult second = pg.approve(request("k1"));

        assertThat(second).isEqualTo(first);
        assertThat(pg.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("거절: DECLINED가 돌아오고 승인 건수는 늘지 않는다")
    void decline() {
        pg.setBehavior(Behavior.DECLINE);

        PaymentResult result = pg.approve(request("k1"));

        assertThat(result.outcome()).isEqualTo(Outcome.DECLINED);
        assertThat(pg.approvalCount()).isZero();
    }

    @Test
    @DisplayName("요청이 닿기 전 시간 초과: 예외가 나고 PG에는 기록이 없다")
    void timeoutBeforeApprove() {
        pg.setBehavior(Behavior.TIMEOUT_BEFORE_APPROVE);

        assertThatThrownBy(() -> pg.approve(request("k1"))).isInstanceOf(PaymentGatewayTimeoutException.class);

        assertThat(pg.find("k1").outcome()).isEqualTo(Outcome.NOT_FOUND);
        assertThat(pg.approvalCount()).isZero();
    }

    @Test
    @DisplayName("승인 뒤 응답 유실: 호출자는 예외를 받지만 PG는 이미 승인했고, 조회하면 승인으로 나온다")
    void timeoutAfterApprove() {
        pg.setBehavior(Behavior.TIMEOUT_AFTER_APPROVE);

        assertThatThrownBy(() -> pg.approve(request("k1"))).isInstanceOf(PaymentGatewayTimeoutException.class);

        assertThat(pg.find("k1").outcome()).isEqualTo(Outcome.APPROVED);
        assertThat(pg.approvalCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("취소는 거래당 한 번만 센다 (같은 거래를 다시 취소해도 안전)")
    void cancelIsIdempotent() {
        String tx = pg.approve(request("k1")).transactionId();

        pg.cancel(tx);
        pg.cancel(tx);

        assertThat(pg.isCanceled(tx)).isTrue();
        assertThat(pg.cancellationCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 키로 동시에 20번 요청해도 PG 승인은 한 번이다")
    void concurrentSameKey() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PaymentResult>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return pg.approve(request("same-key"));
            }));
        }
        start.countDown();
        List<String> transactionIds = new ArrayList<>();
        for (Future<PaymentResult> f : futures) {
            transactionIds.add(f.get().transactionId());
        }
        pool.shutdown();

        assertThat(transactionIds).containsOnly(transactionIds.get(0));
        assertThat(pg.approvalCount()).isEqualTo(1);
    }
}
