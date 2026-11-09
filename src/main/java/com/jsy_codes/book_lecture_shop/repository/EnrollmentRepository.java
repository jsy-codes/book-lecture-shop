package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.course.Enrollment;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {

    Optional<Enrollment> findByUserIdAndCourseId(Long userId, Long courseId);

    /**
     * 회수 판단 전에 수강권 행을 잠근다. 같은 (회원, 강의)를 회수하려는 다른 취소는 여기서 한 줄로 선다.
     * 잠금 읽기라서 앞선 취소가 커밋한 최신 상태를 본다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Enrollment e where e.user.id = :userId and e.course.id = :courseId")
    Optional<Enrollment> findForUpdate(@Param("userId") Long userId, @Param("courseId") Long courseId);

    /**
     * 수강권 부여를 DB 한 문장으로 처리한다.
     * 없으면 삽입, 회수/만료된 수강권이면 되살리고, 이미 유효하면 그대로 둔다.
     * "조회 후 삽입"으로 나누면 같은 회원이 같은 강의를 열어주는 주문 둘을 동시에 결제할 때
     * 둘 다 "없다"고 보고 삽입해 유니크 제약(uk_enrollment_user_course) 위반으로 결제 트랜잭션이 실패한다.
     * ON DUPLICATE KEY UPDATE의 대입은 왼쪽부터 평가되므로, 조건에 쓰는 status는 맨 마지막에 바꾼다.
     */
    @Modifying
    @Query(value = """
            insert into enrollment (user_id, course_id, order_item_id, status, granted_at)
            values (:userId, :courseId, :orderItemId, 'ACTIVE', :now)
            on duplicate key update
              order_item_id = if(status = 'ACTIVE' and (expires_at is null or expires_at > :now), order_item_id, values(order_item_id)),
              granted_at    = if(status = 'ACTIVE' and (expires_at is null or expires_at > :now), granted_at, values(granted_at)),
              revoked_at    = if(status = 'ACTIVE' and (expires_at is null or expires_at > :now), revoked_at, null),
              status        = 'ACTIVE'
            """, nativeQuery = true)
    void grant(@Param("userId") Long userId, @Param("courseId") Long courseId,
               @Param("orderItemId") Long orderItemId, @Param("now") LocalDateTime now);

    /** 유효(ACTIVE)하고 만료되지 않은 수강권이 있는가. (user_id, course_id) 유니크 인덱스로 조회한다 */
    @Query("select count(e) > 0 from Enrollment e" +
            " where e.user.id = :userId and e.course.id = :courseId" +
            " and e.status = com.jsy_codes.book_lecture_shop.domain.course.EnrollmentStatus.ACTIVE" +
            " and (e.expiresAt is null or e.expiresAt > :now)")
    boolean existsActive(Long userId, Long courseId, LocalDateTime now);
}
