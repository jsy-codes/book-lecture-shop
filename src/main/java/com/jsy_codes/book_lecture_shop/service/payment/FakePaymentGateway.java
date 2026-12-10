package com.jsy_codes.book_lecture_shop.service.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 프로세스 안의 가짜 PG. 실패 상황을 코드로 주입해 결정적으로 재현하기 위한 것이다.
 * 실제 PG처럼 같은 멱등성 키의 재요청에는 처음 결과를 돌려주고, 승인 횟수를 센다.
 */
@Component
@ConditionalOnProperty(name = "app.payment.gateway", havingValue = "fake", matchIfMissing = true)
public class FakePaymentGateway implements PaymentGateway {

    /** 다음 승인 요청이 어떻게 동작할지 */
    public enum Behavior {
        /** 정상 승인 */
        OK,
        /** 카드사 거절 */
        DECLINE,
        /** 요청이 PG에 닿기 전에 시간 초과: PG에는 기록이 없다 */
        TIMEOUT_BEFORE_APPROVE,
        /** PG는 승인했지만 응답이 유실되어 시간 초과: 가장 위험한 경우 */
        TIMEOUT_AFTER_APPROVE
    }

    private record Entry(PaymentResult result, boolean canceled) {
    }

    private final Map<String, Entry> byKey = new ConcurrentHashMap<>();
    private final Map<String, String> keyByTransaction = new ConcurrentHashMap<>();
    private final AtomicInteger approvals = new AtomicInteger();
    private final AtomicInteger cancellations = new AtomicInteger();
    private final AtomicInteger transactionSeq = new AtomicInteger();

    private volatile Behavior behavior = Behavior.OK;
    private volatile long latencyMillis = 0;
    private volatile boolean cancelFails = false;
    private volatile Integer approvedAmountOverride = null;

    @Override
    public PaymentResult approve(PaymentRequest request) {
        sleep(latencyMillis);
        Behavior current = behavior;
        if (current == Behavior.TIMEOUT_BEFORE_APPROVE) {
            throw new PaymentGatewayTimeoutException("PG 응답 시간 초과 (요청 미도달)");
        }
        // 같은 키가 이미 있으면 처음 결과를 그대로 돌려준다. computeIfAbsent는 키별로 한 번만 계산한다.
        Entry entry = byKey.computeIfAbsent(request.idempotencyKey(), key -> {
            if (current == Behavior.DECLINE) {
                return new Entry(PaymentResult.declined("카드 승인 거절"), false);
            }
            approvals.incrementAndGet();
            String transactionId = "fake-tx-" + transactionSeq.incrementAndGet();
            keyByTransaction.put(transactionId, key);
            Integer override = approvedAmountOverride;
            int approvedAmount = override != null ? override : request.amount();
            return new Entry(PaymentResult.approved(transactionId, approvedAmount), false);
        });
        if (current == Behavior.TIMEOUT_AFTER_APPROVE) {
            throw new PaymentGatewayTimeoutException("PG 응답 시간 초과 (승인 후 응답 유실)");
        }
        return entry.result();
    }

    @Override
    public PaymentResult find(String idempotencyKey) {
        Entry entry = byKey.get(idempotencyKey);
        return entry == null ? PaymentResult.notFound() : entry.result();
    }

    @Override
    public void cancel(String transactionId) {
        if (cancelFails) {
            throw new PaymentGatewayTimeoutException("PG 취소 요청 시간 초과");
        }
        String key = keyByTransaction.get(transactionId);
        if (key == null) {
            return;
        }
        byKey.computeIfPresent(key, (k, entry) -> {
            if (!entry.canceled()) {
                cancellations.incrementAndGet();
            }
            return new Entry(entry.result(), true);
        });
    }

    //==테스트용 제어/관측==//
    public void setBehavior(Behavior behavior) {
        this.behavior = behavior;
    }

    public void setLatencyMillis(long latencyMillis) {
        this.latencyMillis = latencyMillis;
    }

    /** PG가 실제로 승인한 건수 (같은 키의 재요청은 세지 않는다) */
    public int approvalCount() {
        return approvals.get();
    }

    /** PG가 실제로 취소 처리한 건수 */
    public int cancellationCount() {
        return cancellations.get();
    }

    public boolean isCanceled(String transactionId) {
        String key = keyByTransaction.get(transactionId);
        Entry entry = key == null ? null : byKey.get(key);
        return entry != null && entry.canceled();
    }

    /** true면 cancel 호출이 시간 초과로 실패한다 (보상 취소 재시도 테스트용) */
    public void setCancelFails(boolean cancelFails) {
        this.cancelFails = cancelFails;
    }

    /** 값을 주면 다음 승인부터 요청 금액 대신 이 금액으로 승인한다 (금액 불일치 테스트용). null이면 요청 금액 그대로. */
    public void setApprovedAmountOverride(Integer approvedAmountOverride) {
        this.approvedAmountOverride = approvedAmountOverride;
    }

    public void reset() {
        cancelFails = false;
        approvedAmountOverride = null;
        byKey.clear();
        keyByTransaction.clear();
        approvals.set(0);
        cancellations.set(0);
        behavior = Behavior.OK;
        latencyMillis = 0;
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
