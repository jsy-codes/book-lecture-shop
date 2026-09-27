-- V2: 수강권 테이블 (ADR-0001)
-- (user_id, course_id) 유니크: 같은 강의를 열어주는 책을 여러 번 사도 수강권은 하나다.
-- order_item_id는 수강권을 열어준 구매 근거이며, 이관/수동 부여 데이터를 위해 비어 있을 수 있다.

CREATE TABLE enrollment (
    id            BIGINT      NOT NULL AUTO_INCREMENT,
    user_id       BIGINT      NOT NULL,
    course_id     BIGINT      NOT NULL,
    order_item_id BIGINT      NULL,
    status        ENUM('ACTIVE','REVOKED') NOT NULL,
    granted_at    DATETIME(6) NOT NULL,
    expires_at    DATETIME(6) NULL,
    revoked_at    DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_enrollment_user_course UNIQUE (user_id, course_id),
    CONSTRAINT fk_enrollment_user       FOREIGN KEY (user_id)       REFERENCES users (user_id),
    CONSTRAINT fk_enrollment_course     FOREIGN KEY (course_id)     REFERENCES course (id),
    CONSTRAINT fk_enrollment_order_item FOREIGN KEY (order_item_id) REFERENCES order_item (order_item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
