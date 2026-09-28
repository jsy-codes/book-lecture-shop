-- V3: 기존 주문을 수강권으로 이관 (ADR-0001)
-- 규칙: 유효한 주문(status = 'ORDER')에 담긴 책이 강의에 연결돼 있으면, 주문자에게 그 강의의 수강권을 부여한다.
-- 같은 (회원, 강의)가 여러 주문에 걸쳐 있으면 하나만 만들고, 가장 오래된 주문을 근거로 삼는다.
-- NOT EXISTS 덕분에 이미 수강권이 있는 조합은 건너뛰므로 여러 번 실행해도 결과가 같다.

INSERT INTO enrollment (user_id, course_id, order_item_id, status, granted_at)
SELECT o.user_user_id,
       ic.course_id,
       MIN(oi.order_item_id),
       'ACTIVE',
       COALESCE(MIN(o.order_date), NOW(6))
FROM orders o
         JOIN order_item oi ON oi.order_id = o.id
         JOIN item_course ic ON ic.item_item_id = oi.item_id
WHERE o.status = 'ORDER'
  AND o.user_user_id IS NOT NULL
  AND ic.course_id IS NOT NULL
  AND NOT EXISTS (SELECT 1
                  FROM enrollment e
                  WHERE e.user_id = o.user_user_id
                    AND e.course_id = ic.course_id)
GROUP BY o.user_user_id, ic.course_id;
