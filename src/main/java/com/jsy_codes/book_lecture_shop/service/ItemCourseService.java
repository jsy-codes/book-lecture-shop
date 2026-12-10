package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.ItemCourse;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ItemCourseService {
    private final ItemCourseRepository itemCourseRepository;
    private final CourseRepository courseRepository;
    private final ItemRepository itemRepository;

    /** 내부(시드, 테스트)용. 소유자를 확인하지 않는다. 사용자 요청에는 assignOwnBooksToCourse를 쓴다. */
    @Transactional
    public void assignBooksToCourse(Long courseId, List<Long> bookIds) {
        Course course = courseRepository.findById(courseId)
                .orElseThrow(() -> new ResourceNotFoundException("강의", courseId));
        int order = 1;
        for (Long bookId : bookIds) {
            Item item = itemRepository.findById(bookId)
                    .orElseThrow(() -> new ResourceNotFoundException("상품", bookId));
            ItemCourse itemCourse = ItemCourse.create(course, item, order++);
            itemCourseRepository.save(itemCourse);

        }
    }

    /**
     * 사용자 요청용. 연결할 상품이 모두 authorId 본인의 도서여야 한다.
     * 남의 도서나 도서가 아닌 상품이 하나라도 있으면 아무것도 저장하지 않고 AccessDeniedException(403)을 던진다.
     * bookIds가 비어 있거나 null이면 연결하지 않는다(폼에서 도서를 고르지 않은 경우).
     */
    @Transactional
    public void assignOwnBooksToCourse(Course course, Long authorId, List<Long> bookIds) {
        if (bookIds == null || bookIds.isEmpty()) {
            return;
        }
        List<Item> items = bookIds.stream()
                .map(bookId -> itemRepository.findById(bookId)
                        .orElseThrow(() -> new ResourceNotFoundException("상품", bookId)))
                .toList();
        for (Item item : items) {
            if (!(item instanceof Book book) || book.getAuthor() == null
                    || !book.getAuthor().getId().equals(authorId)) {
                throw new AccessDeniedException("본인의 도서만 강의에 연결할 수 있습니다.");
            }
        }
        int order = 1;
        for (Item item : items) {
            itemCourseRepository.save(ItemCourse.create(course, item, order++));
        }
    }
}
