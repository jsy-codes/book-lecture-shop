package com.jsy_codes.book_lecture_shop.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 진도 여러 건을 한 문장(여러 행 insert ... on duplicate key update)으로 저장한다.
 * 저장 1건마다 커밋(로그 디스크 쓰기)을 하는 대신 여러 건을 한 번에 커밋하기 위한 경로다.
 * 같은 키가 한 문장에 여러 번 있으면 뒤의 행이 이긴다.
 */
@Repository
@RequiredArgsConstructor
public class LectureProgressBulkRepository {

    /** 한 문장에 넣는 최대 행 수. 너무 크면 SQL 문이 커지고 잠금을 오래 쥔다. */
    static final int MAX_ROWS_PER_STATEMENT = 500;

    private static final String HEAD = "insert into lecture_progress "
            + "(user_id, course_id, episode_id, position_seconds, completed_at, updated_at) values ";
    private static final String ROW = "(?, ?, ?, ?, ?, ?)";
    /**
     * 갱신 시각이 더 오래된 값은 위치를 덮어쓰지 못한다(늦게 도착한 오래된 저장이 최신 위치를 되돌리지 않게).
     * 대입은 왼쪽부터 평가되므로 비교에 쓰는 updated_at은 맨 마지막에 바꾼다. 완료 시각은 한 번 정해지면 유지된다.
     */
    private static final String TAIL = " on duplicate key update "
            + "position_seconds = if(values(updated_at) >= updated_at, values(position_seconds), position_seconds), "
            + "completed_at = coalesce(completed_at, values(completed_at)), "
            + "updated_at = greatest(updated_at, values(updated_at))";

    private final JdbcTemplate jdbc;

    /** 저장할 진도 한 건 */
    public record Write(Long userId, Long courseId, Long episodeId, int positionSeconds,
                        LocalDateTime completedAt, LocalDateTime updatedAt) {
    }

    /** 한 번에 최대 {@value #MAX_ROWS_PER_STATEMENT}행씩 나눠서 저장한다. 호출하는 쪽의 트랜잭션 안에서 실행된다. */
    public void upsertAll(List<Write> writes) {
        for (int from = 0; from < writes.size(); from += MAX_ROWS_PER_STATEMENT) {
            List<Write> chunk = writes.subList(from, Math.min(from + MAX_ROWS_PER_STATEMENT, writes.size()));
            StringBuilder sql = new StringBuilder(HEAD);
            List<Object> args = new ArrayList<>(chunk.size() * 6);
            for (int i = 0; i < chunk.size(); i++) {
                sql.append(i == 0 ? "" : ", ").append(ROW);
                Write w = chunk.get(i);
                args.add(w.userId());
                args.add(w.courseId());
                args.add(w.episodeId());
                args.add(w.positionSeconds());
                args.add(w.completedAt());
                args.add(w.updatedAt());
            }
            sql.append(TAIL);
            jdbc.update(sql.toString(), args.toArray());
        }
    }
}
