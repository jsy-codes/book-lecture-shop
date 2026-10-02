-- 주문 상태 모델 변경
--   ORDER  -> PAID              (지금까지는 결제 개념 없이 주문 즉시 확정이었다)
--   CANCEL -> CANCELED
--   신규   : PENDING_PAYMENT    (4단계 결제 도입 시 사용)
--
-- 순서: 새 컬럼 추가 -> 값 변환 -> 옛 컬럼 삭제 -> 이름 변경 (V4와 같은 방식)
-- 매핑되지 않는 값(NULL 등)이 있으면 마지막 NOT NULL 단계에서 실패한다. 잘못된 상태로 조용히 넘어가는 것보다 낫다.

ALTER TABLE orders
    ADD COLUMN status_new ENUM('CANCELED', 'PAID', 'PENDING_PAYMENT') NULL;

UPDATE orders
SET status_new = CASE status
                     WHEN 'ORDER' THEN 'PAID'
                     WHEN 'CANCEL' THEN 'CANCELED'
    END;

ALTER TABLE orders DROP COLUMN status;

ALTER TABLE orders
    CHANGE COLUMN status_new status ENUM('CANCELED', 'PAID', 'PENDING_PAYMENT') NOT NULL;
