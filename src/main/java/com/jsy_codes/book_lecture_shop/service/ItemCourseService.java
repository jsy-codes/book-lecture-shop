package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.ItemCourse;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.repository.*;
import lombok.RequiredArgsConstructor;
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
}
