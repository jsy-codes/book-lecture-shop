package com.jsy_codes.book_lecture_shop.domain.cart;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

import static jakarta.persistence.FetchType.LAZY;

/** 장바구니 항목. (회원, 상품)당 하나만 존재하고, 같은 상품을 다시 담으면 수량이 늘어난다. */
@Entity
@Table(name = "cart_item",
        uniqueConstraints = @UniqueConstraint(name = "uk_cart_item_user_item", columnNames = {"user_id", "item_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CartItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private User user;

    @ManyToOne(fetch = LAZY, optional = false)
    @JoinColumn(name = "item_id")
    private Item item;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    public static CartItem create(User user, Item item, int quantity, LocalDateTime now) {
        requirePositive(quantity);
        CartItem cartItem = new CartItem();
        cartItem.user = user;
        cartItem.item = item;
        cartItem.quantity = quantity;
        cartItem.createdAt = now;
        return cartItem;
    }

    /** 같은 상품을 또 담았을 때 */
    public void addQuantity(int amount) {
        requirePositive(amount);
        this.quantity += amount;
    }

    public void changeQuantity(int quantity) {
        requirePositive(quantity);
        this.quantity = quantity;
    }

    private static void requirePositive(int quantity) {
        if (quantity <= 0) {
            throw new InvalidOrderRequestException("수량은 1개 이상이어야 합니다.");
        }
    }
}
