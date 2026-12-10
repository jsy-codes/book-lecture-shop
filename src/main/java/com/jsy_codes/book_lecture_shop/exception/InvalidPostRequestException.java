package com.jsy_codes.book_lecture_shop.exception;

/** 게시글(QnA, 공지) 요청 값이 잘못됐을 때 던진다 (빈 제목, 빈 답변 등). 화면에서는 400으로 응답한다. */
public class InvalidPostRequestException extends RuntimeException {

    public InvalidPostRequestException(String message) {
        super(message);
    }
}
