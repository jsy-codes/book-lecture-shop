package com.jsy_codes.book_lecture_shop.post;

import com.jsy_codes.book_lecture_shop.domain.post.QnaPost;
import com.jsy_codes.book_lecture_shop.domain.post.status.QnaStatus;
import com.jsy_codes.book_lecture_shop.repository.QnaPostRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * QnA 게시판의 오류 응답(400/404/409)과 권한 규칙.
 * 시드 계정: admin@bookify.com(ADMIN), user1@bookify.com(AUTHOR), user2@bookify.com(USER)
 */
class QnaBoardIntegrationTest extends IntegrationTestBase {

    private static final long MISSING_ID = 999_999_999L;

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired QnaPostRepository qnaPostRepository;

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private CustomUserDetails admin() { return login("admin@bookify.com"); }
    private CustomUserDetails author() { return login("user1@bookify.com"); }
    private CustomUserDetails member() { return login("user2@bookify.com"); }

    private Long write(CustomUserDetails writer) throws Exception {
        MvcResult result = mockMvc.perform(post("/qna/write").with(user(writer)).with(csrf())
                        .param("title", "질문")
                        .param("content", "내용"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String url = result.getResponse().getRedirectedUrl();
        return Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
    }

    private QnaStatus statusOf(Long id) {
        return qnaPostRepository.findById(id).map(QnaPost::getStatus).orElseThrow();
    }

    @Test
    @DisplayName("작성 시 클라이언트가 보낸 status는 무시되고 항상 OPEN")
    void writeIgnoresClientStatus() throws Exception {
        MvcResult result = mockMvc.perform(post("/qna/write").with(user(member())).with(csrf())
                        .param("title", "질문")
                        .param("content", "내용")
                        .param("status", "CLOSED"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String url = result.getResponse().getRedirectedUrl();
        Long id = Long.valueOf(url.substring(url.lastIndexOf('/') + 1));

        assertThat(statusOf(id)).isEqualTo(QnaStatus.OPEN);
    }

    @Test
    @DisplayName("제목이 비어 있으면 400")
    void blankTitleIs400() throws Exception {
        mockMvc.perform(post("/qna/write").with(user(member())).with(csrf())
                        .param("title", " ")
                        .param("content", "내용"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("없는 질문의 상세/답변/종료/삭제는 404")
    void missingQnaIs404() throws Exception {
        mockMvc.perform(get("/qna/{id}", MISSING_ID).with(user(member())))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
        mockMvc.perform(post("/qna/{id}/answer", MISSING_ID).with(user(author())).with(csrf())
                        .param("answerContent", "답변"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/qna/{id}/close", MISSING_ID).with(user(author())).with(csrf()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/qna/{id}/delete", MISSING_ID).with(user(admin())).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("삭제된 질문은 상세에서 404이고 내 질문 목록에도 나오지 않는다")
    void deletedQnaIsHidden() throws Exception {
        Long id = write(member());

        mockMvc.perform(post("/qna/{id}/delete", id).with(user(admin())).with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/qna/{id}", id).with(user(admin())))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/qna/{id}/delete", id).with(user(admin())).with(csrf()))
                .andExpect(status().isNotFound());
        MvcResult my = mockMvc.perform(get("/qna/my").with(user(member())))
                .andExpect(status().isOk()).andReturn();
        @SuppressWarnings("unchecked")
        java.util.List<QnaPost> posts = (java.util.List<QnaPost>) my.getModelAndView().getModel().get("qnaPosts");
        assertThat(posts).extracting(QnaPost::getId).doesNotContain(id);
    }

    @Test
    @DisplayName("AUTHOR는 답변할 수 있고, 일반 회원은 403")
    void answerRequiresAdminOrAuthor() throws Exception {
        Long id = write(member());

        mockMvc.perform(post("/qna/{id}/answer", id).with(user(member())).with(csrf())
                        .param("answerContent", "답변"))
                .andExpect(status().isForbidden());
        assertThat(statusOf(id)).isEqualTo(QnaStatus.OPEN);

        mockMvc.perform(post("/qna/{id}/answer", id).with(user(author())).with(csrf())
                        .param("answerContent", "답변"))
                .andExpect(status().is3xxRedirection());
        assertThat(statusOf(id)).isEqualTo(QnaStatus.ANSWERED);
    }

    @Test
    @DisplayName("빈 답변은 400")
    void blankAnswerIs400() throws Exception {
        Long id = write(member());
        mockMvc.perform(post("/qna/{id}/answer", id).with(user(author())).with(csrf())
                        .param("answerContent", " "))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("작성자 본인은 자기 질문을 종료할 수 있다 (예전에는 컨트롤러가 ADMIN만 허용해 403)")
    void writerCanClose() throws Exception {
        Long id = write(member());

        mockMvc.perform(post("/qna/{id}/close", id).with(user(member())).with(csrf()))
                .andExpect(status().is3xxRedirection());

        assertThat(statusOf(id)).isEqualTo(QnaStatus.CLOSED);
    }

    @Test
    @DisplayName("작성자도 관리자도 아닌 회원은 종료할 수 없다")
    void otherMemberCannotClose() throws Exception {
        Long id = write(author());

        mockMvc.perform(post("/qna/{id}/close", id).with(user(member())).with(csrf()))
                .andExpect(status().isForbidden());

        assertThat(statusOf(id)).isEqualTo(QnaStatus.OPEN);
    }

    @Test
    @DisplayName("종료된 질문을 다시 종료하거나 답변하면 409")
    void actionsOnClosedQnaAre409() throws Exception {
        Long id = write(member());
        mockMvc.perform(post("/qna/{id}/close", id).with(user(member())).with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(post("/qna/{id}/close", id).with(user(member())).with(csrf()))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/qna/{id}/answer", id).with(user(author())).with(csrf())
                        .param("answerContent", "답변"))
                .andExpect(status().isConflict());
        assertThat(statusOf(id)).isEqualTo(QnaStatus.CLOSED);
    }

    @Test
    @DisplayName("삭제는 ADMIN만 가능하고 AUTHOR와 작성자는 403")
    void onlyAdminCanDelete() throws Exception {
        Long id = write(member());

        mockMvc.perform(post("/qna/{id}/delete", id).with(user(member())).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/qna/{id}/delete", id).with(user(author())).with(csrf()))
                .andExpect(status().isForbidden());
        assertThat(qnaPostRepository.findById(id).orElseThrow().getDeletedAt()).isNull();
    }

    @Test
    @DisplayName("상세 화면의 버튼은 서비스 권한 규칙과 같다")
    void detailButtonsFollowRules() throws Exception {
        Long id = write(member());

        mockMvc.perform(get("/qna/{id}", id).with(user(member())))
                .andExpect(status().isOk())
                .andExpect(model().attribute("canAnswer", false))
                .andExpect(model().attribute("canClose", true))
                .andExpect(model().attribute("canDelete", false));
        mockMvc.perform(get("/qna/{id}", id).with(user(author())))
                .andExpect(model().attribute("canAnswer", true))
                .andExpect(model().attribute("canClose", true))
                .andExpect(model().attribute("canDelete", false));
        mockMvc.perform(get("/qna/{id}", id).with(user(admin())))
                .andExpect(model().attribute("canDelete", true));
    }
}
