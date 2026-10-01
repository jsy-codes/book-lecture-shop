package com.jsy_codes.book_lecture_shop.exception;

/**
 * 요청한 대상(상품, 강의, 회차, 주문 등)이 없을 때 던진다. 화면에서는 404로 응답한다.
 * IllegalArgumentException/RuntimeException을 그대로 던지면 500이 되어
 * "서버 오류"와 "없는 것을 달라고 한 요청"을 구분할 수 없다.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String resource, Object id) {
        super(resource + "을(를) 찾을 수 없습니다. id=" + id);
    }
}
