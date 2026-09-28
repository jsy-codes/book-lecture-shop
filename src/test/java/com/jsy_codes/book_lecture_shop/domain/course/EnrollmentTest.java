package com.jsy_codes.book_lecture_shop.domain.course;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 스프링 없이 도메인 규칙만 확인하는 단위 테스트 (빠르다) */
class EnrollmentTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 28, 12, 0);

    private Enrollment newEnrollment() {
        User user = User.builder().email("u@test.com").password("pw").build();
        Course course = Course.create(user, "SQLD 기초", "부제", "설명", CategoryType.SQLD);
        return Enrollment.grant(user, course, null, NOW);
    }

    @Test
    @DisplayName("부여하면 유효 상태이고 부여 시각이 기록된다")
    void grantedEnrollmentIsActive() {
        Enrollment enrollment = newEnrollment();

        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
        assertThat(enrollment.getGrantedAt()).isEqualTo(NOW);
        assertThat(enrollment.isActive(NOW)).isTrue();
    }

    @Test
    @DisplayName("회수하면 유효하지 않고 회수 시각이 기록된다")
    void revokedEnrollmentIsNotActive() {
        Enrollment enrollment = newEnrollment();

        enrollment.revoke(NOW.plusDays(1));

        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.REVOKED);
        assertThat(enrollment.getRevokedAt()).isEqualTo(NOW.plusDays(1));
        assertThat(enrollment.isActive(NOW.plusDays(1))).isFalse();
    }

    @Test
    @DisplayName("만료 시각이 지나면 상태가 ACTIVE여도 유효하지 않다")
    void expiredEnrollmentIsNotActive() {
        Enrollment enrollment = newEnrollment();
        ReflectionTestUtils.setField(enrollment, "expiresAt", NOW.plusDays(30));

        assertThat(enrollment.isActive(NOW.plusDays(29))).isTrue();
        assertThat(enrollment.isActive(NOW.plusDays(30))).isFalse();
        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
    }

    @Test
    @DisplayName("회수된 수강권을 다시 구매하면 되살아나고 회수 시각이 지워진다")
    void revokedEnrollmentCanBeReactivated() {
        Enrollment enrollment = newEnrollment();
        enrollment.revoke(NOW.plusDays(1));

        enrollment.reactivate(null, NOW.plusDays(2));

        assertThat(enrollment.getStatus()).isEqualTo(EnrollmentStatus.ACTIVE);
        assertThat(enrollment.getRevokedAt()).isNull();
        assertThat(enrollment.getGrantedAt()).isEqualTo(NOW.plusDays(2));
        assertThat(enrollment.isActive(NOW.plusDays(2))).isTrue();
    }

    @Test
    @DisplayName("만료 시각이 없으면 무기한 유효하다")
    void enrollmentWithoutExpiryNeverExpires() {
        Enrollment enrollment = newEnrollment();

        assertThat(enrollment.isActive(NOW.plusYears(100))).isTrue();
    }
}
