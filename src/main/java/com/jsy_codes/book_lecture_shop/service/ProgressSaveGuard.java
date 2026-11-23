package com.jsy_codes.book_lecture_shop.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.jsy_codes.book_lecture_shop.domain.course.CourseEpisode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 진도 저장 경로의 확인(수강권이 있는가, 에피소드가 이 강의에 속하는가, 길이는 얼마인가)을 짧게 캐시한다 (ADR-0006).
 * 저장 요청은 시청자당 5초마다 오는데 이 값은 거의 바뀌지 않아서, 매번 DB를 읽으면 평소 저장이 DB 커넥션을 쓰게 된다.
 * <ul>
 *   <li>통과한 결과만 캐시한다. 거부는 캐시하지 않아서, 방금 구매한 회원은 바로 저장할 수 있다.</li>
 *   <li>일관성의 대가: 수강권이 회수돼도 캐시 유효 시간({@code app.progress.guard-cache.ttl}, 기본 30초)까지는 그 회원이 자기 진도를 저장할 수 있다.
 *       읽기(이어보기)와 재생 화면은 이 캐시를 쓰지 않고 DB로 확인하므로 회수된 강의는 계속 볼 수 없다.</li>
 *   <li>프로세스 안 캐시라서 앱이 여러 대면 각자 가진다(회수 반영 지연은 각각 최대 TTL).</li>
 *   <li>유효 시간을 0으로 두면 캐시하지 않고 매번 DB로 확인한다(측정 기준선 비교용).</li>
 * </ul>
 */
@Component
public class ProgressSaveGuard {

    /** 통과한 확인 결과. 길이를 모르는 에피소드는 durationSeconds가 null이다. */
    public record Allowed(Integer durationSeconds) {
    }

    private record Key(Long userId, Long courseId, Long episodeId) {
    }

    private final EnrollmentService enrollmentService;
    private final CourseEpisodeService episodeService;
    private final boolean enabled;
    private final Cache<Key, Allowed> cache;

    public ProgressSaveGuard(EnrollmentService enrollmentService,
                             CourseEpisodeService episodeService,
                             @Value("${app.progress.guard-cache.ttl:PT30S}") Duration ttl) {
        this.enrollmentService = enrollmentService;
        this.episodeService = episodeService;
        this.enabled = !ttl.isZero() && !ttl.isNegative();
        this.cache = Caffeine.newBuilder()
                .expireAfterWrite(enabled ? ttl : Duration.ofSeconds(1))
                .maximumSize(100_000)
                .build();
    }

    /** 저장해도 되는지 확인한다. 수강권이 없으면 AccessDeniedException, 강의에 속하지 않은 에피소드면 ResourceNotFoundException. */
    public Allowed check(Long userId, Long courseId, Long episodeId) {
        Key key = new Key(userId, courseId, episodeId);
        if (enabled) {
            Allowed hit = cache.getIfPresent(key);
            if (hit != null) {
                return hit;
            }
        }
        if (!enrollmentService.hasAccess(userId, courseId)) {
            throw new AccessDeniedException("No access to this course");
        }
        CourseEpisode episode = episodeService.findByIdAndCourseId(courseId, episodeId);
        Allowed allowed = new Allowed(episode.getDurationSeconds());
        if (enabled) {
            cache.put(key, allowed);
        }
        return allowed;
    }

    /** 캐시를 모두 비운다(테스트와 운영 중 수동 반영용). */
    public void invalidateAll() {
        cache.invalidateAll();
    }
}
