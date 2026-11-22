package com.jsy_codes.book_lecture_shop.service;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 진도 write-behind 버퍼 (Redis). 저장 요청은 DB 대신 여기에 최신 위치만 덮어쓰고, 주기 작업(LectureProgressFlusher)이 묶어서 DB에 내린다.
 * <ul>
 *   <li>{@code progress:{userId}:{episodeId}} 해시: course, pos, at(갱신 시각). (회원, 에피소드)당 하나라 같은 시청자의 저장은 덮어쓴다.</li>
 *   <li>{@code progress:dirty} 집합: 아직 DB에 내리지 않은 키({userId}:{episodeId}).</li>
 * </ul>
 * 해시 쓰기와 dirty 등록은 Lua 스크립트 한 번(왕복 1회, 원자적)이다. dirty를 꺼내 값을 읽는 것도 한 번에 한다.
 * 해시를 먼저 쓰고 dirty에 넣으므로, dirty에서 꺼낸 키의 해시는 항상 있다(만료 제외).
 */
@Component
@RequiredArgsConstructor
public class ProgressBuffer {

    static final String DIRTY_KEY = "progress:dirty";
    static final String HASH_PREFIX = "progress:";
    /** 내려가지 못한 값이 영원히 남지 않게 하는 안전장치. 정상이면 flush 주기(수 초) 안에 내려간다. */
    static final Duration TTL = Duration.ofDays(1);

    private static final DefaultRedisScript<Long> PUT = new DefaultRedisScript<>("""
            redis.call('HSET', KEYS[1], 'course', ARGV[1], 'pos', ARGV[2], 'at', ARGV[3])
            redis.call('EXPIRE', KEYS[1], ARGV[4])
            redis.call('SADD', KEYS[2], ARGV[5])
            return 1
            """, Long.class);

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> DRAIN = new DefaultRedisScript<>("""
            local members = redis.call('SPOP', KEYS[1], tonumber(ARGV[1]))
            local out = {}
            for _, m in ipairs(members) do
              local v = redis.call('HMGET', ARGV[2] .. m, 'course', 'pos', 'at')
              out[#out + 1] = m
              out[#out + 1] = v[1]
              out[#out + 1] = v[2]
              out[#out + 1] = v[3]
            end
            return out
            """, List.class);

    private final StringRedisTemplate redis;

    /** 버퍼에서 읽은 최신 위치 */
    public record Buffered(String member, Long userId, Long courseId, Long episodeId, int positionSeconds,
                           LocalDateTime updatedAt) {
    }

    /** 꺼낸 키 수(popped)와, 그중 값이 남아 있던 것(rows) */
    public record Drained(int popped, List<Buffered> rows) {
    }

    static String member(Long userId, Long episodeId) {
        return userId + ":" + episodeId;
    }

    /** 최신 위치를 덮어쓰고 DB로 내릴 대상(dirty)에 올린다. */
    public void put(Long userId, Long courseId, Long episodeId, int positionSeconds, LocalDateTime now) {
        String member = member(userId, episodeId);
        redis.execute(PUT, List.of(HASH_PREFIX + member, DIRTY_KEY),
                String.valueOf(courseId), String.valueOf(positionSeconds), now.toString(),
                String.valueOf(TTL.toSeconds()), member);
    }

    /** 아직 DB에 내려가지 않았을 수 있는 최신 위치. 없으면 비어 있다. */
    public Optional<Buffered> get(Long userId, Long episodeId) {
        String member = member(userId, episodeId);
        List<Object> values = redis.opsForHash().multiGet(HASH_PREFIX + member, List.of("course", "pos", "at"));
        if (values.get(0) == null || values.get(1) == null || values.get(2) == null) {
            return Optional.empty();
        }
        return Optional.of(toBuffered(member, values.get(0).toString(), values.get(1).toString(), values.get(2).toString()));
    }

    /** dirty에서 최대 max개 키를 꺼내(집합에서 제거) 그 값을 읽는다. 꺼낸 뒤 DB 쓰기가 실패하면 requeue로 되돌려야 한다. */
    @SuppressWarnings("unchecked")
    public Drained drain(int max) {
        List<Object> out = redis.execute(DRAIN, List.of(DIRTY_KEY), String.valueOf(max), HASH_PREFIX);
        List<Buffered> rows = new ArrayList<>();
        if (out == null) {
            return new Drained(0, rows);
        }
        int popped = out.size() / 4;
        for (int i = 0; i < popped; i++) {
            Object course = out.get(i * 4 + 1);
            Object pos = out.get(i * 4 + 2);
            Object at = out.get(i * 4 + 3);
            if (course == null || pos == null || at == null) {
                continue;   // 해시가 만료되어 사라진 키
            }
            rows.add(toBuffered(out.get(i * 4).toString(), course.toString(), pos.toString(), at.toString()));
        }
        return new Drained(popped, rows);
    }

    /** DB에 쓰지 못한 키를 dirty에 다시 올린다. 해시는 그대로 남아 있다. */
    public void requeue(List<String> members) {
        if (!members.isEmpty()) {
            redis.opsForSet().add(DIRTY_KEY, members.toArray(new String[0]));
        }
    }

    /** 아직 내려가지 않은 키 수 */
    public long pendingCount() {
        Long size = redis.opsForSet().size(DIRTY_KEY);
        return size == null ? 0 : size;
    }

    private static Buffered toBuffered(String member, String course, String pos, String at) {
        String[] parts = member.split(":");
        return new Buffered(member, Long.valueOf(parts[0]), Long.valueOf(course), Long.valueOf(parts[1]),
                Integer.parseInt(pos), LocalDateTime.parse(at));
    }
}
