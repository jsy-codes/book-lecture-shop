package com.jsy_codes.book_lecture_shop.order;

import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.repository.ItemOption;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.service.ItemService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 주문 폼의 상품 선택지가 상한으로 잘리고, 구매하기로 넘어온 상품은 항상 들어 있는지 확인한다. */
class OrderFormOptionsIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;

    private final List<Long> createdIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        itemRepository.deleteAllById(createdIds);
    }

    private Long saveBook(String name) {
        Book book = new Book();
        book.setName(name);
        book.setPrice(10000);
        book.setStockQuantity(10);
        itemRepository.save(book);
        createdIds.add(book.getId());
        return book.getId();
    }

    @SuppressWarnings("unchecked")
    private MvcResult form(String url) throws Exception {
        CustomUserDetails login = (CustomUserDetails) userDetailsService.loadUserByUsername("user2@bookify.com");
        return mockMvc.perform(get(url).with(user(login))).andExpect(status().isOk()).andReturn();
    }

    @SuppressWarnings("unchecked")
    private List<ItemOption> optionsOf(MvcResult result) {
        return (List<ItemOption>) result.getModelAndView().getModel().get("items");
    }

    @Test
    @DisplayName("상품이 상한보다 많아도 선택지는 상한까지만 보이고, itemId로 넘어온 상품은 맨 앞에 추가된다")
    void capsOptionsAndKeepsSelectedItem() throws Exception {
        for (int i = 0; i < ItemService.ORDER_OPTION_LIMIT + 5; i++) {
            saveBook(String.format("AAA-FORM-%03d", i));
        }
        // 이름순으로 맨 뒤에 놓여 상한 밖으로 밀려나는 상품
        Long last = saveBook("ZZZ-FORM-LAST");

        List<ItemOption> plain = optionsOf(form("/orders/new"));
        assertThat(plain).hasSize(ItemService.ORDER_OPTION_LIMIT);
        assertThat(plain).extracting(ItemOption::id).doesNotContain(last);

        MvcResult selected = form("/orders/new?itemId=" + last);
        List<ItemOption> withSelected = optionsOf(selected);
        assertThat(withSelected).hasSize(ItemService.ORDER_OPTION_LIMIT + 1);
        assertThat(withSelected.get(0).id()).isEqualTo(last);
        // 속성 순서는 렌더링 엔진이 정하므로, 해당 option 태그 안에 selected가 있는지만 본다
        java.util.regex.Matcher tag = java.util.regex.Pattern
                .compile("<option[^>]*value=\"" + last + "\"[^>]*>")
                .matcher(selected.getResponse().getContentAsString());
        assertThat(tag.find()).as("해당 상품의 option 태그").isTrue();
        assertThat(tag.group()).contains("selected");
    }

    @Test
    @DisplayName("없는 상품 id로 들어와도 폼은 열리고 선택지는 그대로다")
    void unknownItemIdIsIgnored() throws Exception {
        List<ItemOption> options = optionsOf(form("/orders/new?itemId=999999999"));

        assertThat(options.size()).isLessThanOrEqualTo(ItemService.ORDER_OPTION_LIMIT);
    }
}
