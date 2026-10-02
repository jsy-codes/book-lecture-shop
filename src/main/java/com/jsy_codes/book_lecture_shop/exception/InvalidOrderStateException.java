package com.jsy_codes.book_lecture_shop.exception;

/** 현재 주문 상태에서 할 수 없는 동작을 요청했을 때 던진다 (예: 이미 취소된 주문의 재취소). 화면에서는 409로 응답한다. */
public class InvalidOrderStateException extends RuntimeException {

    public InvalidOrderStateException(String message) {
        super(message);
    }
}
