package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.post.QnaPost;
import com.jsy_codes.book_lecture_shop.domain.post.status.QnaStatus;
import com.jsy_codes.book_lecture_shop.domain.user.Role;
import com.jsy_codes.book_lecture_shop.dto.QnaPostDto;
import com.jsy_codes.book_lecture_shop.exception.InvalidPostRequestException;
import com.jsy_codes.book_lecture_shop.exception.InvalidPostStateException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.QnaPostRepository;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import com.jsy_codes.book_lecture_shop.security.SecurityUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * QnA 권한 규칙 (컨트롤러는 로그인만 확인하고, 아래 규칙은 이 서비스가 판단한다)
 * - 작성: 로그인 사용자. 상태는 항상 OPEN
 * - 답변: ADMIN, AUTHOR. 종료된 질문에는 답변할 수 없다(409)
 * - 종료: 작성자 본인 또는 ADMIN, AUTHOR. 이미 종료된 질문은 다시 종료할 수 없다(409)
 * - 삭제: ADMIN
 * - 삭제된 질문은 상세/답변/종료/삭제 모두 404
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class QnaPostService {

    private static final String QNA = "질문글";

    private final QnaPostRepository qnaPostRepository;
    private final UserRepository userRepository;
    private final UserService userService;

    @Transactional
    public Long createQnaPost(QnaPostDto qnaPostDto) {
        User currentUser = getCurrentUser();
        if (!StringUtils.hasText(qnaPostDto.getTitle()) || !StringUtils.hasText(qnaPostDto.getContent())) {
            throw new InvalidPostRequestException("제목과 내용을 입력해 주세요.");
        }
        QnaPost qnaPost = new QnaPost();
        qnaPost.setTitle(qnaPostDto.getTitle());
        qnaPost.setContent(qnaPostDto.getContent());
        qnaPost.setStatus(QnaStatus.OPEN);
        qnaPost.setSecret(qnaPostDto.isSecret());
        qnaPost.setCreatedAt(LocalDateTime.now());
        qnaPost.setWriter(currentUser);
        qnaPostRepository.save(qnaPost);
        return qnaPost.getId();
    }

    @Transactional
    public void answerQna(Long qnaId, String answerContent) {
        User currentUser = getCurrentUser();
        QnaPost qnaPost = findById(qnaId);
        if (!canAnswer(currentUser)) {
            throw new AccessDeniedException("답변 권한이 없습니다.");
        }
        if (qnaPost.getStatus() == QnaStatus.CLOSED) {
            throw new InvalidPostStateException("종료된 질문에는 답변할 수 없습니다.");
        }
        if (!StringUtils.hasText(answerContent)) {
            throw new InvalidPostRequestException("답변 내용을 입력해 주세요.");
        }

        qnaPost.setAnswerContent(answerContent);
        qnaPost.setAnswerer(currentUser);
        qnaPost.setAnsweredAt(LocalDateTime.now());
        qnaPost.setStatus(QnaStatus.ANSWERED);
    }

    public Page<QnaPost> findActiveQnaPosts(Pageable pageable) {
        return qnaPostRepository.findByDeletedAtIsNullOrderByStatusAscCreatedAtDesc(pageable);
    }

    @Transactional
    public void closeQna(Long qnaId) {
        User currentUser = getCurrentUser();
        QnaPost qnaPost = findById(qnaId);
        if (!canClose(qnaPost, currentUser)) {
            throw new AccessDeniedException("질문 종료 권한이 없습니다.");
        }
        if (qnaPost.getStatus() == QnaStatus.CLOSED) {
            throw new InvalidPostStateException("이미 종료된 질문입니다.");
        }
        qnaPost.setStatus(QnaStatus.CLOSED);
    }

    /** 삭제되지 않은 질문을 찾는다. 없거나 삭제됐으면 404. */
    public QnaPost findById(Long id) {
        return qnaPostRepository.findById(id)
                .filter(post -> post.getDeletedAt() == null)
                .orElseThrow(() -> new ResourceNotFoundException(QNA, id));
    }

    public List<QnaPost> findMyQnaPosts() {
        User currentUser = getCurrentUser();
        return qnaPostRepository.findByWriterAndDeletedAtIsNullOrderByCreatedAtDesc(currentUser);
    }

    public Page<QnaPost> findByStatus(QnaStatus status, Pageable pageable) {
        return qnaPostRepository.findByDeletedAtIsNullAndStatusOrderByCreatedAtDesc(status, pageable);
    }

    @Transactional
    public void deleteQna(User user, Long id) {
        QnaPost post = findById(id);
        if (!canDelete(user)) {
            throw new AccessDeniedException("삭제 권한이 없습니다.");
        }
        post.delete();
    }

    public boolean canView(QnaPost qnaPost, User user) {
        // 비밀글이 아니면 누구나 가능
        if (!qnaPost.isSecret()) {
            return true;
        }
        if (user == null) {
            return false;
        }
        return isManager(user) || isWriter(qnaPost, user);
    }

    public boolean canAnswer(User user) {
        return isManager(user);
    }

    public boolean canClose(QnaPost qnaPost, User user) {
        return user != null && (isManager(user) || isWriter(qnaPost, user));
    }

    public boolean canDelete(User user) {
        return userService.hasAnyRole(user, Role.ADMIN);
    }

    private boolean isManager(User user) {
        return userService.hasAnyRole(user, Role.ADMIN, Role.AUTHOR);
    }

    private boolean isWriter(QnaPost qnaPost, User user) {
        return qnaPost.getWriter() != null && qnaPost.getWriter().getId().equals(user.getId());
    }

    private User getCurrentUser() {
        Long userId = SecurityUtil.getCurrentUserId();
        User currentUser = userId == null ? null : userRepository.findById(userId);
        if (currentUser == null) {
            throw new AccessDeniedException("로그인이 필요합니다.");
        }
        return currentUser;
    }
}
