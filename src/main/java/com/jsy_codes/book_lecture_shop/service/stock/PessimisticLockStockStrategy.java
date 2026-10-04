package com.jsy_codes.book_lecture_shop.service.stock;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 상품 행을 SELECT ... FOR UPDATE로 먼저 잠그고 재고를 차감한다.
 * 같은 상품의 주문은 한 줄로 직렬화되어 갱신 손실이 없고, 쓰기(X) 락을 가장 먼저 잡으므로
 * "FK 검사의 공유(S) 락을 쥔 채 X 락을 기다리는" 교착 상태도 생기지 않는다.
 * 여러 상품은 OrderService가 상품 ID 순서로 호출하므로 잠금 순서가 일정하다.
 */
@Component
@ConditionalOnProperty(name = "app.stock.strategy", havingValue = "pessimistic", matchIfMissing = true)
@RequiredArgsConstructor
public class PessimisticLockStockStrategy implements StockStrategy {

    private final ItemRepository itemRepository;

    @Override
    public OrderItem reserve(Long itemId, int count) {
        Item item = itemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));
        return OrderItem.createOrderItem(item, item.getPrice(), count);
    }
}
