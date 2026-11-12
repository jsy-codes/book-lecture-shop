package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.exception.InvalidProgressRequestException;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/**
 * 수강 진도 저장/조회. 수강권(유효한 Enrollment)이 있는 회원만 자기 진도를 쓰고 읽을 수 있다.
 * 완료 규칙: 플레이어가 끝났다고 알리거나(ended), 에피소드 길이를 알 때 90% 이상 봤으면 완료다. 완료는 되돌아가지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class LectureProgressService {

    static final double COMPLETE_RATIO = 0.9;

    private final LectureProgressRepository progressRepository;
    private final EnrollmentService enrollmentService;
    private final CourseEpisodeService episodeService;

    /** 화면에 돌려주는 진도. 기록이 없으면 처음부터(0초, 미완료)다. */
    public record ProgressView(int positionSeconds, boolean completed) {
        static final ProgressView NONE = new ProgressView(0, false);
    }

    public void save(Long userId, Long courseId, Long episodeId, int positionSeconds, boolean ended) {
        if (positionSeconds < 0) {
            throw new InvalidProgressRequestException("재생 위치는 0 이상이어야 합니다.");
        }
        CourseEpisode episode = findEpisodeWithAccess(userId, courseId, episodeId);

        Integer duration = episode.getDurationSeconds();
        int position = duration == null ? positionSeconds : Math.min(positionSeconds, duration);
        boolean completed = ended || (duration != null && duration > 0 && position >= duration * COMPLETE_RATIO);

        LocalDateTime now = LocalDateTime.now();
        progressRepository.upsert(userId, courseId, episodeId, position, completed ? now : null, now);
    }

    @Transactional(readOnly = true)
    public ProgressView find(Long userId, Long courseId, Long episodeId) {
        findEpisodeWithAccess(userId, courseId, episodeId);
        return progressRepository.findByUserIdAndEpisodeId(userId, episodeId)
                .map(p -> new ProgressView(p.getPositionSeconds(), p.isCompleted()))
                .orElse(ProgressView.NONE);
    }

    private CourseEpisode findEpisodeWithAccess(Long userId, Long courseId, Long episodeId) {
        if (!enrollmentService.hasAccess(userId, courseId)) {
            throw new AccessDeniedException("No access to this course");
        }
        return episodeService.findByIdAndCourseId(courseId, episodeId);   // 강의에 속하지 않은 에피소드면 404
    }
}
