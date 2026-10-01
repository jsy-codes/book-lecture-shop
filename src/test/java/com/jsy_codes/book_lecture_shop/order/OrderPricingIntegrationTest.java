package com.jsy_codes.book_lecture_shop.order;

import com.jsy_codes.book_lecture_shop.domain.Order;
import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.OrderRepository;
import com.jsy_codes.book_lecture_shop.service.OrderService;
import com.jsy_codes.book_lecture_shop.service.UserService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** 주문 금액(상품 합계, 할인, 결제 금액)이 계산되어 저장되는지 확인한다. */
class OrderPricingIntegrationTest extends IntegrationTestBase {

    @Autowired UserService userService;
    @Autowired ItemRepository itemRepository;
    @Autowired OrderService orderService;
    @Autowired OrderRepository orderRepository;

    @Test
    @DisplayName("주문하면 상품 합계와 할인 금액이 저장되고, 결제 금액은 합계에서 할인을 뺀 값이다")
    void orderStoresTotalAndDiscount() {
        User buyer = userService.findByEmail("user1@bookify.com");
        User author = userService.findByEmail("admin@bookify.com");
        Book book = new Book();
        book.setName("가격 테스트 책");
        book.setPrice(10000);
        book.setStockQuantity(100);
        book.setAuthor(author);
        itemRepository.save(book);

        Long orderId = orderService.order(buyer.getId(), book.getId(), 3);

        Order order = orderRepository.findById(orderId);
        int expectedDiscount = orderService.getDiscount(buyer, 30000);
        assertThat(expectedDiscount).isPositive();
        assertThat(order.getTotalPrice()).isEqualTo(30000);
        assertThat(order.getDiscountAmount()).isEqualTo(expectedDiscount);
        assertThat(order.getFinalPrice()).isEqualTo(30000 - expectedDiscount);
    }
}
