-- 만료 작업이 "결제 대기이면서 기한이 지난 주문"을 찾는 조회용 인덱스
CREATE INDEX idx_orders_status_expires_at ON orders (status, expires_at);
