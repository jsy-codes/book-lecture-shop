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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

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
 *   <li>저장 경로의 수강권/에피소드 확인은 짧게 캐시한다(ProgressSaveGuard, {@code app.progress.guard-cache.ttl}, 0이면 끔).
 *       읽기(find)는 캐시하지 않고 DB로 확인한다.</li>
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
    private final ProgressSaveGuard saveGuard;
    private final PlatformTransactionManager txManager;

    @Value("${app.progress.write-behind.enabled:true}")
    private boolean writeBehind;

    /** 화면에 돌려주는 진도. 기록이 없으면 처음부터(0초, 미완료)다. */
    public record ProgressView(int positionSeconds, boolean completed) {
        static final ProgressView NONE = new ProgressView(0, false);
    }

    /**
     * 진도를 저장한다. 트랜잭션 없이 시작해서(SUPPORTS), 위치만 버퍼에 쓰는 평소 경로에서는 DB 커넥션을 쓰지 않는다.
     * 수강권과 에피소드 확인은 짧게 캐시한다(ProgressSaveGuard). DB에 직접 써야 할 때만 짧은 트랜잭션을 연다.
     */
    @Transactional(propagation = Propagation.SUPPORTS)
    public void save(Long userId, Long courseId, Long episodeId, int positionSeconds, boolean ended) {
        if (positionSeconds < 0) {
            throw new InvalidProgressRequestException("재생 위치는 0 이상이어야 합니다.");
        }
        Integer duration = saveGuard.check(userId, courseId, episodeId).durationSeconds();
        int position = duration == null ? positionSeconds : Math.min(positionSeconds, duration);
        boolean completed = ended || (duration != null && duration > 0 && position >= duration * COMPLETE_RATIO);

        LocalDateTime now = LocalDateTime.now();
        if (completed || !writeBehind) {
            writeToDatabase(userId, courseId, episodeId, position, completed ? now : null, now);
            return;
        }
        try {
            buffer.put(userId, courseId, episodeId, position, now);
        } catch (DataAccessException e) {
            log.warn("진도 버퍼(Redis)에 쓰지 못해 DB에 바로 씁니다: {}", e.toString());
            writeToDatabase(userId, courseId, episodeId, position, null, now);
        }
    }

    private void writeToDatabase(Long userId, Long courseId, Long episodeId, int position,
                                 LocalDateTime completedAt, LocalDateTime now) {
        new TransactionTemplate(txManager).executeWithoutResult(
                status -> progressRepository.upsert(userId, courseId, episodeId, position, completedAt, now));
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
