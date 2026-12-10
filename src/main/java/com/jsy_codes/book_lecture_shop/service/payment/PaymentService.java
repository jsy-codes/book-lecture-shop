package com.jsy_codes.book_lecture_shop.service.payment;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.domain.payment.Payment;
import com.jsy_codes.book_lecture_shop.domain.payment.PaymentStatus;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.PaymentRepository;
import com.jsy_codes.book_lecture_shop.service.EnrollmentService;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGateway.PaymentRequest;
import com.jsy_codes.book_lecture_shop.service.payment.PaymentGateway.PaymentResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 결제 처리 (ADR-0003). 외부 PG 호출을 DB 트랜잭션 밖에 두려고 세 구간으로 나눈다.
 * <ol>
 *   <li>준비(트랜잭션): 주문 행을 잠그고 검증한 뒤 {@code Payment(REQUESTED)}를 저장하고 커밋한다.</li>
 *   <li>승인(트랜잭션 없음): PG를 호출한다. 느려도 행 락과 커넥션을 쥐고 있지 않다.</li>
 *   <li>확정(트랜잭션): 주문 행을 다시 잠그고 결과를 반영한다.</li>
 * </ol>
 * 이 클래스 자체에는 {@code @Transactional}을 붙이지 않는다. 붙이면 PG 호출이 트랜잭션 안으로 들어온다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final int MAX_KEY_LENGTH = 100;

    private final PaymentRepository paymentRepository;
    private final OrderRepository orderRepository;
    private final EnrollmentService enrollmentService;
    private final PaymentGateway gateway;
    private final PlatformTransactionManager txManager;

    /**
     * 주문을 결제한다.
     *
     * @param idempotencyKey 이 결제 시도를 가리키는 키. 같은 키로 다시 요청하면 새 결제를 만들지 않고 현재 결과를 돌려준다.
     */
    public PaymentOutcome pay(Long userId, Long orderId, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new InvalidOrderRequestException("결제 요청 키가 올바르지 않습니다.");
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);

        // 1) 준비
        Prepared prepared;
        try {
            prepared = tx.execute(status -> prepare(userId, orderId, idempotencyKey));
        } catch (DataIntegrityViolationException e) {
            // 안전망: 같은 키가 동시에 들어와 유니크 제약에 걸렸다. 먼저 저장된 결제의 현재 결과를 돌려준다.
            return tx.execute(status -> paymentRepository.findByIdempotencyKey(idempotencyKey)
                    .map(this::outcomeOf)
                    .orElseThrow(() -> e));
        }
        if (prepared.alreadyExists()) {
            return prepared.outcome();
        }

        // 2) 승인: 트랜잭션 밖
        PaymentResult result;
        try {
            result = gateway.approve(new PaymentRequest(idempotencyKey, orderId, prepared.amount()));
        } catch (PaymentGatewayTimeoutException e) {
            result = null;   // 승인됐는지 모른다. 실패로 단정하지 않는다.
        }

        // 3) 확정
        PaymentResult finalResult = result;
        Settled settled = tx.execute(status -> settle(prepared.paymentId(), finalResult));

        // 승인됐는데 주문이 더 이상 결제 가능한 상태가 아니면 PG 승인을 되돌린다 (보상). 트랜잭션 밖에서 한다.
        if (settled.compensateTransactionId() != null) {
            compensate(settled.outcome().paymentId(), settled.compensateTransactionId(), tx);
            return tx.execute(status -> outcomeOf(paymentRepository.findById(settled.outcome().paymentId()).orElseThrow()));
        }
        return settled.outcome();
    }

    private Prepared prepare(Long userId, Long orderId, String idempotencyKey) {
        // 주문 행을 먼저 잠근다. 같은 주문에 대한 결제/취소/만료가 한 줄로 서고,
        // 같은 키의 동시 요청은 앞 요청이 커밋한 결제를 아래 조회에서 보게 된다.
        Order order = orderId == null ? null : orderRepository.findByIdForUpdate(orderId);
        if (order == null) {
            throw new ResourceNotFoundException("주문", orderId);
        }
        if (!order.getUser().getId().equals(userId)) {
            throw new AccessDeniedException("본인의 주문만 결제할 수 있습니다.");
        }

        Payment existing = paymentRepository.findByIdempotencyKey(idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getOrder().getId().equals(orderId)) {
                throw new InvalidOrderRequestException("이미 다른 주문에 사용된 결제 요청 키입니다.");
            }
            return Prepared.existing(outcomeOf(existing));
        }

        if (order.getStatus() != OrderStatus.PENDING_PAYMENT) {
            throw new InvalidOrderStateException("결제할 수 없는 주문 상태입니다: " + order.getStatus());
        }
        LocalDateTime now = LocalDateTime.now();
        if (order.isExpiredAt(now)) {
            throw new InvalidOrderStateException("결제 기한이 지난 주문입니다.");
        }
        if (paymentRepository.existsByOrder_IdAndStatusIn(orderId,
                List.of(PaymentStatus.REQUESTED, PaymentStatus.UNKNOWN, PaymentStatus.APPROVED))) {
            throw new InvalidOrderStateException("이미 진행 중이거나 완료된 결제가 있는 주문입니다.");
        }

        Payment payment = paymentRepository.saveAndFlush(Payment.request(order, idempotencyKey, order.getFinalPrice(), now));
        return Prepared.created(payment.getId(), payment.getAmount());
    }

    private Settled settle(Long paymentId, PaymentResult result) {
        // 잠금 순서는 항상 주문 → 결제. 결제 행도 잠금 읽기로 가져와서 다른 경로(재확인 작업)가 먼저 확정했는지 정확히 본다.
        Long orderId = paymentRepository.findOrderIdById(paymentId);
        Order order = orderRepository.findByIdForUpdate(orderId);
        Payment payment = paymentRepository.findByIdForUpdate(paymentId).orElseThrow();
        LocalDateTime now = LocalDateTime.now();

        if (payment.getStatus() != PaymentStatus.REQUESTED && payment.getStatus() != PaymentStatus.UNKNOWN) {
            return new Settled(outcomeOf(payment), null);   // 이미 다른 경로에서 확정됐다
        }
        if (result == null) {
            if (payment.getStatus() == PaymentStatus.REQUESTED) {
                payment.markUnknown();
            }
            return new Settled(outcomeOf(payment), null);
        }
        switch (result.outcome()) {
            case DECLINED -> payment.fail(result.reason(), now);
            case APPROVED -> {
                if (result.amount() != payment.getAmount()) {
                    // PG가 요청과 다른 금액을 승인했다. 주문을 결제 완료로 만들지 않고, 승인을 되돌린다 (보상).
                    log.error("PG 승인 금액 불일치: paymentId={}, transactionId={}, 요청={}, 승인={}",
                            paymentId, result.transactionId(), payment.getAmount(), result.amount());
                    payment.fail("PG 승인 금액이 요청 금액과 다릅니다. 요청 " + payment.getAmount()
                            + ", 승인 " + result.amount(), now);
                    return new Settled(outcomeOf(payment), result.transactionId());
                }
                payment.approve(result.transactionId(), now);
                if (order.getStatus() == OrderStatus.PENDING_PAYMENT) {
                    order.markPaid();
                    enrollmentService.grantForOrder(order);   // 수강권은 결제가 끝난 이 시점에 부여한다
                } else {
                    // 결제하는 사이에 주문이 취소/만료되었다. 돈만 빠져나가지 않게 보상한다.
                    return new Settled(outcomeOf(payment), result.transactionId());
                }
            }
            default -> payment.fail("PG가 결제 요청을 알지 못합니다.", now);
        }
        return new Settled(outcomeOf(payment), null);
    }

    /**
     * 요청한 지 minAge 넘게 UNKNOWN인 결제를 PG에 조회해서 확정한다.
     * PG가 승인했으면 APPROVED(주문 PAID), 거절했으면 FAILED, 기록이 없으면 FAILED로 만든다.
     * 승인됐는데 그 사이 주문이 닫혔으면 PG 승인을 취소한다.
     * minAge는 "늦게 도착하는 요청"을 기다려 주는 유예 시간이다. 실제 PG에서는 PG의 요청 만료 시간보다 길어야 한다.
     *
     * @return 이번에 조회 결과를 반영한 결제 수
     */
    public int reconcileUnknownPayments(Duration minAge) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        int resolved = 0;
        for (Long id : paymentRepository.findIdsByStatusAndRequestedAtBefore(
                PaymentStatus.UNKNOWN, LocalDateTime.now().minus(minAge))) {
            try {
                if (reconcileOne(id, tx)) {
                    resolved++;
                }
            } catch (RuntimeException e) {
                log.error("UNKNOWN 결제 재확인 실패: paymentId={}", id, e);
            }
        }
        return resolved;
    }

    private boolean reconcileOne(Long paymentId, TransactionTemplate tx) {
        String key = tx.execute(status -> paymentRepository.findById(paymentId)
                .filter(p -> p.getStatus() == PaymentStatus.UNKNOWN)
                .map(Payment::getIdempotencyKey)
                .orElse(null));
        if (key == null) {
            return false;   // 그 사이 다른 경로가 확정했다
        }
        PaymentResult result;
        try {
            result = gateway.find(key);   // 트랜잭션 밖
        } catch (PaymentGatewayTimeoutException e) {
            log.warn("PG 조회 시간 초과, 다음 주기에 다시 시도: paymentId={}", paymentId);
            return false;
        }
        Settled settled = tx.execute(status -> settle(paymentId, result));
        if (settled.compensateTransactionId() != null) {
            compensate(paymentId, settled.compensateTransactionId(), tx);
        }
        return true;
    }

    /**
     * 승인 상태로 남았는데 주문은 취소/만료된 결제를 PG에서 취소한다.
     * 보상 취소가 실패했거나, 결제된 주문을 취소한 경우(환불)가 여기에 해당한다. PG 취소는 여러 번 불러도 안전하다.
     *
     * @return 이번에 PG 취소까지 마친 결제 수
     */
    public int cancelApprovedPaymentsOnClosedOrders(Duration minAge) {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        int canceled = 0;
        for (Long id : paymentRepository.findApprovedIdsOnOrdersIn(
                List.of(OrderStatus.CANCELED, OrderStatus.EXPIRED), LocalDateTime.now().minus(minAge))) {
            try {
                String transactionId = tx.execute(status -> paymentRepository.findById(id)
                        .filter(p -> p.getStatus() == PaymentStatus.APPROVED)
                        .map(Payment::getPgTransactionId)
                        .orElse(null));
                if (transactionId != null && compensate(id, transactionId, tx)) {
                    canceled++;
                }
            } catch (RuntimeException e) {
                log.error("승인 취소 재시도 실패: paymentId={}", id, e);
            }
        }
        return canceled;
    }

    /** PG 승인을 취소하고 결제를 CANCELED로 만든다. PG 취소가 실패하면 APPROVED로 남겨 두고 false를 돌려준다 (주기 작업이 다시 시도). */
    private boolean compensate(Long paymentId, String transactionId, TransactionTemplate tx) {
        try {
            gateway.cancel(transactionId);   // 트랜잭션 밖. 이미 취소된 거래에 다시 불러도 안전하다
        } catch (RuntimeException e) {
            log.error("PG 승인 취소(보상) 실패, 나중에 다시 시도: paymentId={}, transactionId={}", paymentId, transactionId, e);
            return false;
        }
        tx.executeWithoutResult(status -> {
            Long orderId = paymentRepository.findOrderIdById(paymentId);
            orderRepository.findByIdForUpdate(orderId);
            Payment payment = paymentRepository.findByIdForUpdate(paymentId).orElseThrow();
            if (payment.getStatus() == PaymentStatus.APPROVED) {   // 다른 경로가 먼저 취소했을 수 있다
                payment.cancel(LocalDateTime.now());
            }
        });
        return true;
    }

    private PaymentOutcome outcomeOf(Payment payment) {
        Order order = payment.getOrder();
        return new PaymentOutcome(payment.getId(), payment.getStatus(), order.getId(), order.getStatus());
    }

    private record Prepared(boolean alreadyExists, PaymentOutcome outcome, Long paymentId, int amount) {
        static Prepared existing(PaymentOutcome outcome) {
            return new Prepared(true, outcome, null, 0);
        }

        static Prepared created(Long paymentId, int amount) {
            return new Prepared(false, null, paymentId, amount);
        }
    }

    private record Settled(PaymentOutcome outcome, String compensateTransactionId) {
    }
}
