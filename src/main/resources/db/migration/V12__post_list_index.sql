-- 도서 글 목록: "삭제되지 않은 글을 최신순으로"를 인덱스로 읽는다 (post 전체 스캔과 filesort 제거)
-- InnoDB 보조 인덱스는 끝에 PK(id)를 포함하므로 (deleted_at, created_at, id) 순서로 정렬된다.
CREATE INDEX idx_post_deleted_at_created_at ON post (deleted_at, created_at);
