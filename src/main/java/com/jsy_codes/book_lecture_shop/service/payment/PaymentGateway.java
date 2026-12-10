package com.jsy_codes.book_lecture_shop.service.payment;

/**
 * 외부 결제사(PG)와의 경계. 지금은 FakePaymentGateway만 있고, 실제 PG는 같은 인터페이스에 어댑터로 붙인다.
 * 이 호출들은 DB 트랜잭션 밖에서 해야 한다(느린 외부 호출이 행 락과 커넥션을 붙잡지 않도록).
 */
public interface PaymentGateway {

    /**
     * 결제를 승인한다. PG도 같은 멱등성 키의 재요청에는 처음 결과를 돌려준다.
     *
     * @throws PaymentGatewayTimeoutException 응답을 못 받았다. 승인됐는지는 모른다.
     */
    PaymentResult approve(PaymentRequest request);

    /** 멱등성 키로 PG에 결과를 조회한다. 타임아웃 뒤 상태를 확정할 때 쓴다. 모르는 키면 NOT_FOUND. */
    PaymentResult find(String idempotencyKey);

    /** 승인된 결제를 취소한다 (보상). 이미 취소된 거래에 다시 호출해도 안전하다. */
    void cancel(String transactionId);

    record PaymentRequest(String idempotencyKey, Long orderId, int amount) {
    }

    enum Outcome { APPROVED, DECLINED, NOT_FOUND }

    /** amount: PG가 실제로 승인한 금액. 승인이 아니면 0이다. 요청 금액과 같은지 호출한 쪽이 확인한다. */
    record PaymentResult(Outcome outcome, String transactionId, String reason, int amount) {
        public static PaymentResult approved(String transactionId, int amount) {
            return new PaymentResult(Outcome.APPROVED, transactionId, null, amount);
        }

        public static PaymentResult declined(String reason) {
            return new PaymentResult(Outcome.DECLINED, null, reason, 0);
        }

        public static PaymentResult notFound() {
            return new PaymentResult(Outcome.NOT_FOUND, null, null, 0);
        }
    }
}
