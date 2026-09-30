-- BookPost.categoryType: 숫자(ORDINAL) 저장 -> 문자열(STRING, MySQL ENUM) 저장
--
-- 기존 값 매핑 (CategoryType 선언 순서 기준): 0 = INFO_PROCESS, 1 = SQLD, NULL = NULL
-- enum 순서가 바뀌거나 중간에 값이 추가돼도 데이터가 깨지지 않게 하려는 전환이다.
--
-- 순서: 새 컬럼 추가 -> 값 변환 -> 옛 컬럼 삭제 -> 이름 변경
-- (MySQL DDL은 트랜잭션이 되지 않으므로, 한 번에 컬럼 타입만 바꾸지 않고 값 변환을 중간에 끼운다)

ALTER TABLE book_post DROP CHECK chk_book_post_category_type;

ALTER TABLE book_post
    ADD COLUMN category_type_new ENUM('INFO_PROCESS', 'SQLD') NULL;

UPDATE book_post
SET category_type_new = CASE category_type
                            WHEN 0 THEN 'INFO_PROCESS'
                            WHEN 1 THEN 'SQLD'
                            ELSE NULL
    END;

ALTER TABLE book_post DROP COLUMN category_type;

ALTER TABLE book_post
    CHANGE COLUMN category_type_new category_type ENUM('INFO_PROCESS', 'SQLD') NULL;
