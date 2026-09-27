package com.jsy_codes.book_lecture_shop.domain.course;

/**
 * 수강권 상태. 만료는 저장하지 않고 expiresAt과 현재 시각으로 판단한다
 * (저장된 상태가 시간이 지나도 낡지 않게 하기 위해).
 */
public enum EnrollmentStatus {
    ACTIVE,   // 유효
    REVOKED   // 회수됨 (주문 취소 등)
}
