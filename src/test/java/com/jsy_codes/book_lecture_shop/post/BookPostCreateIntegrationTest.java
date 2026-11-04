package com.jsy_codes.book_lecture_shop.post;

import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/** 도서 등록의 권한(403)과 저장되는 저자를 확인한다. */
class BookPostCreateIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    @Test
    @DisplayName("관리자가 등록하면 책의 저자는 등록한 사용자로 저장된다")
    void authorIsTheRegisteringUser() throws Exception {
        CustomUserDetails admin = login("admin@bookify.com");
        String title = "저자 확인용 도서 " + System.nanoTime();

        mockMvc.perform(post("/books/write").with(user(admin)).with(csrf())
                        .param("title", title).param("content", "내용")
                        .param("price", "12000").param("stockQuantity", "5")
                        .param("isbn", "9781234567890").param("category", "SQLD"))
                .andExpect(status().is3xxRedirection());

        Long authorId = jdbc.queryForObject("select author_id from item where name = ?", Long.class, title);
        assertThat(authorId).isEqualTo(admin.getUserId());
    }

    @Test
    @DisplayName("글쓰기 권한이 없는 회원의 등록 요청은 403이고 도서는 저장되지 않는다")
    void plainUserCannotCreate() throws Exception {
        CustomUserDetails plain = login("user2@bookify.com");
        String title = "거부 확인용 도서 " + System.nanoTime();

        mockMvc.perform(post("/books/write").with(user(plain)).with(csrf())
                        .param("title", title).param("content", "내용")
                        .param("price", "12000").param("stockQuantity", "5")
                        .param("isbn", "9781234567890").param("category", "SQLD"))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/alert.html"));

        Integer saved = jdbc.queryForObject("select count(*) from item where name = ?", Integer.class, title);
        assertThat(saved).isZero();
    }

    @Test
    @DisplayName("글쓰기 폼도 권한이 없으면 403이다")
    void plainUserCannotOpenForm() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/books/write")
                        .with(user(login("user2@bookify.com"))))
                .andExpect(status().isForbidden());
    }
}
