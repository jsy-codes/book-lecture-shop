package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.Enrollment;
import com.jsy_codes.book_lecture_shop.domain.course.EnrollmentStatus;
import com.jsy_codes.book_lecture_shop.repository.EnrollmentRepository;
import com.jsy_codes.book_lecture_shop.repository.ItemCourseRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 수강권 부여/회수 (ADR-0001).
 * 주문 처리와 같은 트랜잭션에서 호출되어, 주문과 수강권이 함께 성공하거나 함께 실패한다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class EnrollmentService {

    private final EnrollmentRepository enrollmentRepository;
    private final ItemCourseRepository itemCourseRepository;
    private final OrderRepository orderRepository;

    /** 이 회원이 이 강의를 볼 수 있는가 (유효하고 만료되지 않은 수강권이 있는가) */
    @Transactional(readOnly = true)
    public boolean hasAccess(Long userId, Long courseId) {
        return enrollmentRepository.existsActive(userId, courseId, LocalDateTime.now());
    }

    /**
     * 주문에 담긴 책과 연결된 강의의 수강권을 부여한다.
     * 이미 유효한 수강권이 있으면 그대로 두고(재시도에 안전), 회수/만료된 수강권은 되살린다.
     */
    public void grantForOrder(Order order) {
        LocalDateTime now = LocalDateTime.now();
        User user = order.getUser();

        for (OrderItem orderItem : order.getOrderItems()) {
            for (Course course : itemCourseRepository.findCoursesByItemId(orderItem.getItem().getId())) {
                Optional<Enrollment> existing = enrollmentRepository.findByUserIdAndCourseId(user.getId(), course.getId());
                if (existing.isEmpty()) {
                    enrollmentRepository.save(Enrollment.grant(user, course, orderItem, now));
                } else if (!existing.get().isActive(now)) {
                    existing.get().reactivate(orderItem, now);
                }
            }
        }
    }

    /**
     * 취소된 주문이 열어준 수강권을 회수한다.
     * 같은 강의를 열어주는 다른 유효한 구매가 남아 있으면 회수하지 않는다.
     * 이 메서드는 주문이 CANCEL 상태로 바뀐 뒤에 호출해야 한다
     * (조회 쿼리 직전에 변경 사항이 DB로 반영(flush)되어 취소된 주문이 유효 구매에서 빠진다).
     */
    public void revokeForCancelledOrder(Order order) {
        LocalDateTime now = LocalDateTime.now();
        Long userId = order.getUser().getId();

        for (OrderItem orderItem : order.getOrderItems()) {
            for (Course course : itemCourseRepository.findCoursesByItemId(orderItem.getItem().getId())) {
                enrollmentRepository.findByUserIdAndCourseId(userId, course.getId())
                        .filter(enrollment -> enrollment.getStatus() == EnrollmentStatus.ACTIVE)
                        .ifPresent(enrollment -> {
                            List<Long> itemIds = itemCourseRepository.findItemIdsByCourseId(course.getId());
                            if (!orderRepository.existsByUserIdAndCourseId(userId, itemIds)) {
                                enrollment.revoke(now);
                            }
                        });
            }
        }
    }
}
