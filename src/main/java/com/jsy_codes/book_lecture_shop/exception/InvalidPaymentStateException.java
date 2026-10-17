package com.jsy_codes.book_lecture_shop.exception;

/** 결제 상태 전이 규칙에 어긋나는 요청 */
public class InvalidPaymentStateException extends RuntimeException {

    public InvalidPaymentStateException(String message) {
        super(message);
    }
}
