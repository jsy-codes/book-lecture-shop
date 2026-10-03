package com.jsy_codes.book_lecture_shop.exception;

import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/** 없는 대상을 요청하면 500이 아니라 404로 응답하는지 확인한다. */
class NotFoundHandlingIntegrationTest extends IntegrationTestBase {

    private static final long MISSING_ID = 999_999_999L;

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;

    private CustomUserDetails login() {
        return (CustomUserDetails) userDetailsService.loadUserByUsername("user2@bookify.com");
    }

    @Test
    @DisplayName("없는 상품을 주문하면 404")
    void orderMissingItemIs404() throws Exception {
        mockMvc.perform(post("/orders").with(user(login())).with(csrf())
                        .param("itemId", String.valueOf(MISSING_ID))
                        .param("count", "1"))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
    }

    @Test
    @DisplayName("없는 주문을 취소하면 404")
    void cancelMissingOrderIs404() throws Exception {
        mockMvc.perform(post("/orders/{id}/cancel", MISSING_ID).with(user(login())).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error/404"));
    }
}
