package com.jsy_codes.book_lecture_shop.service;

import com.jsy_codes.book_lecture_shop.exception.ResourceNotFoundException;
import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.item.Item;
import com.jsy_codes.book_lecture_shop.repository.ItemOption;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import org.springframework.data.domain.PageRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;


@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class ItemService {

    private final ItemRepository itemRepository;

    @Transactional
    public void saveItem(Item item) {
        itemRepository.save(item);
    }

    @Transactional
    public void updateItem(Long itemId, String name, int price, int stockQuantity) {
        Item item = itemRepository.findById(itemId)
                        .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));
        item.setName(name);
        item.setPrice(price);
        item.setStockQuantity(stockQuantity);
    }

    public List<Item> findItems() {
        return itemRepository.findAll();
    }

    /** 주문 폼 드롭다운에 보여 줄 최대 상품 수. 상품이 이보다 많아도 응답 크기가 일정하도록 자른다. */
    public static final int ORDER_OPTION_LIMIT = 200;

    /**
     * 주문 폼의 상품 선택지: 이름순 앞쪽 ORDER_OPTION_LIMIT개. 구매하기 버튼으로 들어온 상품(selectedItemId)이
     * 그 안에 없으면 맨 앞에 추가해서, 어떤 상품이든 상세 화면에서 바로 주문할 수 있게 한다.
     */
    public List<ItemOption> findOrderOptions(Long selectedItemId) {
        List<ItemOption> options = new ArrayList<>(
                itemRepository.findOptions(PageRequest.of(0, ORDER_OPTION_LIMIT)));
        if (selectedItemId != null && options.stream().noneMatch(o -> o.id().equals(selectedItemId))) {
            itemRepository.findById(selectedItemId)
                    .ifPresent(item -> options.add(0, new ItemOption(item.getId(), item.getName())));
        }
        return options;
    }

    public Item findById(Long itemId) {
        return itemRepository.findById(itemId)
                .orElseThrow(() -> new ResourceNotFoundException("상품", itemId));
    }



}
