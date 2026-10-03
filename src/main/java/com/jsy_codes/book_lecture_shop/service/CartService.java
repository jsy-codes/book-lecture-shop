package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.domain.User;
import com.jsy_codes.book_lecture_shop.domain.cart.CartItem;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.InvalidOrderRequestException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.CartItemRepository;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class CartService {

    private final CartItemRepository cartItemRepository;
    private final ItemRepository itemRepository;
    private final UserRepository userRepository;
    private final OrderService orderService;

    @Transactional(readOnly = true)
    public List<CartItem> getCart(Long userId) {
        return cartItemRepository.findAllByUserId(userId);
    }

    /** 담기. 이미 담긴 상품이면 수량이 늘어난다. */
    public void add(Long userId, Long itemId, int quantity) {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));

        cartItemRepository.findByUserIdAndItemId(userId, itemId).ifPresentOrElse(
                existing -> existing.addQuantity(quantity),
                () -> cartItemRepository.save(
                        CartItem.create(userRepository.findById(userId), item, quantity, LocalDateTime.now())));
    }

    public void changeQuantity(Long userId, Long itemId, int quantity) {
        findOwned(userId, itemId).changeQuantity(quantity);
    }

    public void remove(Long userId, Long itemId) {
        cartItemRepository.delete(findOwned(userId, itemId));
    }

    /**
     * 장바구니 전체 주문. 주문과 장바구니 비우기가 한 트랜잭션이라서
     * 주문이 실패(재고 부족 등)하면 장바구니는 그대로 남고, 성공하면 함께 비워진다.
     */
    public Long checkout(Long userId) {
        List<CartItem> cart = cartItemRepository.findAllByUserId(userId);
        if (cart.isEmpty()) {
            throw new InvalidOrderRequestException("장바구니가 비어 있습니다.");
        }
        List<OrderLine> lines = cart.stream()
                .map(ci -> new OrderLine(ci.getItem().getId(), ci.getQuantity()))
                .toList();

        Long orderId = orderService.order(userId, lines);
        cartItemRepository.deleteAll(cart);
        return orderId;
    }

    /** 본인 장바구니에서만 찾는다 (userId 조건이 있어 다른 회원의 항목은 건드릴 수 없다) */
    private CartItem findOwned(Long userId, Long itemId) {
        return cartItemRepository.findByUserIdAndItemId(userId, itemId)
                .orElseThrow(() -> new ResourceNotFoundException("장바구니 항목", itemId));
    }
}
