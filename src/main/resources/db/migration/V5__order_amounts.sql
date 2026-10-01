-- 주문 금액을 저장한다.
-- 지금까지 orders.total_price는 항상 NULL이었다(엔티티가 값을 채우지 않았고, 할인은 계산만 하고 버렸다).
--   total_price     : 할인 전 주문 상품 금액 합계
--   discount_amount : 적용된 할인 금액 (결제 금액 = total_price - discount_amount)

ALTER TABLE orders
    ADD COLUMN discount_amount INT NOT NULL DEFAULT 0;

-- 기존 주문은 주문 상품에서 합계를 다시 계산한다. 당시에는 할인이 적용되지 않았으므로 discount_amount는 0이다.
UPDATE orders o
SET o.total_price = COALESCE((SELECT SUM(oi.order_price * oi.count)
                              FROM order_item oi
                              WHERE oi.order_id = o.id), 0)
WHERE o.total_price IS NULL;

ALTER TABLE orders
    MODIFY COLUMN total_price INT NOT NULL;
