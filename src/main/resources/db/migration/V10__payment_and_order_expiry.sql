-- V10: 결제 도입 준비 (ADR-0003)
-- 1) 주문 만료 시각과 EXPIRED 상태, 2) 결제 테이블.
-- 이 마이그레이션은 스키마만 준비한다. 주문 흐름은 이후 커밋에서 바꾼다.

ALTER TABLE orders ADD COLUMN expires_at DATETIME(6) NULL;
ALTER TABLE orders MODIFY status ENUM('CANCELED','EXPIRED','PAID','PENDING_PAYMENT') NOT NULL;

-- idempotency_key 유니크: 같은 키의 결제 요청은 한 번만 만들어진다 (더블클릭, 재전송 방어)
CREATE TABLE payment (
    id                BIGINT       NOT NULL AUTO_INCREMENT,
    order_id          BIGINT       NOT NULL,
    idempotency_key   VARCHAR(100) NOT NULL,
    amount            INT          NOT NULL,
    status            ENUM('APPROVED','CANCELED','FAILED','REQUESTED','UNKNOWN') NOT NULL,
    pg_transaction_id VARCHAR(100) NULL,
    failure_reason    VARCHAR(255) NULL,
    requested_at      DATETIME(6)  NOT NULL,
    completed_at      DATETIME(6)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_payment_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_payment_order FOREIGN KEY (order_id) REFERENCES orders (id),
    INDEX idx_payment_status_requested_at (status, requested_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
