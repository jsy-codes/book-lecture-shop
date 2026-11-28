package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.repository.LectureProgressBulkRepository;
import com.jsy_codes.book_lecture_shop.repository.LectureProgressBulkRepository.Write;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer.Buffered;
import com.jsy_codes.book_lecture_shop.service.ProgressBuffer.Drained;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 버퍼(Redis)에 모인 진도를 주기적으로 묶어서 DB에 내린다 (write-behind).
 * <ul>
 *   <li>묶음 하나 = SQL 한 문장 = 커밋 한 번. 한 번에 최대 {@code app.progress.flush.batch-size}건(기본 500).</li>
 *   <li>DB 쓰기가 실패하면 꺼낸 키를 버퍼에 되돌리고(requeue) 다음 주기에 다시 시도한다.</li>
 *   <li>묶음 안에 외래 키 위반(지워진 회원/에피소드)이 섞이면 한 건씩 나눠 쓰고, 위반한 건만 버린다. 그 한 건이 큐를 막지 않게 하기 위해서다.</li>
 *   <li>flush 도중 같은 키에 새 저장이 오면 그 키는 다시 dirty에 오르므로 다음 주기에 내려간다. 오래된 값이 최신 위치를 되돌리지 않는 것은 DB 쓰기 규칙(updated_at 비교)이 보장한다.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LectureProgressFlusher {

    /** 묶음 크기의 상한. 한 문장이 DB 문장 하나이고(LectureProgressBulkRepository), 그보다 크면 커밋 수가 줄지 않는다. */
    static final int MAX_BATCH_SIZE = 500;

    private final ProgressBuffer buffer;
    private final LectureProgressBulkRepository bulk;
    private final MeterRegistry registry;

    @Value("${app.progress.flush.interval:PT5S}")
    private Duration interval;

    private Timer flushTimer;
    private Counter writtenCounter;
    private Counter limitCounter;
    private Counter failureCounter;
    private long intervalMillis;

    /** 지표: progress.flush(실행 시간), .written(쓴 건수), .limit.reached(한도에 걸린 횟수), .failures(실패 횟수), .pending(밀려 있는 키 수). */
    @PostConstruct
    void registerMetrics() {
        intervalMillis = interval.toMillis();
        flushTimer = Timer.builder("progress.flush").description("진도 flush 한 번의 걸린 시간").register(registry);
        writtenCounter = Counter.builder("progress.flush.written").description("DB에 내린 진도 건수").register(registry);
        limitCounter = Counter.builder("progress.flush.limit.reached").description("실행당 한도에 걸려 키가 남은 횟수").register(registry);
        failureCounter = Counter.builder("progress.flush.failures").description("flush 실패 횟수").register(registry);
        Gauge.builder("progress.flush.pending", buffer, ProgressBuffer::pendingCount)
                .description("아직 DB에 내려가지 않은 키 수").register(registry);
    }

    @Value("${app.progress.flush.enabled:true}")
    private boolean enabled;

    /** 묶음 하나의 건수(1~{@value #MAX_BATCH_SIZE}). */
    @Value("${app.progress.flush.batch-size:500}")
    private int batchSize;

    /**
     * 한 번의 실행에서 처리하는 최대 묶음 수. 밀렸을 때 한 실행이 너무 오래 걸리지 않게 한다.
     * 한 실행의 처리 한도 = batchSize x maxBatches(기본 500 x 100 = 5만 건, 측정상 약 2.4초 분량으로 주기 5초보다 짧다). 동시 시청자가 이보다 많으면 주기마다 밀리는 양이 쌓인다.
     */
    @Value("${app.progress.flush.max-batches:100}")
    private int maxBatches;

    @Scheduled(fixedDelayString = "${app.progress.flush.interval:PT5S}")
    public void scheduledFlush() {
        if (!enabled) {
            return;
        }
        try {
            flush();
        } catch (RuntimeException e) {
            failureCounter.increment();
            log.warn("진도 flush에 실패했습니다. 다음 주기에 다시 시도합니다: {}", e.toString());
        }
    }

    /** 앱이 내려갈 때 버퍼에 남은 값을 비운다. 버퍼나 DB가 이미 내려갔으면 포기한다. */
    @PreDestroy
    void flushOnShutdown() {
        if (!enabled) {
            return;
        }
        try {
            flush();
        } catch (RuntimeException e) {
            log.warn("종료 중 진도 flush를 하지 못했습니다: {}", e.toString());
        }
    }

    /**
     * 버퍼의 진도를 DB에 내린다. @return DB에 쓴 건수
     * 한 실행의 시간, 쓴 건수, 실행당 한도에 걸려 키가 남은 횟수를 지표로 남긴다(/actuator/metrics, progress.flush.*).
     */
    public int flush() {
        Timer.Sample sample = Timer.start(registry);
        int written = 0;
        boolean limitReached = false;
        try {
            int size = Math.max(1, Math.min(batchSize, MAX_BATCH_SIZE));
            for (int i = 0; i < maxBatches; i++) {
                Drained drained = buffer.drain(size);
                if (drained.popped() == 0) {
                    break;
                }
                written += writeBatch(drained.rows());
                if (drained.popped() < size) {
                    break;
                }
                limitReached = i == maxBatches - 1;
            }
            return written;
        } finally {
            long millis = TimeUnit.NANOSECONDS.toMillis(sample.stop(flushTimer));
            writtenCounter.increment(written);
            if (limitReached) {
                limitCounter.increment();
                log.warn("진도 flush가 실행당 한도({}건)에 걸려 키가 남았습니다. 동시 시청자가 한도보다 많거나 DB가 느려졌을 수 있습니다.",
                        (long) Math.min(batchSize, MAX_BATCH_SIZE) * maxBatches);
            }
            if (written > 0 && millis >= intervalMillis) {
                log.warn("진도 flush 한 번이 {}ms 걸려 주기({}ms) 이상입니다. 쓴 건수 {}", millis, intervalMillis, written);
            }
        }
    }

    private int writeBatch(List<Buffered> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        try {
            bulk.upsertAll(toWrites(rows));
            return rows.size();
        } catch (DataIntegrityViolationException e) {
            return writeOneByOne(rows);
        } catch (RuntimeException e) {
            buffer.requeue(rows.stream().map(Buffered::member).toList());
            throw e;
        }
    }

    private int writeOneByOne(List<Buffered> rows) {
        int written = 0;
        List<String> failed = new ArrayList<>();
        RuntimeException failure = null;
        for (Buffered row : rows) {
            if (failure != null) {
                failed.add(row.member());
                continue;
            }
            try {
                bulk.upsertAll(toWrites(List.of(row)));
                written++;
            } catch (DataIntegrityViolationException e) {
                log.warn("진도 한 건을 버립니다(회원이나 에피소드가 없음): {}", row.member());
            } catch (RuntimeException e) {
                failure = e;   // DB 자체의 문제로 보고, 이 건과 나머지를 되돌린다
                failed.add(row.member());
            }
        }
        if (failure != null) {
            buffer.requeue(failed);
            throw failure;
        }
        return written;
    }

    private static List<Write> toWrites(List<Buffered> rows) {
        return rows.stream()
                .map(r -> new Write(r.userId(), r.courseId(), r.episodeId(), r.positionSeconds(), null, r.updatedAt()))
                .toList();
    }
}
