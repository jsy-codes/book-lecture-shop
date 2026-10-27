package com.jsy_codes.book_lecture_shop.repository;

import java.time.LocalDateTime;

/**
 * keyset 페이징의 위치 표시: 앞 페이지의 마지막 글의 (작성 시각, id).
 * 정렬이 (created_at desc, id desc)이므로 "이 글보다 뒤"는 정확히 이 두 값으로 정해진다.
 * 같은 시각에 만든 글이 있어도 id가 순서를 가르므로 중복되거나 빠지지 않는다.
 */
public record BookPostCursor(LocalDateTime createdAt, Long id) {

    public static BookPostCursor of(BookPostListRow last) {
        return new BookPostCursor(last.createdAt(), last.id());
    }

    /** URL에 담는 문자열: {작성 시각}_{id} */
    public String encode() {
        return createdAt + "_" + id;
    }

    /** 비었거나 형식이 틀리면 null(첫 페이지)을 돌려준다. */
    public static BookPostCursor parseOrNull(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        int sep = text.lastIndexOf('_');
        if (sep < 0) {
            return null;
        }
        try {
            return new BookPostCursor(LocalDateTime.parse(text.substring(0, sep)), Long.parseLong(text.substring(sep + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
