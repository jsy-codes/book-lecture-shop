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
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        Order order = orderRepository.findByIdForUpdate(payment.getOrder().getId());
        LocalDateTime now = LocalDateTime.now();

        if (result == null) {
            payment.markUnknown();
            return new Settled(outcomeOf(payment), null);
        }
        switch (result.outcome()) {
            case DECLINED -> payment.fail(result.reason(), now);
            case APPROVED -> {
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

    /** PG 승인을 취소하고 결제를 CANCELED로 만든다. PG 취소가 실패하면 APPROVED로 남겨 두고 로그를 남긴다. */
    private void compensate(Long paymentId, String transactionId, TransactionTemplate tx) {
        try {
            gateway.cancel(transactionId);
        } catch (RuntimeException e) {
            log.error("PG 승인 취소(보상) 실패: paymentId={}, transactionId={}", paymentId, transactionId, e);
            return;
        }
        tx.executeWithoutResult(status -> {
            Payment payment = paymentRepository.findById(paymentId).orElseThrow();
            payment.cancel(LocalDateTime.now());
        });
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
