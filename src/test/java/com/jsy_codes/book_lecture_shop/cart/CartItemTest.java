package com.jsy_codes.book_lecture_shop.cart;

import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartItemTest {

    private CartItem cartItem(int quantity) {
        return CartItem.create(null, null, quantity, LocalDateTime.now());
    }

    @Test
    @DisplayName("같은 상품을 또 담으면 수량이 늘어난다")
    void addQuantityAccumulates() {
        CartItem item = cartItem(2);
        item.addQuantity(3);
        assertThat(item.getQuantity()).isEqualTo(5);
    }

    @Test
    @DisplayName("수량 변경은 지정한 값으로 바뀐다")
    void changeQuantityReplaces() {
        CartItem item = cartItem(2);
        item.changeQuantity(7);
        assertThat(item.getQuantity()).isEqualTo(7);
    }

    @Test
    @DisplayName("0 이하 수량은 만들 때도, 늘릴 때도, 바꿀 때도 거부한다")
    void rejectsNonPositiveQuantity() {
        assertThatThrownBy(() -> cartItem(0)).isInstanceOf(InvalidOrderRequestException.class);
        assertThatThrownBy(() -> cartItem(1).addQuantity(0)).isInstanceOf(InvalidOrderRequestException.class);
        assertThatThrownBy(() -> cartItem(1).changeQuantity(-1)).isInstanceOf(InvalidOrderRequestException.class);
    }
}
