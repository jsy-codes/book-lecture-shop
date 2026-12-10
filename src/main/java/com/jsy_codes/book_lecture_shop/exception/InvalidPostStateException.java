package com.jsy_codes.book_lecture_shop.exception;

/** 현재 게시글 상태에서 할 수 없는 동작을 요청했을 때 던진다 (예: 종료된 질문에 답변). 화면에서는 409로 응답한다. */
public class InvalidPostStateException extends RuntimeException {

    public InvalidPostStateException(String message) {
        super(message);
    }
}
