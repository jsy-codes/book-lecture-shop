package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.CourseRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class CourseService {

    private final CourseRepository courseRepository;
    private final ItemCourseService itemCourseService;

    public Course createCourse(User author, String title, String subtitle, String description, CategoryType category) {
        Course course = Course.create(author, title, subtitle, description,category);
        return courseRepository.save(course);
    }

    public Course getCourse(Long id) {
        return courseRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("강의", id));
    }

    /**
     * 강의를 만들고 도서를 연결한다. 연결할 도서는 모두 작성자 본인의 도서여야 한다.
     * 한 트랜잭션이라 도서 검사에서 거부되면 강의도 만들어지지 않는다.
     */
    public Course createCourseWithOwnBooks(User author, String title, String subtitle, String description,
                                           CategoryType category, List<Long> bookIds) {
        Course course = createCourse(author, title, subtitle, description, category);
        itemCourseService.assignOwnBooksToCourse(course, author.getId(), bookIds);
        return course;
    }

    /**
     * 강의 관리용 조회. requesterId가 강의 작성자와 같아야 한다(null이면 거부).
     * 주문 취소와 같은 방식으로, 남의 강의면 AccessDeniedException(403)을 던진다.
     */
    public Course getOwnedCourse(Long courseId, Long requesterId) {
        Course course = getCourse(courseId);
        if (requesterId == null || !course.getAuthor().getId().equals(requesterId)) {
            throw new AccessDeniedException("본인의 강의만 관리할 수 있습니다.");
        }
        return course;
    }

    /** 사용자 요청용 공개. requesterId가 강의 작성자가 아니면 AccessDeniedException(403). */
    public void publish(Long courseId, Long requesterId) {
        getOwnedCourse(courseId, requesterId).publish();
    }

    /** 내부(시드, 테스트)용. 소유자를 확인하지 않는다. */
    public void publish(Long courseId) {
        getCourse(courseId).publish();
    }

    public List<Course> getByAuthorId(Long id) {
        return courseRepository.findByAuthorId(id);
    }

    public List<Course> findCourses() {
        return courseRepository.findAll();
    }


    public List<Course> getCourseList(CategoryType categoryType) {
        if(categoryType == null){
            return courseRepository.findAll();
        }
        return courseRepository.findByCategoryType(categoryType);
    }
}
