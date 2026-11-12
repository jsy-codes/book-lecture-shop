-- 수강 진도: (회원, 에피소드)당 한 행. 마지막 재생 위치와 완료 시각을 저장한다.
-- PK는 AUTO_INCREMENT로 둔다(ID 시퀀스 테이블을 쓰지 않는다. ADR-0002).
CREATE TABLE lecture_progress (
    id               BIGINT      NOT NULL AUTO_INCREMENT,
    user_id          BIGINT      NOT NULL,
    course_id        BIGINT      NOT NULL,
    episode_id       BIGINT      NOT NULL,
    position_seconds INT         NOT NULL,
    completed_at     DATETIME(6) NULL,
    updated_at       DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_lecture_progress_user_episode UNIQUE (user_id, episode_id),
    CONSTRAINT fk_lecture_progress_user    FOREIGN KEY (user_id)    REFERENCES users (user_id),
    CONSTRAINT fk_lecture_progress_course  FOREIGN KEY (course_id)  REFERENCES course (id),
    CONSTRAINT fk_lecture_progress_episode FOREIGN KEY (episode_id) REFERENCES course_episode (id),
    CONSTRAINT chk_lecture_progress_position CHECK (position_seconds >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- "내가 이 강의에서 어디까지 봤나" (강의 단위 진도 조회)
CREATE INDEX idx_lecture_progress_user_course ON lecture_progress (user_id, course_id);
