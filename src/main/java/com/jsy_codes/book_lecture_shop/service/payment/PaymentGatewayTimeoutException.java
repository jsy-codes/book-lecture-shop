package com.jsy_codes.book_lecture_shop.service.payment;

/** PG 응답을 받지 못했다. 요청이 처리됐는지 알 수 없으므로 실패로 단정하면 안 된다. */
public class PaymentGatewayTimeoutException extends RuntimeException {

    public PaymentGatewayTimeoutException(String message) {
        super(message);
    }
}
