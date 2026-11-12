package com.jsy_codes.book_lecture_shop.controller;

import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService;
import com.jsy_codes.book_lecture_shop.service.LectureProgressService.ProgressView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** 강의 플레이어가 재생 위치를 저장하고, 다시 열 때 이어볼 위치를 읽어 가는 API. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/courses/{courseId}/episodes/{episodeId}/progress")
public class LectureProgressController {

    private final LectureProgressService progressService;

    /** ended: 플레이어가 영상 끝을 알렸는가 */
    public record SaveRequest(int positionSeconds, boolean ended) {
    }

    @PutMapping
    public ResponseEntity<Void> save(@AuthenticationPrincipal CustomUserDetails user,
                                     @PathVariable Long courseId,
                                     @PathVariable Long episodeId,
                                     @RequestBody SaveRequest request) {
        progressService.save(user.getUserId(), courseId, episodeId, request.positionSeconds(), request.ended());
        return ResponseEntity.noContent().build();
    }

    @GetMapping
    public ProgressView get(@AuthenticationPrincipal CustomUserDetails user,
                            @PathVariable Long courseId,
                            @PathVariable Long episodeId) {
        return progressService.find(user.getUserId(), courseId, episodeId);
    }
}
