package com.jsy_codes.book_lecture_shop.service.stock;

import com.jsy_codes.book_lecture_shop.domain.OrderItem;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 락 없이 읽고, 메모리에서 빼고, 쓴다. 동시 요청에서 갱신 손실이 생기는 원래 구현이며
 * 문제를 재현하는 비교 기준(baseline)으로만 남겨 둔다. 운영에서 쓰면 안 된다.
 */
@Component
@ConditionalOnProperty(name = "app.stock.strategy", havingValue = "naive")
@RequiredArgsConstructor
public class NaiveStockStrategy implements StockStrategy {

    private final ItemRepository itemRepository;

    @Override
    public OrderItem reserve(Long itemId, int count) {
        Item item = itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));
        return OrderItem.createOrderItem(item, item.getPrice(), count);
    }
}
