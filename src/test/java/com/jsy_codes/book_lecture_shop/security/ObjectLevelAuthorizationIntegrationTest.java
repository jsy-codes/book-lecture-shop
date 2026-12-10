package com.jsy_codes.book_lecture_shop.security;

import com.jsy_codes.book_lecture_shop.domain.OrderStatus;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderListRow;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.repository.PaymentRepository;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.payment.FakePaymentGateway;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 객체 단위 권한(IDOR 방어): 로그인한 사용자라도 남의 주문에는 손댈 수 없다.
 * URL 규칙만 보는 WebSecurityIntegrationTest가 못 잡는 부분을 HTTP 요청으로 확인한다.
 * (주문 취소, 강의 재생, 진도 저장의 같은 검사는 각 기능의 통합 테스트에 있다.)
 * 시드 계정: user1@bookify.com(주인 역할), user2@bookify.com(공격자 역할)
 */
class ObjectLevelAuthorizationIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired CustomUserDetailsService userDetailsService;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;
    @Autowired PaymentRepository paymentRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired FakePaymentGateway gateway;

    @AfterEach
    void resetGateway() {
        gateway.reset();
    }

    private CustomUserDetails login(String email) {
        return (CustomUserDetails) userDetailsService.loadUserByUsername(email);
    }

    private Long seedItemId() {
        return itemRepository.findAll().get(0).getId();
    }

    @Test
    @DisplayName("타인의 주문에 결제를 요청하면 403이고, 결제 기록도 PG 호출도 없다")
    void cannotPayOthersOrder() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        CustomUserDetails attacker = login("user2@bookify.com");
        Long orderId = orderService.order(owner.getUserId(), seedItemId(), 1);
        String key = UUID.randomUUID().toString();

        mockMvc.perform(post("/orders/{id}/pay", orderId)
                        .with(user(attacker)).with(csrf())
                        .param("idempotencyKey", key))
                .andExpect(status().isForbidden());

        assertThat(orderRepository.findById(orderId).getStatus()).isEqualTo(OrderStatus.PENDING_PAYMENT);
        assertThat(paymentRepository.findByIdempotencyKey(key)).isEmpty();
        assertThat(gateway.approvalCount()).isZero();
    }

    @Test
    @DisplayName("주인이 같은 요청을 하면 결제된다 (위 테스트가 소유자 검사 때문에 막힌 것임을 보장)")
    void ownerCanPayOwnOrder() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        Long orderId = orderService.order(owner.getUserId(), seedItemId(), 1);

        mockMvc.perform(post("/orders/{id}/pay", orderId)
                        .with(user(owner)).with(csrf())
                        .param("idempotencyKey", UUID.randomUUID().toString()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders"));

        assertThat(orderRepository.findById(orderId).getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    @DisplayName("주문 목록에는 내 주문만 나온다. email 파라미터로 남의 목록을 요청해도 소용없다")
    void orderListShowsOnlyOwnOrders() throws Exception {
        CustomUserDetails owner = login("user1@bookify.com");
        CustomUserDetails attacker = login("user2@bookify.com");
        Long ownersOrderId = orderService.order(owner.getUserId(), seedItemId(), 1);   // id 내림차순이라 첫 페이지에 온다

        assertThat(orderIdsShownTo(owner, null)).contains(ownersOrderId);
        assertThat(orderIdsShownTo(attacker, null)).doesNotContain(ownersOrderId);
        assertThat(orderIdsShownTo(attacker, owner.getUsername())).doesNotContain(ownersOrderId);
    }

    @SuppressWarnings("unchecked")
    private java.util.List<Long> orderIdsShownTo(CustomUserDetails viewer, String emailParam) throws Exception {
        var request = get("/orders").with(user(viewer));
        if (emailParam != null) {
            request = request.param("email", emailParam);
        }
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        Page<OrderListRow> page = (Page<OrderListRow>) result.getModelAndView().getModel().get("page");
        return page.getContent().stream().map(OrderListRow::id).toList();
    }
}
