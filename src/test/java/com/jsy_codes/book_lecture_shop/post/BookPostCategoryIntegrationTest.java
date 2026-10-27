package com.jsy_codes.book_lecture_shop.post;

import com.jsy_codes.book_lecture_shop.domain.item.Book;
import com.jsy_codes.book_lecture_shop.domain.post.BookPost;
import com.jsy_codes.book_lecture_shop.domain.post.category.CategoryType;
import com.jsy_codes.book_lecture_shop.repository.BookPostListRow;
import com.jsy_codes.book_lecture_shop.repository.BookPostRepository;
import com.jsy_codes.book_lecture_shop.repository.ItemRepository;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetails;
import com.jsy_codes.book_lecture_shop.security.CustomUserDetailsService;
import com.jsy_codes.book_lecture_shop.support.IntegrationTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /books?categoryType=... 필터가 실제로 동작하는지 확인한다 (예전에는 파라미터가 무시됐다). */
class BookPostCategoryIntegrationTest extends IntegrationTestBase {

    @Autowired MockMvc mockMvc;
    @Autowired BookPostRepository bookPostRepository;
    @Autowired ItemRepository itemRepository;
    @Autowired CustomUserDetailsService userDetailsService;

    private String save(CategoryType type) {
        String title = "카테고리 테스트 " + type + " " + UUID.randomUUID();
        // 목록 화면이 post.book.price를 읽으므로 실제 글처럼 책을 함께 연결한다
        Book book = new Book();
        book.setName(title);
        book.setPrice(10000);
        book.setStockQuantity(10);
        itemRepository.save(book);

        BookPost post = new BookPost();
        post.setBook(book);
        post.setTitle(title);
        post.setCategoryType(type);
        bookPostRepository.save(post);
        return title;
    }

    @SuppressWarnings("unchecked")
    private List<String> titlesOf(String url) throws Exception {
        CustomUserDetails login = (CustomUserDetails) userDetailsService.loadUserByUsername("user2@bookify.com");
        MvcResult result = mockMvc.perform(get(url).with(user(login)))
                .andExpect(status().isOk())
                .andReturn();
        List<BookPostListRow> rows = (List<BookPostListRow>) result.getModelAndView().getModel().get("bookPosts");
        return rows.stream().map(BookPostListRow::title).toList();
    }

    @Test
    @DisplayName("categoryType을 주면 해당 카테고리의 글만 보이고, 주지 않으면 모두 보인다")
    void filtersByCategoryType() throws Exception {
        String info = save(CategoryType.INFO_PROCESS);
        String sqld = save(CategoryType.SQLD);

        assertThat(titlesOf("/books?categoryType=INFO_PROCESS")).contains(info).doesNotContain(sqld);
        assertThat(titlesOf("/books?categoryType=SQLD")).contains(sqld).doesNotContain(info);
        assertThat(titlesOf("/books")).contains(info, sqld);
    }
}
