-- 주문 경로(delivery, order_item)의 ID 발급을 "<엔티티>_seq 테이블"에서 AUTO_INCREMENT로 바꾼다.
--
-- 이유: Hibernate의 테이블 시퀀스는 다음 ID 구간(50개)을 받으려고 "현재 트랜잭션과 별개의 커넥션"을 하나 더 빌린다.
-- 주문 트랜잭션 N개가 각자 커넥션을 쥔 채 같은 시점에 두 번째 커넥션을 요구하면(N >= 풀 크기)
-- 풀이 고갈되어 아무도 진행하지 못하고 커넥션 대기 한도(30초)가 지나서야 실패한다. (ADR-0002 참고)
-- AUTO_INCREMENT는 같은 커넥션에서 INSERT와 함께 ID를 받으므로 이 문제가 없다.
--
-- MODIFY는 MySQL이 기존 행의 최대 ID + 1부터 이어서 발급하게 한다. 더 이상 쓰지 않는 *_seq 테이블은 지운다.
-- MySQL은 다른 테이블의 FK가 참조하는 컬럼을 바꾸지 못하므로("Cannot change column ... used in a foreign key constraint"),
-- 참조하는 FK를 먼저 지우고, 컬럼을 바꾼 뒤, 같은 이름과 정의로 다시 만든다.
ALTER TABLE orders     DROP FOREIGN KEY fk_orders_delivery;
ALTER TABLE enrollment DROP FOREIGN KEY fk_enrollment_order_item;

ALTER TABLE delivery   MODIFY delivery_id   BIGINT NOT NULL AUTO_INCREMENT;
ALTER TABLE order_item MODIFY order_item_id BIGINT NOT NULL AUTO_INCREMENT;

ALTER TABLE orders     ADD CONSTRAINT fk_orders_delivery        FOREIGN KEY (delivery_id)   REFERENCES delivery (delivery_id);
ALTER TABLE enrollment ADD CONSTRAINT fk_enrollment_order_item  FOREIGN KEY (order_item_id) REFERENCES order_item (order_item_id);

DROP TABLE delivery_seq;
DROP TABLE order_item_seq;
