-- 장바구니: 회원이 담아둔 상품과 수량.
-- 별도 Cart 테이블 없이 (회원, 상품)당 한 줄로 저장한다. 같은 상품을 다시 담으면 수량이 늘어난다.
-- 장바구니는 "주문하기 전 임시 상태"이므로 가격은 저장하지 않고 주문 시점의 상품 가격을 쓴다.

CREATE TABLE cart_item (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    user_id    BIGINT      NOT NULL,
    item_id    BIGINT      NOT NULL,
    quantity   INT         NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_cart_item_user_item UNIQUE (user_id, item_id),
    CONSTRAINT fk_cart_item_user      FOREIGN KEY (user_id) REFERENCES users (user_id),
    CONSTRAINT fk_cart_item_item      FOREIGN KEY (item_id) REFERENCES item (item_id),
    CONSTRAINT chk_cart_item_quantity CHECK (quantity > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
