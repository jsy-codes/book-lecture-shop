package com.jsy_codes.book_lecture_shop.domain.course;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.User;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

/**
 * 수강권: 어떤 회원이 어떤 강의를 볼 수 있는지를 명시적으로 저장한다. (ADR-0001)
 * (user, course)당 하나만 존재한다.
 */
@Entity
@Table(name = "enrollment",
        uniqueConstraints = @UniqueConstraint(name = "uk_enrollment_user_course", columnNames = {"user_id", "course_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Enrollment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "course_id")
    private Course course;

    /** 수강권을 열어준 구매 근거 (이관 데이터나 수동 부여는 비어 있을 수 있다) */
    @ManyToOne(fetch = LAZY)
    @JoinColumn(name = "order_item_id")
    private OrderItem sourceOrderItem;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EnrollmentStatus status;

    @Column(nullable = false)
    private LocalDateTime grantedAt;

    /** 비어 있으면 무기한 */
    private LocalDateTime expiresAt;

    private LocalDateTime revokedAt;

    //==생성 메서드==//
    public static Enrollment grant(User user, Course course, OrderItem sourceOrderItem, LocalDateTime now) {
        Enrollment enrollment = new Enrollment();
        enrollment.user = user;
        enrollment.course = course;
        enrollment.sourceOrderItem = sourceOrderItem;
        enrollment.status = EnrollmentStatus.ACTIVE;
        enrollment.grantedAt = now;
        return enrollment;
    }

    //==비즈니스 로직==//
    public void revoke(LocalDateTime now) {
        this.status = EnrollmentStatus.REVOKED;
        this.revokedAt = now;
    }

    /** 회수됐거나 만료된 수강권을 다시 구매했을 때 되살린다 */
    public void reactivate(OrderItem sourceOrderItem, LocalDateTime now) {
        this.status = EnrollmentStatus.ACTIVE;
        this.sourceOrderItem = sourceOrderItem;
        this.grantedAt = now;
        this.revokedAt = null;
    }

    /** 유효 상태이고 만료되지 않았는가 */
    public boolean isActive(LocalDateTime now) {
        return status == EnrollmentStatus.ACTIVE
                && (expiresAt == null || now.isBefore(expiresAt));
    }
}
