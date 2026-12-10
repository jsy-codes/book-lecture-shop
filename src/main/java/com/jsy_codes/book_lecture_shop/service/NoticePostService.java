package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.post.NoticePost;
import com.jsy_codes.book_lecture_shop.domain.user.Role;
import com.jsy_codes.book_lecture_shop.dto.NoticePostDto;
import com.jsy_codes.book_lecture_shop.exception.InvalidPostRequestException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.NoticePostRepository;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import com.jsy_codes.book_lecture_shop.security.SecurityUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import com.jsy_codes.book_lecture_shop.domain.User;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class NoticePostService {
    private final NoticePostRepository noticePostRepository;
    private final UserRepository userRepository;
    private final UserService userService;


    @Transactional
    public Long createNoticePost(NoticePostDto noticePostDto) {
        User currentUser = getCurrentUser();
        if (!userService.hasAnyRole(currentUser, Role.ADMIN)) {
            throw new AccessDeniedException("공지 작성 권한이 없습니다.");
        }
        validate(noticePostDto);
        NoticePost noticePost = new NoticePost();
        noticePost.setWriter(currentUser);
        noticePost.setTitle(noticePostDto.getTitle());
        noticePost.setContent(noticePostDto.getContent());
        noticePost.setVisibleFrom(noticePostDto.getVisibleFrom());
        noticePost.setVisibleTo(noticePostDto.getVisibleTo());
        noticePost.setPriority(noticePostDto.getPriority());
        noticePostRepository.save(noticePost);
        return noticePost.getId();
    }
    @Transactional
    public void updateNoticePost(NoticePostDto noticePostDto) {
        User currentUser = getCurrentUser();
        NoticePost findNotice = findById(noticePostDto.getId());
        if (!userService.hasAnyRole(currentUser, Role.ADMIN)) {
            throw new AccessDeniedException("공지 수정 권한이 없습니다.");
        }
        validate(noticePostDto);
        findNotice.setTitle(noticePostDto.getTitle());
        findNotice.setContent(noticePostDto.getContent());
        findNotice.setPinned(noticePostDto.isPinned());
        findNotice.setPriority(noticePostDto.getPriority());
        findNotice.setVisibleFrom(noticePostDto.getVisibleFrom());
        findNotice.setVisibleTo(noticePostDto.getVisibleTo());
    }

    public Page<NoticePost> findAllNotDeleted(Pageable pageable) {
        return noticePostRepository.findAllNotDeleted(pageable);
    }
    public Page<NoticePost> findActiveNoticePosts(Pageable pageable) {
        LocalDateTime now = LocalDateTime.now();
        return noticePostRepository.findActiveNoticePosts(now, pageable);
    }

    /** 삭제되지 않은 공지를 찾는다. 없거나 삭제됐으면 404. */
    @Transactional(readOnly = true)
    public NoticePost findById(Long id) {
        return noticePostRepository.findById(id)
                .filter(post -> post.getDeletedAt() == null)
                .orElseThrow(() -> new ResourceNotFoundException("공지글", id));
    }

    public List<NoticePost> findPinnedNotices() {
        return noticePostRepository.findByPinnedTrueOrderByPriorityDescCreatedAtDesc();
    }


    private User getCurrentUser() {
        Long userId = SecurityUtil.getCurrentUserId();
        User currentUser = userId == null ? null : userRepository.findById(userId);
        if (currentUser == null) {
            throw new AccessDeniedException("로그인이 필요합니다.");
        }
        return currentUser;
    }

    private void validate(NoticePostDto dto) {
        if (!StringUtils.hasText(dto.getTitle()) || !StringUtils.hasText(dto.getContent())) {
            throw new InvalidPostRequestException("제목과 내용을 입력해 주세요.");
        }
        if (dto.getVisibleFrom() != null && dto.getVisibleTo() != null
                && dto.getVisibleFrom().isAfter(dto.getVisibleTo())) {
            throw new InvalidPostRequestException("게시 시작 시각이 종료 시각보다 늦습니다.");
        }
    }

    public void deleteNotice(User user, Long id) {
        NoticePost post = findById(id);
        if (!userService.hasAnyRole(user, Role.ADMIN)) {
            throw new AccessDeniedException("삭제 권한이 없습니다.");
        }

        post.delete();
    }


}
