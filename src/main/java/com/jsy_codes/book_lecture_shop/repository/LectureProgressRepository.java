package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.course.LectureProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface LectureProgressRepository extends JpaRepository<LectureProgress, Long> {

    Optional<LectureProgress> findByUserIdAndEpisodeId(Long userId, Long episodeId);

    List<LectureProgress> findAllByUserIdAndCourseId(Long userId, Long courseId);

    /**
     * 진도 저장을 DB 한 문장으로 처리한다: 없으면 삽입, 있으면 위치와 갱신 시각을 덮어쓴다.
     * 완료 시각은 한 번 정해지면 바뀌지 않는다(coalesce). 같은 (회원, 에피소드)에 동시에 저장해도 유니크 키 위에서 직렬화된다.
     */
    @Modifying
    @Query(value = """
            insert into lecture_progress (user_id, course_id, episode_id, position_seconds, completed_at, updated_at)
            values (:userId, :courseId, :episodeId, :position, :completedAt, :now)
            on duplicate key update
              position_seconds = values(position_seconds),
              completed_at     = coalesce(completed_at, values(completed_at)),
              updated_at       = values(updated_at)
            """, nativeQuery = true)
    void upsert(@Param("userId") Long userId, @Param("courseId") Long courseId, @Param("episodeId") Long episodeId,
                @Param("position") int position, @Param("completedAt") LocalDateTime completedAt,
                @Param("now") LocalDateTime now);
}
