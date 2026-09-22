-- V1: 기준(baseline) 스키마
-- Hibernate(ddl-auto: create)가 v0 엔티티로 만든 MySQL 스키마를 그대로 옮겼다.
-- 엔티티와 1:1로 맞아야 ddl-auto: validate 검사를 통과한다. 이 파일은 적용 후 수정하지 않는다.
-- 변경은 새 파일(V2__...)로 추가한다.

CREATE TABLE users (
    user_id           BIGINT       NOT NULL AUTO_INCREMENT,
    order_count       INT          NOT NULL,
    created_at        DATETIME(6)  NULL,
    area_code         VARCHAR(255) NULL,
    city              VARCHAR(255) NULL,
    country_code      VARCHAR(255) NULL,
    email             VARCHAR(255) NOT NULL,
    name              VARCHAR(255) NULL,
    password          VARCHAR(255) NOT NULL,
    street            VARCHAR(255) NULL,
    subscriber_number VARCHAR(255) NULL,
    zipcode           VARCHAR(255) NULL,
    role              ENUM('ADMIN','AUTHOR','USER') NULL,
    PRIMARY KEY (user_id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE item (
    item_id        BIGINT       NOT NULL,
    dtype          VARCHAR(31)  NOT NULL,
    name           VARCHAR(255) NULL,
    price          INT          NOT NULL,
    stock_quantity INT          NOT NULL,
    author_id      BIGINT       NULL,
    isbn           VARCHAR(255) NULL,
    PRIMARY KEY (item_id),
    CONSTRAINT fk_item_author FOREIGN KEY (author_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE course (
    id             BIGINT       NOT NULL,
    author_user_id BIGINT       NULL,
    created_at     DATETIME(6)  NULL,
    subtitle       VARCHAR(255) NULL,
    title          VARCHAR(255) NULL,
    category_type  ENUM('INFO_PROCESS','SQLD') NULL,
    description    LONGTEXT     NULL,
    status         ENUM('ARCHIVED','DRAFT','PUBLISHED') NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_course_author FOREIGN KEY (author_user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE course_episode (
    id               BIGINT       NOT NULL,
    course_id        BIGINT       NULL,
    title            VARCHAR(255) NULL,
    episode_order    INT          NOT NULL,
    youtube_url      VARCHAR(255) NULL,
    duration_seconds INT          NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_course_episode_course FOREIGN KEY (course_id) REFERENCES course (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE item_course (
    id            BIGINT NOT NULL,
    course_id     BIGINT NULL,
    item_item_id  BIGINT NULL,
    display_order INT    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_item_course_course FOREIGN KEY (course_id)    REFERENCES course (id),
    CONSTRAINT fk_item_course_item   FOREIGN KEY (item_item_id) REFERENCES item (item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE delivery (
    delivery_id BIGINT       NOT NULL,
    city        VARCHAR(255) NULL,
    street      VARCHAR(255) NULL,
    zipcode     VARCHAR(255) NULL,
    status      ENUM('COMP','READY') NULL,
    PRIMARY KEY (delivery_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE orders (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    user_user_id BIGINT      NULL,
    delivery_id  BIGINT      NULL,
    total_price  INT         NULL,
    order_date   DATETIME(6) NULL,
    status       ENUM('CANCEL','ORDER') NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_orders_delivery UNIQUE (delivery_id),
    CONSTRAINT fk_orders_user     FOREIGN KEY (user_user_id) REFERENCES users (user_id),
    CONSTRAINT fk_orders_delivery FOREIGN KEY (delivery_id)  REFERENCES delivery (delivery_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE order_item (
    order_item_id BIGINT NOT NULL,
    item_id       BIGINT NULL,
    order_id      BIGINT NULL,
    order_price   INT    NOT NULL,
    count         INT    NOT NULL,
    PRIMARY KEY (order_item_id),
    CONSTRAINT fk_order_item_item  FOREIGN KEY (item_id)  REFERENCES item (item_id),
    CONSTRAINT fk_order_item_order FOREIGN KEY (order_id) REFERENCES orders (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE post (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    writer_id  BIGINT       NULL,
    title      VARCHAR(255) NULL,
    content    VARCHAR(255) NULL,
    created_at DATETIME(6)  NULL,
    deleted_at DATETIME(6)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_post_writer FOREIGN KEY (writer_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE book_post (
    id             BIGINT       NOT NULL,
    -- BookPost.categoryType에 @Enumerated가 없어 숫자(ORDINAL)로 저장된다. 단계 2에서 STRING으로 바꾼다
    category_type  TINYINT      NULL,
    book_item_id   BIGINT       NULL,
    book_image_url VARCHAR(255) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_book_post_post FOREIGN KEY (id)           REFERENCES post (id),
    CONSTRAINT fk_book_post_book FOREIGN KEY (book_item_id) REFERENCES item (item_id),
    CONSTRAINT chk_book_post_category_type CHECK (category_type BETWEEN 0 AND 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE notice_post (
    id           BIGINT      NOT NULL,
    pinned       BIT(1)      NOT NULL,
    priority     INT         NOT NULL,
    visible_from DATETIME(6) NULL,
    visible_to   DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_notice_post_post FOREIGN KEY (id) REFERENCES post (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE qna_post (
    id             BIGINT      NOT NULL,
    secret         BIT(1)      NOT NULL,
    status         ENUM('ANSWERED','CLOSED','OPEN') NULL,
    answer_content LONGTEXT    NULL,
    answerer_id    BIGINT      NULL,
    answered_at    DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_qna_post_post     FOREIGN KEY (id)          REFERENCES post (id),
    CONSTRAINT fk_qna_post_answerer FOREIGN KEY (answerer_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE reviews (
    id           BIGINT      NOT NULL AUTO_INCREMENT,
    user_user_id BIGINT      NULL,
    product_type ENUM('BOOK','LECTURE') NULL,
    product_id   BIGINT      NULL,
    rating       INT         NULL,
    content      LONGTEXT    NULL,
    created_at   DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_reviews_user FOREIGN KEY (user_user_id) REFERENCES users (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- @GeneratedValue(AUTO)를 쓰는 엔티티는 MySQL에서 "<엔티티>_seq" 테이블로 ID를 발급한다.
-- 행이 없으면 Hibernate가 ID를 읽지 못하므로 시작값 1을 넣어 둔다.
CREATE TABLE item_seq           (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE course_seq         (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE course_episode_seq (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE item_course_seq    (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE delivery_seq       (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
CREATE TABLE order_item_seq     (next_val BIGINT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO item_seq           VALUES (1);
INSERT INTO course_seq         VALUES (1);
INSERT INTO course_episode_seq VALUES (1);
INSERT INTO item_course_seq    VALUES (1);
INSERT INTO delivery_seq       VALUES (1);
INSERT INTO order_item_seq     VALUES (1);
