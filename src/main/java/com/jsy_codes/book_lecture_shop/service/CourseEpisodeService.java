package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.course.Course;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.repository.CourseEpisodeRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class CourseEpisodeService {

    private final CourseService courseService;
    private final CourseEpisodeRepository episodeRepository;

    /** 사용자 요청용 회차 추가. requesterId가 강의 작성자가 아니면 AccessDeniedException(403). */
    public CourseEpisode addEpisode(Long courseId, Long requesterId, String title, int order, String youtubeUrl) {
        Course course = courseService.getOwnedCourse(courseId, requesterId);
        return episodeRepository.save(CourseEpisode.create(course, title, order, youtubeUrl));
    }

    /** 내부(시드, 테스트)용. 소유자를 확인하지 않는다. */
    public CourseEpisode addEpisode(Long courseId, String title, int order, String youtubeUrl) {
        Course course = courseService.getCourse(courseId);
        return episodeRepository.save(CourseEpisode.create(course, title, order, youtubeUrl));
    }

    public List<CourseEpisode> getEpisodes(Long courseId) {
        return episodeRepository.findByCourseIdOrderByEpisodeOrderAsc(courseId);
    }
    public CourseEpisode findByIdAndCourseId(Long courseId,Long episodeId) {
        // 리포지토리의 인자 순서는 (episodeId, courseId)다
        return episodeRepository.findByIdAndCourseId(episodeId, courseId)
                .orElseThrow(() -> new ResourceNotFoundException("회차", episodeId));
    }

}
