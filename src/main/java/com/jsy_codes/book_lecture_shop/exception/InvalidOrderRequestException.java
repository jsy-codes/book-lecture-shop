package com.jsy_codes.book_lecture_shop.exception;

/** 주문 요청 값이 잘못됐을 때 던진다 (빈 주문, 0 이하 수량 등). 화면에서는 400으로 응답한다. */
public class InvalidOrderRequestException extends RuntimeException {

    public InvalidOrderRequestException(String message) {
        super(message);
    }
}
