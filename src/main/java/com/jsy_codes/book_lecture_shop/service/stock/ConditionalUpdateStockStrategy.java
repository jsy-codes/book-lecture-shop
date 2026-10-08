package com.jsy_codes.book_lecture_shop.service.stock;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.NotEnoughStockException;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * {@code UPDATE item SET stock = stock - ? WHERE id = ? AND stock >= ?} 한 문장으로 차감한다.
 * 락을 따로 잡거나 재시도할 필요 없이 DB가 행 락 아래에서 조건 검사와 차감을 원자적으로 처리한다.
 * 쓰기(X) 락을 주문 INSERT보다 먼저 잡으므로 FK 검사의 S 락과 엮인 교착 상태도 생기지 않는다.
 */
@Component
@ConditionalOnProperty(name = "app.stock.strategy", havingValue = "conditional")
@RequiredArgsConstructor
public class ConditionalUpdateStockStrategy implements StockStrategy {

    private final ItemRepository itemRepository;

    @Override
    public OrderItem reserve(Long itemId, int count) {
        int updated = itemRepository.decreaseStockIfEnough(itemId, count);
        if (updated == 0) {
            // 재고 부족인지 없는 상품인지 구분한다
            if (!itemRepository.existsById(itemId)) {
                throw new ResourceNotFoundException("상품", itemId);
            }
            throw new NotEnoughStockException("need more stock");
        }
        Item item = itemRepository.getReferenceById(itemId);
        return OrderItem.createOrderItemStockReserved(item, item.getPrice(), count);
    }
}
