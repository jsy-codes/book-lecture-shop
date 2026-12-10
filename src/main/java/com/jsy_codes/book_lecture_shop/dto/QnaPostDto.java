package com.jsy_codes.book_lecture_shop.dto;

import lombok.Getter;
import lombok.Setter;

/**
 * 질문 작성 폼 값. 상태(status)와 작성자는 받지 않는다:
 * 새 질문은 항상 OPEN이고 작성자는 로그인 사용자다.
 */
@Getter
@Setter
public class QnaPostDto {
    private String title;
    private String content;
    private boolean secret;
}
