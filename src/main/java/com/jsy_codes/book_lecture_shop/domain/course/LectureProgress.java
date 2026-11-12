package com.jsy_codes.book_lecture_shop.domain.course;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 수강 진도(조회용). (회원, 에피소드)당 한 행이다.
 * 쓰기는 동시에 여러 요청이 올 수 있어서 엔티티가 아니라 upsert 한 문장으로 한다(LectureProgressRepository.upsert).
 * 위치는 "가장 멀리 본 곳"이 아니라 "마지막으로 있던 곳"이다(이어보기용). 완료는 한 번 되면 유지된다.
 */
@Entity
@Table(name = "lecture_progress")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LectureProgress {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false)
    private Long courseId;

    @Column(nullable = false)
    private Long episodeId;

    @Column(nullable = false)
    private int positionSeconds;

    private LocalDateTime completedAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public boolean isCompleted() {
        return completedAt != null;
    }
}
