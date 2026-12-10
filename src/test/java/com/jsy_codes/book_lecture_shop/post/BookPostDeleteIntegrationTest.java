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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 도서 글 삭제: 경로, 권한, soft delete 저장, 삭제 뒤 상세 404, 상세 화면의 삭제 버튼. */
class BookPostDeleteIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired JdbcTemplate jdbc;

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private long createBookPost() throws Exception {
        String location = mockMvc.perform(post("/books/write").with(user(login("admin@bookify.com"))).with(csrf())
                        .param("title", "삭제 확인용 도서 " + System.nanoTime()).param("content", "내용")
                        .param("price", "12000").param("stockQuantity", "5")
                        .param("isbn", "9781234567890").param("category", "SQLD"))
                .andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private boolean isDeleted(long postId) {
        return jdbc.queryForObject("select deleted_at is not null from post where id = ?", Boolean.class, postId);
    }

    @Test
    @DisplayName("관리자가 삭제하면 도서 목록으로 돌아가고, 글은 soft delete되어 상세가 404가 된다")
    void adminDeletes() throws Exception {
        long postId = createBookPost();
        CustomUserDetails admin = login("admin@bookify.com");

        mockMvc.perform(post("/books/{id}/delete", postId).with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/books"));

        assertThat(isDeleted(postId)).isTrue();
        mockMvc.perform(get("/books/book-list/{id}", postId).with(user(admin)))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("관리자가 아닌 회원의 삭제 요청은 403이고 글은 그대로 남는다")
    void plainUserCannotDelete() throws Exception {
        long postId = createBookPost();

        mockMvc.perform(post("/books/{id}/delete", postId).with(user(login("user2@bookify.com"))).with(csrf()))
                .andExpect(status().isForbidden());

        assertThat(isDeleted(postId)).isFalse();
    }

    @Test
    @DisplayName("이미 삭제된 글을 다시 삭제하면 404")
    void deletingTwiceIs404() throws Exception {
        long postId = createBookPost();
        CustomUserDetails admin = login("admin@bookify.com");
        mockMvc.perform(post("/books/{id}/delete", postId).with(user(admin)).with(csrf()))
                .andExpect(status().is3xxRedirection());

        mockMvc.perform(post("/books/{id}/delete", postId).with(user(admin)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("상세 화면의 삭제 버튼은 관리자에게만 보인다")
    void deleteButtonOnlyForAdmin() throws Exception {
        long postId = createBookPost();
        String action = "action=\"/books/" + postId + "/delete\"";

        mockMvc.perform(get("/books/book-list/{id}", postId).with(user(login("admin@bookify.com"))))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(action)));

        mockMvc.perform(get("/books/book-list/{id}", postId).with(user(login("user2@bookify.com"))))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString(action))));
    }
}
