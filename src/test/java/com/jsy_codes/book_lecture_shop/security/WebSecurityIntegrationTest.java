package com.jsy_codes.book_lecture_shop.security;

import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * URL 단위 보안 규칙(인증, 인가, CSRF)이 유지되는지 확인한다.
 * 시드 계정: user1@bookify.com(AUTHOR), user2@bookify.com(USER)
 */
class WebSecurityIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;

    private UserDetails login(String email) {
        return userDetailsService.loadUserByUsername(email);
    }

    @Test
    @DisplayName("비로그인 사용자가 주문 목록에 접근하면 로그인 화면으로 이동한다")
    void anonymousIsRedirectedToLogin() throws Exception {
        mockMvc.perform(get("/orders"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("**/login"));
    }

    @Test
    @DisplayName("로그인했어도 CSRF 토큰이 없는 POST 요청은 403으로 거부된다")
    void postWithoutCsrfTokenIsForbidden() throws Exception {
        mockMvc.perform(post("/order")
                        .with(user(login("user2@bookify.com")))
                        .param("itemId", "1")
                        .param("count", "1"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("CSRF 토큰이 있으면 같은 요청이 거부되지 않는다 (위 테스트가 토큰 때문에 막힌 것임을 보장)")
    void postWithCsrfTokenIsNotRejectedByCsrfFilter() throws Exception {
        // 존재하지 않는 상품이라 비즈니스 에러가 나더라도, 403(CSRF 거부)이 아니어야 한다
        int status = mockMvc.perform(post("/order")
                        .with(user(login("user2@bookify.com")))
                        .with(csrf())
                        .param("itemId", "999999")
                        .param("count", "1"))
                .andReturn().getResponse().getStatus();

        org.assertj.core.api.Assertions.assertThat(status).isNotEqualTo(403);
    }

    @Test
    @DisplayName("일반 회원(USER)은 작가 전용 URL(/author/**)에 접근할 수 없다")
    void userCannotAccessAuthorArea() throws Exception {
        mockMvc.perform(get("/author/courses/new").with(user(login("user2@bookify.com"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("작가(AUTHOR)는 작가 전용 URL(/author/**)에 접근할 수 있다")
    void authorCanAccessAuthorArea() throws Exception {
        mockMvc.perform(get("/author/courses/new").with(user(login("user1@bookify.com"))))
                .andExpect(status().isOk());
    }
}
