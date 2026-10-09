-- 재고 동시성 제어(낙관적 락)용 버전 컬럼. 기존 행은 0에서 시작한다.
ALTER TABLE item ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
