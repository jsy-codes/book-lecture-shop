package com.jsy_codes.book_lecture_shop.course;

import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressFlusher;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 진도 flush 지표(progress.flush.*)와 /actuator 접근 제한(ADMIN만). */
class LectureProgressMetricsIntegrationTest extends IntegrationTestBase {

    @Autowired MeterRegistry registry;
    @Autowired LectureProgressFlusher flusher;
    @Autowired ProgressBuffer buffer;
    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;

    @Test
    @DisplayName("flush는 실행 시간과 쓴 건수를 지표로 남기고, 남은 키 수를 게이지로 보여 준다")
    void flushRecordsMetrics() {
        flusher.flush();   // 이전 테스트가 남긴 키를 비운다
        long runsBefore = registry.get("progress.flush").timer().count();
        double writtenBefore = registry.get("progress.flush.written").counter().count();

        // 버퍼가 비어 있는 상태의 flush: 실행 횟수만 늘고 쓴 건수는 그대로다.
        flusher.flush();

        assertThat(registry.get("progress.flush").timer().count()).isEqualTo(runsBefore + 1);
        assertThat(registry.get("progress.flush.written").counter().count()).isEqualTo(writtenBefore);
        assertThat(registry.get("progress.flush.pending").gauge().value()).isEqualTo((double) buffer.pendingCount());
    }

    @Test
    @DisplayName("실행당 한도에 걸리면 limit.reached가 늘고, 키가 남는다")
    void limitReachedIsCounted() {
        flusher.flush();
        Object oldSize = ReflectionTestUtils.getField(flusher, "batchSize");
        Object oldMax = ReflectionTestUtils.getField(flusher, "maxBatches");
        try {
            ReflectionTestUtils.setField(flusher, "batchSize", 1);
            ReflectionTestUtils.setField(flusher, "maxBatches", 1);
            LocalDateTime now = LocalDateTime.now();
            // 존재하지 않는 회원이라 쓰기 때 FK 위반으로 버려지지만, 한도(1건)에 걸리는지는 확인할 수 있다.
            buffer.put(900_000_001L, 1L, 900_000_001L, 10, now);
            buffer.put(900_000_002L, 1L, 900_000_002L, 10, now);
            double before = registry.get("progress.flush.limit.reached").counter().count();

            flusher.flush();

            assertThat(registry.get("progress.flush.limit.reached").counter().count()).isEqualTo(before + 1);
            assertThat(buffer.pendingCount()).isEqualTo(1);
        } finally {
            ReflectionTestUtils.setField(flusher, "batchSize", oldSize);
            ReflectionTestUtils.setField(flusher, "maxBatches", oldMax);
            flusher.flush();
        }
    }

    @Test
    @DisplayName("지표 엔드포인트는 관리자만 볼 수 있다")
    void metricsEndpointIsAdminOnly() throws Exception {
        CustomUserDetails admin = (CustomUserDetails) userDetailsService.loadUserByUsername("admin@bookify.com");
        CustomUserDetails member = (CustomUserDetails) userDetailsService.loadUserByUsername("user1@bookify.com");

        mockMvc.perform(get("/actuator/metrics/progress.flush").with(user(admin))).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/metrics/progress.flush").with(user(member))).andExpect(status().isForbidden());
    }
}
