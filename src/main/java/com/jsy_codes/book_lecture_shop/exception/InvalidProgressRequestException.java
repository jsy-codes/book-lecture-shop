package com.jsy_codes.book_lecture_shop.exception;

/** 진도 저장 요청 값이 잘못됐을 때 던진다 (음수 위치 등). 400으로 응답한다. */
public class InvalidProgressRequestException extends RuntimeException {

    public InvalidProgressRequestException(String message) {
        super(message);
    }
}
