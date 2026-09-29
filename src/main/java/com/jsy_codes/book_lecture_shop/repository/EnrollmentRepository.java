package com.jsy_codes.book_lecture_shop.repository;

import com.jsy_codes.book_lecture_shop.domain.course.Enrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;

@Repository
public interface EnrollmentRepository extends JpaRepository<Enrollment, Long> {

    Optional<Enrollment> findByUserIdAndCourseId(Long userId, Long courseId);

    /** 유효(ACTIVE)하고 만료되지 않은 수강권이 있는가. (user_id, course_id) 유니크 인덱스로 조회한다 */
    @Query("select count(e) > 0 from Enrollment e" +
            " where e.user.id = :userId and e.course.id = :courseId" +
            " and e.status = com.jsy_codes.book_lecture_shop.domain.course.EnrollmentStatus.ACTIVE" +
            " and (e.expiresAt is null or e.expiresAt > :now)")
    boolean existsActive(Long userId, Long courseId, LocalDateTime now);
}
