package com.jsy_codes.book_lecture_shop.domain;

import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderStateException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderStateTest {

    private Book book = newBook();

    private Book newBook() {
        Book b = new Book();
        b.setPrice(1000);
        b.setStockQuantity(10);
        return b;
    }

    /** 결제 대기 상태의 주문 (재고는 3개 차감됨) */
    private Order pendingOrder() {
        Order order = new Order();
        Delivery delivery = new Delivery();
        delivery.setStatus(DeliveryStatus.READY);
        order.setDelivery(delivery);
        order.addOrderItem(OrderItem.createOrderItem(book, 1000, 3));
        order.setStatus(OrderStatus.PENDING_PAYMENT);
        return order;
    }

    @Test
    @DisplayName("전이 규칙: 결제대기 -> 결제완료/취소, 결제완료 -> 취소, 취소는 끝 상태")
    void transitionMatrix() {
        assertThat(OrderStatus.PENDING_PAYMENT.canTransitionTo(OrderStatus.PAID)).isTrue();
        assertThat(OrderStatus.PENDING_PAYMENT.canTransitionTo(OrderStatus.CANCELED)).isTrue();
        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.CANCELED)).isTrue();

        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.PENDING_PAYMENT)).isFalse();
        assertThat(OrderStatus.PAID.canTransitionTo(OrderStatus.PAID)).isFalse();
        assertThat(OrderStatus.CANCELED.allowedNext()).isEmpty();
    }

    @Test
    @DisplayName("결제 대기 주문을 결제 처리하면 PAID가 된다")
    void markPaid() {
        Order order = pendingOrder();
        order.markPaid();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }

    @Test
    @DisplayName("취소하면 CANCELED가 되고 재고가 복구된다")
    void cancelRestoresStock() {
        Order order = pendingOrder();
        assertThat(book.getStockQuantity()).isEqualTo(7);

        order.cancel();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        assertThat(book.getStockQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("이미 취소된 주문을 다시 취소하면 예외가 나고 재고는 한 번만 복구된다")
    void cannotCancelTwice() {
        Order order = pendingOrder();
        order.cancel();

        assertThatThrownBy(order::cancel).isInstanceOf(InvalidOrderStateException.class);
        assertThat(book.getStockQuantity()).isEqualTo(10);
    }

    @Test
    @DisplayName("취소된 주문은 결제 처리할 수 없다")
    void cannotPayCanceledOrder() {
        Order order = pendingOrder();
        order.cancel();

        assertThatThrownBy(order::markPaid).isInstanceOf(InvalidOrderStateException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    @DisplayName("배송 완료된 주문은 취소할 수 없다")
    void cannotCancelDelivered() {
        Order order = pendingOrder();
        order.markPaid();
        order.getDelivery().setStatus(DeliveryStatus.COMP);

        assertThatThrownBy(order::cancel).isInstanceOf(InvalidOrderStateException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(book.getStockQuantity()).isEqualTo(7);
    }
}
