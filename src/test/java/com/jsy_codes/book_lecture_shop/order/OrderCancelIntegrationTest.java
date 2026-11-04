package com.jsy_codes.book_lecture_shop.order;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import com.jsy_codes.book_lecture_shop.support.TestOrders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * 주문 취소 권한(IDOR 방어)과 재고 복구를 확인한다.
 * 모든 테스트는 시드 계정 user1(주문자), user2(타인)와 시드 도서를 사용한다.
 */
class OrderCancelIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired OrderService orderService;
    @Autowired TestOrders testOrders;
    @Autowired OrderRepository orderRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private Long seedItemId() {
        return itemRepository.findAll().get(0).getId();
    }

    private int stockOf(Long itemId) {
        return itemRepository.findById(itemId).orElseThrow().getStockQuantity();
    }

    private OrderStatus statusOf(Long orderId) {
        return orderRepository.findById(orderId).getStatus();
    }

    @Test
    @DisplayName("타인의 주문 취소 요청은 거부되고 주문 상태와 재고는 그대로다")
    void cannotCancelOthersOrder() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        CustomUserDetails attacker = login("user2@bookify.com");
        Long itemId = seedItemId();
        Long orderId = testOrders.orderAndPay(owner.getUserId(), itemId, 1);
        int stockAfterOrder = stockOf(itemId);

        mockMvc.perform(post("/orders/{id}/cancel", orderId).with(user(attacker)).with(csrf()))
                .andExpect(status().isForbidden())
                .andExpect(view().name("error/alert.html"))
                .andExpect(model().attribute("errorMessage", "본인의 주문만 취소할 수 있습니다."));

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);
        assertThat(stockOf(itemId)).isEqualTo(stockAfterOrder);
    }

    @Test
    @DisplayName("본인 주문은 취소되고 재고가 복구된다")
    void ownerCanCancelAndStockIsRestored() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = testOrders.orderAndPay(owner.getUserId(), itemId, 3);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore - 3);

        mockMvc.perform(post("/orders/{id}/cancel", orderId).with(user(owner)).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders"));

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELED);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }

    @Test
    @DisplayName("본인 주문이라도 CSRF 토큰이 없으면 취소되지 않는다")
    void cancelWithoutCsrfTokenIsForbidden() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        Long orderId = testOrders.orderAndPay(owner.getUserId(), seedItemId(), 1);

        mockMvc.perform(post("/orders/{id}/cancel", orderId).with(user(owner)))
                .andExpect(status().isForbidden());

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);
    }

    @Test
    @DisplayName("이미 취소된 주문을 다시 취소 요청하면 409이고 재고가 중복 복구되지 않는다")
    void cancelTwiceIsConflictAndStockIsRestoredOnce() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        Long itemId = seedItemId();
        int stockBefore = stockOf(itemId);
        Long orderId = testOrders.orderAndPay(owner.getUserId(), itemId, 2);

        mockMvc.perform(post("/orders/{id}/cancel", orderId).with(user(owner)).with(csrf()))
                .andExpect(status().is3xxRedirection());
        mockMvc.perform(post("/orders/{id}/cancel", orderId).with(user(owner)).with(csrf()))
                .andExpect(status().isConflict())
                .andExpect(view().name("error/alert.html"));

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELED);
        assertThat(stockOf(itemId)).isEqualTo(stockBefore);
    }
}
