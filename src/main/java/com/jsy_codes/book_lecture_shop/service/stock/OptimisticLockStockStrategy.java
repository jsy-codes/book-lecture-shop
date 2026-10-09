package com.jsy_codes.book_lecture_shop.service.stock;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 락 없이 읽고 {@code @Version}으로 충돌을 감지한다. 누가 먼저 바꿨다면 UPDATE가 0행이 되어
 * ObjectOptimisticLockingFailureException이 나므로, <b>호출하는 쪽이 트랜잭션 밖에서 처음부터 재시도</b>해야 한다
 * (같은 트랜잭션 안에서는 REPEATABLE READ 스냅샷 때문에 다시 읽어도 같은 값이 보인다).
 * 재고 UPDATE를 즉시 flush해서 쓰기 락을 주문 INSERT(FK의 S 락)보다 먼저 잡는다.
 */
@Component
@ConditionalOnProperty(name = "app.stock.strategy", havingValue = "optimistic")
@RequiredArgsConstructor
public class OptimisticLockStockStrategy implements StockStrategy {

    private final ItemRepository itemRepository;

    @Override
    public OrderItem reserve(Long itemId, int count) {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));
        OrderItem orderItem = OrderItem.createOrderItem(item, item.getPrice(), count);
        itemRepository.flush();   // 여기서 version 충돌이 드러나도록 재고 UPDATE를 바로 내보낸다
        return orderItem;
    }
}
