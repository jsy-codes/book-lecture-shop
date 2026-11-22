package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import com.jsy_codes.book_lecture_shop.domain.course.LectureProgress;
import com.jsy_codes.book_lecture_shop.exception.InvalidProgressRequestException;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressRepository;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer.Buffered;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * 수강 진도 저장/조회. 수강권(유효한 Enrollment)이 있는 회원만 자기 진도를 쓰고 읽을 수 있다.
 * 완료 규칙: 플레이어가 끝났다고 알리거나(ended), 에피소드 길이를 알 때 90% 이상 봤으면 완료다. 완료는 되돌아가지 않는다.
 * <p>
 * 저장 방식 (ADR-0006):
 * <ul>
 *   <li>write-behind(기본): 재생 위치는 Redis 버퍼에 덮어쓰고, LectureProgressFlusher가 묶어서 DB에 내린다.</li>
 *   <li>완료는 잃으면 안 되는 사건이라 DB에 바로 쓴다(write-through). 빈도도 낮다.</li>
 *   <li>Redis에 쓰지 못하면 DB에 바로 쓴다(저장이 실패하지 않게).</li>
 *   <li>{@code app.progress.write-behind.enabled=false}면 모든 저장을 DB에 바로 쓴다(측정 기준선 비교용).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class LectureProgressService {

    static final double COMPLETE_RATIO = 0.9;

    private final LectureProgressRepository progressRepository;
    private final EnrollmentService enrollmentService;
    private final CourseEpisodeService episodeService;
    private final ProgressBuffer buffer;

    @Value("${app.progress.write-behind.enabled:true}")
    private boolean writeBehind;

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
        if (completed || !writeBehind) {
            progressRepository.upsert(userId, courseId, episodeId, position, completed ? now : null, now);
            return;
        }
        try {
            buffer.put(userId, courseId, episodeId, position, now);
        } catch (DataAccessException e) {
            log.warn("진도 버퍼(Redis)에 쓰지 못해 DB에 바로 씁니다: {}", e.toString());
            progressRepository.upsert(userId, courseId, episodeId, position, null, now);
        }
    }

    /**
     * 이어볼 위치. 버퍼에는 아직 DB에 못 내려간 더 새로운 위치가 있을 수 있어서, 버퍼와 DB 중 갱신 시각이 늦은 쪽의 위치를 쓴다.
     * 완료 여부는 DB가 정한다(완료는 DB에 바로 쓰므로).
     */
    @Transactional(readOnly = true)
    public ProgressView find(Long userId, Long courseId, Long episodeId) {
        findEpisodeWithAccess(userId, courseId, episodeId);
        Optional<LectureProgress> stored = progressRepository.findByUserIdAndEpisodeId(userId, episodeId);
        Optional<Buffered> buffered = bufferedOrEmpty(userId, episodeId);

        boolean completed = stored.map(LectureProgress::isCompleted).orElse(false);
        if (buffered.isPresent() && (stored.isEmpty() || !buffered.get().updatedAt().isBefore(stored.get().getUpdatedAt()))) {
            return new ProgressView(buffered.get().positionSeconds(), completed);
        }
        return stored.map(p -> new ProgressView(p.getPositionSeconds(), completed)).orElse(ProgressView.NONE);
    }

    private Optional<Buffered> bufferedOrEmpty(Long userId, Long episodeId) {
        if (!writeBehind) {
            return Optional.empty();
        }
        try {
            return buffer.get(userId, episodeId);
        } catch (DataAccessException e) {
            log.warn("진도 버퍼(Redis)를 읽지 못해 DB 값만 사용합니다: {}", e.toString());
            return Optional.empty();
        }
    }

    private CourseEpisode findEpisodeWithAccess(Long userId, Long courseId, Long episodeId) {
        if (!enrollmentService.hasAccess(userId, courseId)) {
            throw new AccessDeniedException("No access to this course");
        }
        return episodeService.findByIdAndCourseId(courseId, episodeId);   // 강의에 속하지 않은 에피소드면 404
    }
}
