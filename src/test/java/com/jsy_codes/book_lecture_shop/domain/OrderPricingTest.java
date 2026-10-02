package com.jsy_codes.book_lecture_shop.domain;

import com.jsy_codes.book_lecture_shop.domain.item.Book;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderPricingTest {

    private Order orderOf(int price, int count) {
        Book book = new Book();
        book.setPrice(price);
        book.setStockQuantity(100);
        Order order = new Order();
        order.addOrderItem(OrderItem.createOrderItem(book, price, count));
        return order;
    }

    @Test
    @DisplayName("합계와 할인이 저장되고 결제 금액은 합계에서 할인을 뺀 값이다")
    void appliesDiscount() {
        Order order = orderOf(10000, 2);
        order.applyPricing(2000);

        assertThat(order.getTotalPrice()).isEqualTo(20000);
        assertThat(order.getDiscountAmount()).isEqualTo(2000);
        assertThat(order.getFinalPrice()).isEqualTo(18000);
    }

    @Test
    @DisplayName("할인이 합계보다 크면 합계까지만 적용되어 결제 금액이 음수가 되지 않는다")
    void discountIsCappedAtTotal() {
        Order order = orderOf(500, 1);
        order.applyPricing(1000);

        assertThat(order.getDiscountAmount()).isEqualTo(500);
        assertThat(order.getFinalPrice()).isZero();
    }

    @Test
    @DisplayName("음수 할인은 0으로 처리한다")
    void negativeDiscountIsIgnored() {
        Order order = orderOf(1000, 1);
        order.applyPricing(-300);

        assertThat(order.getDiscountAmount()).isZero();
        assertThat(order.getFinalPrice()).isEqualTo(1000);
    }

    @Test
    @DisplayName("빌더로 만든 User/Order도 컬렉션과 기본값이 초기화되어 있다")
    void builderKeepsFieldDefaults() {
        User user = User.builder().email("u@test.com").password("pw").build();
        Order order = Order.builder().build();

        assertThat(user.getOrders()).isNotNull().isEmpty();
        assertThat(user.getOrderCount()).isZero();
        assertThat(order.getOrderItems()).isNotNull().isEmpty();
    }
}
