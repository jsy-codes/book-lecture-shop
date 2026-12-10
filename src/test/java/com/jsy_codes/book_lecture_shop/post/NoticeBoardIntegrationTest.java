package com.jsy_codes.book_lecture_shop.post;

import com.jsy_codes.book_lecture_shop.repository.NoticePostRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/** 공지 게시판의 오류 응답(400/404). 예전에는 없는 공지가 200 + 404 화면이거나 500이었다. */
class NoticeBoardIntegrationTest extends IntegrationTestBase {

    private static final long MISSING_ID = 999_999_999L;

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired NoticePostRepository noticePostRepository;

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private CustomUserDetails admin() { return login("admin@bookify.com"); }

    private Long write() throws Exception {
        MvcResult result = mockMvc.perform(post("/notices/write").with(user(admin())).with(csrf())
                        .param("title", "공지")
                        .param("content", "내용")
                        .param("visibleFrom", "2026-01-01T00:00")
                        .param("visibleTo", "2099-01-01T00:00"))
                .andExpect(status().is3xxRedirection())
                .andReturn();
        String url = result.getResponse().getRedirectedUrl();
        return Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
    }

    @Test
    @DisplayName("없는 공지의 상세/수정/삭제는 404")
    void missingNoticeIs404() throws Exception {
        mockMvc.perform(get("/notices/{id}", MISSING_ID).with(user(login("user2@bookify.com"))))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
        mockMvc.perform(get("/notices/{id}/edit", MISSING_ID).with(user(admin())))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/notices/{id}/edit", MISSING_ID).with(user(admin())).with(csrf())
                        .param("title", "공지").param("content", "내용"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/notices/{id}/delete", MISSING_ID).with(user(admin())).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("삭제된 공지는 상세에서 404")
    void deletedNoticeIs404() throws Exception {
        Long id = write();
        mockMvc.perform(get("/notices/{id}", id).with(user(admin())))
                .andExpect(status().isOk());

        mockMvc.perform(post("/notices/{id}/delete", id).with(user(admin())).with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(get("/notices/{id}", id).with(user(admin())))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("제목이 비었거나 게시 기간이 거꾸로면 400")
    void invalidNoticeIs400() throws Exception {
        mockMvc.perform(post("/notices/write").with(user(admin())).with(csrf())
                        .param("title", "").param("content", "내용"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/notices/write").with(user(admin())).with(csrf())
                        .param("title", "공지").param("content", "내용")
                        .param("visibleFrom", "2026-02-01T00:00")
                        .param("visibleTo", "2026-01-01T00:00"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("AUTHOR는 공지를 작성할 수 없다 (컨트롤러와 서비스 모두 ADMIN만)")
    void authorCannotWriteNotice() throws Exception {
        long before = noticePostRepository.count();
        mockMvc.perform(post("/notices/write").with(user(login("user1@bookify.com"))).with(csrf())
                        .param("title", "공지").param("content", "내용"))
                .andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThat(noticePostRepository.count()).isEqualTo(before);
    }
}
